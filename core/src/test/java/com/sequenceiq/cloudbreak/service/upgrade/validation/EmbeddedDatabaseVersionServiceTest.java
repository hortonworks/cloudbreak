package com.sequenceiq.cloudbreak.service.upgrade.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.cloud.model.catalog.Image;
import com.sequenceiq.cloudbreak.service.database.DatabaseDefaultVersionProvider;

@ExtendWith(MockitoExtension.class)
class EmbeddedDatabaseVersionServiceTest {

    @Mock
    private DatabaseDefaultVersionProvider databaseDefaultVersionProvider;

    @InjectMocks
    private EmbeddedDatabaseVersionService underTest;

    @ParameterizedTest(name = "engine {0}, current psql {1}, target psql {2}, permitted {3}")
    @MethodSource("sameMajorScenariosProvider")
    void testIsUpgradePermittedComparesPackageOfTheCurrentEngineVersion(String engineVersion, String currentPsql, String targetPsql, boolean expected) {
        String key = "psql" + engineVersion;

        boolean result = underTest.isUpgradePermitted(currentImage(Map.of(key, currentPsql)), targetImage(Map.of(key, targetPsql)), engineVersion, "7.3.1");

        assertEquals(expected, result);
    }

    private static Object[][] sameMajorScenariosProvider() {
        return new Object[][] {
                { "14", "14.25", "14.24", false },
                { "14", "14.25", "14.25", true },
                { "14", "14.25", "14.26", true },
                // minor versions are compared numerically, not lexicographically
                { "14", "14.10", "14.9", false },
                { "14", "14.9", "14.10", true },
                { "17", "17.12", "17.11", false },
                { "17", "17.11", "17.12", true },
                { "11", "11.22", "11.21", false },
                { "10", "10.23", "10.22", false },
        };
    }

    @ParameterizedTest
    @NullAndEmptySource
    void testIsUpgradePermittedUsesPostgreSql10PackageWhenEngineVersionIsMissing(String engineVersion) {
        Image target = targetImage(Map.of("psql10", "10.22", "psql14", "14.25"));
        com.sequenceiq.cloudbreak.cloud.model.Image current = currentImage(Map.of("psql10", "10.23", "psql14", "14.20"));

        assertFalse(underTest.isUpgradePermitted(current, target, engineVersion, "7.2.18"));
        assertTrue(underTest.isUpgradePermitted(current, targetImage(Map.of("psql10", "10.23", "psql14", "14.1")), engineVersion, "7.2.18"));
    }

    @Test
    void testIsUpgradePermittedUsesPackageOfTheEngineVersionOnly() {
        com.sequenceiq.cloudbreak.cloud.model.Image current = currentImage(Map.of("psql14", "14.25", "psql11", "11.22"));
        Image target = targetImage(Map.of("psql14", "14.20", "psql11", "11.22"));

        assertTrue(underTest.isUpgradePermitted(current, target, "11", "7.3.1"));
    }

    @Test
    void testIsUpgradePermittedWhenEngineVersionHasNoTrackedPackage() {
        com.sequenceiq.cloudbreak.cloud.model.Image current = currentImage(Map.of("psql14", "14.25"));
        Image target = targetImage(Map.of("psql14", "14.24"));

        assertTrue(underTest.isUpgradePermitted(current, target, "16", "7.3.1"));
    }

    @ParameterizedTest(name = "current packages {0}, target packages {1}")
    @MethodSource("missingPackageScenariosProvider")
    void testIsUpgradePermittedWhenPackageIsMissing(Map<String, String> currentPackages, Map<String, String> targetPackages) {
        assertTrue(underTest.isUpgradePermitted(currentImage(currentPackages), targetImage(targetPackages), "14", "7.3.1"));
    }

    private static Object[][] missingPackageScenariosProvider() {
        return new Object[][] {
                { Map.of("psql14", "14.25"), Map.of("psql11", "11.22") },
                { Map.of("psql11", "11.22"), Map.of("psql14", "14.24") },
                { Map.of("psql14", " "), Map.of("psql14", "14.24") },
                { Map.of(), Map.of() },
        };
    }

    @Test
    void testIsUpgradePermittedFailsForTheTicketScenario() {
        com.sequenceiq.cloudbreak.cloud.model.Image current = currentImage(Map.of("psql14", "14.25"));
        Image target = targetImage(Map.of("psql14", "14.24"));

        assertFalse(underTest.isUpgradePermitted(current, target, "14", "7.3.1"));
    }

    @Test
    void testIsUpgradePermittedFailsWhenTargetMajorPackageIsOlder() {
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime("7.3.2", null)).thenReturn("17");
        com.sequenceiq.cloudbreak.cloud.model.Image current = currentImage(Map.of("psql14", "14.25", "psql17", "17.12"));
        Image target = targetImage(Map.of("psql14", "14.25", "psql17", "17.11"));

        assertFalse(underTest.isUpgradePermitted(current, target, "14", "7.3.2"));
    }

    @Test
    void testIsUpgradePermittedIgnoresTargetMajorPackageWhenRuntimeStaysOnTheEngineVersion() {
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime("7.3.1", null)).thenReturn("14");
        com.sequenceiq.cloudbreak.cloud.model.Image current = currentImage(Map.of("psql14", "14.25", "psql17", "17.12"));
        Image target = targetImage(Map.of("psql14", "14.25", "psql17", "17.11"));

        assertTrue(underTest.isUpgradePermitted(current, target, "14", "7.3.1"));
    }

    @Test
    void testIsUpgradePermittedWhenTargetImageHasNoTargetMajorPackage() {
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime("7.3.2", null)).thenReturn("17");
        com.sequenceiq.cloudbreak.cloud.model.Image current = currentImage(Map.of("psql14", "14.25", "psql17", "17.12"));
        Image target = targetImage(Map.of("psql14", "14.25"));

        assertTrue(underTest.isUpgradePermitted(current, target, "14", "7.3.2"));
    }

    @Test
    void testIsUpgradePermittedWhenCurrentImageHasNoTargetMajorPackage() {
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime("7.3.2", null)).thenReturn("17");
        com.sequenceiq.cloudbreak.cloud.model.Image current = currentImage(Map.of("psql14", "14.25"));
        Image target = targetImage(Map.of("psql14", "14.25", "psql17", "17.11"));

        assertTrue(underTest.isUpgradePermitted(current, target, "14", "7.3.2"));
    }

    @Test
    void testIsUpgradePermittedComparesOnlyTheTargetMajorWhenEngineVersionIsAlreadyTheTargetMajor() {
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime("7.3.2", null)).thenReturn("17");
        com.sequenceiq.cloudbreak.cloud.model.Image current = currentImage(Map.of("psql14", "14.25", "psql17", "17.12"));
        Image olderPsql14 = targetImage(Map.of("psql14", "14.20", "psql17", "17.12"));
        Image olderPsql17 = targetImage(Map.of("psql14", "14.25", "psql17", "17.11"));

        assertTrue(underTest.isUpgradePermitted(current, olderPsql14, "17", "7.3.2"));
        assertFalse(underTest.isUpgradePermitted(current, olderPsql17, "17", "7.3.2"));
    }

    @Test
    void testIsUpgradePermittedComparesBothMajorsWhenBothPackagesAreOlder() {
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime("7.3.2", null)).thenReturn("17");
        com.sequenceiq.cloudbreak.cloud.model.Image current = currentImage(Map.of("psql14", "14.25", "psql17", "17.12"));
        Image olderPsql14 = targetImage(Map.of("psql14", "14.24", "psql17", "17.12"));

        assertFalse(underTest.isUpgradePermitted(current, olderPsql14, "14", "7.3.2"));
    }

    @Test
    void testIsUpgradePermittedUsesDefaultEngineVersionForTheTargetMajorComparison() {
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime("7.3.2", null)).thenReturn("14");
        com.sequenceiq.cloudbreak.cloud.model.Image current = currentImage(Map.of("psql10", "10.23", "psql14", "14.25"));
        Image target = targetImage(Map.of("psql10", "10.23", "psql14", "14.24"));

        assertFalse(underTest.isUpgradePermitted(current, target, null, "7.3.2"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    void testIsUpgradePermittedWhenTargetMajorIsUnknown(String targetMajor) {
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime("7.3.2", null)).thenReturn(targetMajor);
        com.sequenceiq.cloudbreak.cloud.model.Image current = currentImage(Map.of("psql14", "14.25", "psql17", "17.12"));
        Image target = targetImage(Map.of("psql14", "14.25", "psql17", "17.11"));

        assertTrue(underTest.isUpgradePermitted(current, target, "14", "7.3.2"));
    }

    private com.sequenceiq.cloudbreak.cloud.model.Image currentImage(Map<String, String> packageVersions) {
        return com.sequenceiq.cloudbreak.cloud.model.Image.builder()
                .withImageId("current-image")
                .withPackageVersions(packageVersions)
                .build();
    }

    private Image targetImage(Map<String, String> packageVersions) {
        return Image.builder()
                .withUuid("target-image")
                .withPackageVersions(packageVersions)
                .build();
    }
}
