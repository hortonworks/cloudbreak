package com.sequenceiq.cloudbreak.service.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;

import javax.sql.DataSource;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.Attribute.PersistentAttributeType;
import jakarta.persistence.metamodel.EntityType;

import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer.OrderAnnotation;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.Database;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.testcontainers.containers.PostgreSQLContainer;

import com.sequenceiq.cloudbreak.common.database.BatchProperties;
import com.sequenceiq.cloudbreak.common.database.JpaPropertiesFactory;
import com.sequenceiq.cloudbreak.common.dbmigration.CommonDatabaseMigrationConfig;
import com.sequenceiq.cloudbreak.common.dbmigration.DefaultSchemaLocationProvider;
import com.sequenceiq.cloudbreak.common.tx.CircuitBreakerType;
import com.sequenceiq.cloudbreak.rotation.config.RotationSchemaLocationProvider;
import com.sequenceiq.cloudbreak.structuredevent.conf.StructuredEventSchemaLocationProvider;
import com.sequenceiq.flow.conf.FlowSchemaLocationProvider;
import com.sequenceiq.notification.config.NotificationSchemaLocationProvider;
import com.sequenceiq.stackpatcher.config.StackPatchSchemaLocationProvider;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Runs the service's own migrations, then asks Hibernate to validate the real entity mappings
 * against the result - the check production performs through hbm2ddl.auto=validate, but in CI.
 *
 * <p>Nothing else covers it: the Schema Compatibility job only runs when a PR touches a .sql file,
 * and a mapping break caused by <em>unchanged</em> entities produces no SQL diff at all.
 *
 * <p>Two deliberate choices. The EntityManagerFactory is built like service-common's DatabaseConfig
 * rather than with @DataJpaTest, because production builds its own factory and so never gets Boot's
 * CamelCaseToUnderscoresNamingStrategy; a @DataJpaTest would validate names production never uses.
 * And the negative control breaks a column found by intersecting information_schema with the
 * entity's mapped attributes, because Hibernate only validates columns it maps.
 */
@TestMethodOrder(OrderAnnotation.class)
class SchemaValidationComponentTest {

    // Matches the control plane database in integration-test/integcb/docker-compose.yml.
    private static final String POSTGRES_IMAGE = "postgres:13.13-alpine";

    private static PostgreSQLContainer<?> postgres;

    private static HikariDataSource dataSource;

    @BeforeAll
    static void startDatabaseAndMigrate() {
        postgres = new PostgreSQLContainer<>(POSTGRES_IMAGE);
        postgres.start();
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(postgres.getJdbcUrl());
        config.setUsername(postgres.getUsername());
        config.setPassword(postgres.getPassword());
        dataSource = new HikariDataSource(config);
        migrateUsingProductionConfig(dataSource);
    }

    @AfterAll
    static void stopDatabase() {
        if (dataSource != null) {
            dataSource.close();
        }
        if (postgres != null) {
            postgres.stop();
        }
    }

    @Test
    @Order(1)
    void entityMappingsShouldMatchTheMigratedSchema() {
        int entities = validate();
        // validate() over an empty entity set passes trivially, which would make this a no-op.
        assertThat(entities).as("scanned entities").isPositive();
    }

    /** Guards the test above: without it, a validation that quietly stopped checking still looks green. */
    @Test
    @Order(2)
    void validationShouldRejectAMismatchedSchema() throws SQLException {
        MappedColumn target = findMappedColumn();
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE %s RENAME COLUMN %s TO %s_renamed".formatted(target.table(), target.column(), target.column()));
        }
        // Ignoring case on purpose: Hibernate reports the physical name it derives, which keeps the
        // entity's camelCase, while Postgres folds unquoted identifiers so information_schema returns
        // it lowercased - e.g. "missing column [instanceGroup]" against a stored "instancegroup".
        assertThatThrownBy(this::validate)
                .rootCause()
                .isInstanceOf(SchemaManagementException.class)
                .hasMessageFindingMatch("(?i)" + Pattern.quote(target.column()));
    }

    /**
     * Runs the real CommonDatabaseMigrationConfig with the real SchemaLocationProvider beans, rather
     * than reimplementing them, so the test exercises the same resource resolution and the same
     * duplicate-name handling that startup does.
     */
    private static void migrateUsingProductionConfig(DataSource dataSource) {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            // Wrapped: Spring infers close() on AutoCloseable beans, so registering the Hikari pool
            // directly would shut it down when this context closes, taking the shared database with it.
            context.registerBean("dataSource", DataSource.class, () -> new DelegatingDataSource(dataSource));
            context.register(CommonDatabaseMigrationConfig.class,
                    DefaultSchemaLocationProvider.class,
                    FlowSchemaLocationProvider.class,
                    StructuredEventSchemaLocationProvider.class,
                    NotificationSchemaLocationProvider.class,
                    RotationSchemaLocationProvider.class,
                    StackPatchSchemaLocationProvider.class);
            context.refresh();
        }
    }

    private int validate() {
        LocalContainerEntityManagerFactoryBean factoryBean = entityManagerFactoryBean();
        factoryBean.afterPropertiesSet();
        EntityManagerFactory entityManagerFactory = factoryBean.getObject();
        try {
            return entityManagerFactory == null ? 0 : entityManagerFactory.getMetamodel().getEntities().size();
        } finally {
            if (entityManagerFactory != null) {
                entityManagerFactory.close();
            }
        }
    }

    /** A nullable column on a table this service maps. Table and column names are the run-together lowercase Java names. */
    private MappedColumn findMappedColumn() throws SQLException {
        Map<String, Set<String>> mappedColumnsByTable = new LinkedHashMap<>();
        LocalContainerEntityManagerFactoryBean factoryBean = entityManagerFactoryBean();
        factoryBean.afterPropertiesSet();
        EntityManagerFactory entityManagerFactory = factoryBean.getObject();
        if (entityManagerFactory == null) {
            throw new IllegalStateException("No EntityManagerFactory, cannot pick a column to break");
        }
        try {
            for (EntityType<?> entity : entityManagerFactory.getMetamodel().getEntities()) {
                Set<String> attributes = new HashSet<>();
                entity.getSingularAttributes().stream()
                        .filter(attribute -> attribute.getPersistentAttributeType() == PersistentAttributeType.BASIC)
                        .forEach(attribute -> attributes.add(attribute.getName().toLowerCase()));
                mappedColumnsByTable.put(entity.getJavaType().getSimpleName().toLowerCase(), attributes);
            }
        } finally {
            entityManagerFactory.close();
        }
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT column_name FROM information_schema.columns"
                                + " WHERE table_schema = 'public' AND table_name = ? AND is_nullable = 'YES'")) {
            for (Map.Entry<String, Set<String>> candidate : mappedColumnsByTable.entrySet()) {
                if (candidate.getValue().isEmpty()) {
                    continue;
                }
                statement.setString(1, candidate.getKey());
                try (ResultSet columns = statement.executeQuery()) {
                    while (columns.next()) {
                        String column = columns.getString(1);
                        if (candidate.getValue().contains(column.toLowerCase())) {
                            return new MappedColumn(candidate.getKey(), column);
                        }
                    }
                }
            }
        }
        throw new IllegalStateException("Found no mapped, nullable column across " + mappedColumnsByTable.size() + " entities");
    }

    private LocalContainerEntityManagerFactoryBean entityManagerFactoryBean() {
        Properties properties = JpaPropertiesFactory.create("validate", false, "public", CircuitBreakerType.NONE,
                new BatchProperties(null, null, null, null), false);

        HibernateJpaVendorAdapter adapter = new HibernateJpaVendorAdapter();
        adapter.setDatabase(Database.POSTGRESQL);

        LocalContainerEntityManagerFactoryBean factoryBean = new LocalContainerEntityManagerFactoryBean();
        factoryBean.setDataSource(dataSource);
        factoryBean.setPackagesToScan("com.sequenceiq");
        factoryBean.setJpaVendorAdapter(adapter);
        factoryBean.setJpaProperties(properties);
        return factoryBean;
    }

    private record MappedColumn(String table, String column) { }
}
