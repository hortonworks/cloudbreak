package com.sequenceiq.maintenance;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;

/**
 * Shared {@link DataJpaTest} setup for the maintenance module. {@code MaintenanceApplication} enables JPA repositories
 * across {@code com.sequenceiq}, which pulls in the flow module's repositories that are on the classpath; the slice must
 * therefore scan the matching entity packages, otherwise those entities are "not a managed type" and the persistence
 * unit (and the whole ApplicationContext) fails to load. The full app gets this from {@code service-common}'s
 * {@code DatabaseConfig}, which the bare {@code @DataJpaTest} slice does not load.
 *
 * <p>Use this in place of {@code @DataJpaTest} on maintenance repository/JPA integration tests; combine it with the
 * test's own {@code @Import}, {@code @Sql} and {@code @Transactional} as usual.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@DataJpaTest
@EntityScan(basePackages = "com.sequenceiq")
public @interface MaintenanceJpaTest {
}
