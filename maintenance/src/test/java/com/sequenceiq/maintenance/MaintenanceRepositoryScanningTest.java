package com.sequenceiq.maintenance;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * Guards {@code MaintenanceApplication}'s repository scanning. {@code scanBasePackages = "com.sequenceiq"} component-scans
 * unconditional {@code @Service} beans from shared modules — e.g. {@code FlowLogDBService} (flow, pulled in transitively
 * via structuredevent-service-cdp) and {@code CDPStructuredEventDBService} — whose Spring Data repositories must therefore
 * be enabled too. Narrowing {@code @EnableJpaRepositories} to a subset of packages leaves those repositories uncreated,
 * and the whole application fails to start at deploy time (this has happened twice).
 *
 * <p>The {@code @DataJpaTest} slice behind {@link MaintenanceJpaTest} uses the application's real
 * {@code @EnableJpaRepositories}, so this makes such a narrowing fail here in CI instead. The repositories live in
 * modules that are only transitive runtime dependencies (not on the test compile classpath), so they are asserted by
 * fully-qualified name via the context. (A full {@code @SpringBootTest} on {@code MaintenanceApplication} would also need
 * Postgres/Quartz/gRPC infrastructure the module does not set up; this slice reproduces the specific failure reliably.)
 */
@MaintenanceJpaTest
class MaintenanceRepositoryScanningTest {

    @Autowired
    private ApplicationContext applicationContext;

    @ParameterizedTest
    @ValueSource(strings = {
            "com.sequenceiq.flow.repository.FlowLogRepository",
            "com.sequenceiq.cloudbreak.structuredevent.repository.CDPStructuredEventRepository",
            "com.sequenceiq.cloudbreak.ha.repository.NodeRepository"
    })
    void crossModuleRepositoryIsEnabled(String repositoryClassName) throws ClassNotFoundException {
        Class<?> repositoryType = Class.forName(repositoryClassName);
        assertThat(applicationContext.getBeanNamesForType(repositoryType))
                .as("%s must be enabled by MaintenanceApplication's @EnableJpaRepositories; narrowing the scan breaks boot",
                        repositoryClassName)
                .isNotEmpty();
    }
}
