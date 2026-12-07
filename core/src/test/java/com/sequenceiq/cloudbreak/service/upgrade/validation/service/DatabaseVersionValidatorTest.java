package com.sequenceiq.cloudbreak.service.upgrade.validation.service;

import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.database.DatabaseAvailabilityType.HA;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.cloud.model.catalog.Image;
import com.sequenceiq.cloudbreak.common.exception.UpgradeValidationFailedException;
import com.sequenceiq.cloudbreak.domain.stack.Database;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.service.upgrade.ClusterUpgradeProperties;
import com.sequenceiq.cloudbreak.service.upgrade.ClusterUpgradePropertiesTestUtils;
import com.sequenceiq.cloudbreak.service.upgrade.ServiceUpgradeValidationRequestTestUtils;
import com.sequenceiq.cloudbreak.service.upgrade.validation.EmbeddedDatabaseVersionService;
import com.sequenceiq.cloudbreak.view.ClusterView;

@ExtendWith(MockitoExtension.class)
class DatabaseVersionValidatorTest {

    private static final String EMBEDDED_MESSAGE = "The selected image contains older PostgreSQL packages than the current image, "
            + "please select a newer image to upgrade to.";

    private static final String EXTERNAL_MESSAGE = "To upgrade your cluster to version 7.3.1 or higher, your PostgreSQL version must be at least 14. "
            + "Please update your database to version 14 or above and attempt the upgrade again.";

    @InjectMocks
    private DatabaseVersionValidator underTest;

    @Mock
    private StackDto stackDto;

    @Mock
    private EmbeddedDatabaseVersionService embeddedDatabaseVersionService;

    @Mock
    private ClusterView clusterView;

    @ParameterizedTest(name = "Target runtime {0}, database engine version {1}, external database {2} should throw validation failure {3}")
    @MethodSource("testScenariosProvider")
    void testValidate(String targetRuntime, String databaseEngineVersion, boolean externalDatabase, boolean expectValidationFailure) {
        ServiceUpgradeValidationRequest request = createRequest(targetRuntime, databaseEngineVersion, clusterView(externalDatabase), true);
        if (expectValidationFailure) {
            assertThrows(UpgradeValidationFailedException.class, () -> underTest.validate(request));
        } else {
            underTest.validate(request);
        }
    }

    private static Object[][] testScenariosProvider() {
        return new Object[][] {
                { "7.2.18", "11", true, false},
                { "7.3.1", "11", true, true},
                { "7.3.2", "11", true, true},
                { "7.3.1", "11", false, false},
                { "7.3.2", "11", false, false},
                { "7.2.18", "14", true, false},
                { "7.2.18", "14", false, false},
                { "7.3.1", "14", true, false},
                { "7.3.2", "14", true, false},
                { "7.3.2", "16", true, false},
        };
    }

    @Test
    void testValidateEmbeddedDatabaseThrowsWhenUpgradeIsNotPermitted() {
        ServiceUpgradeValidationRequest request = createRequest("7.3.2", "14", clusterView(false), false);

        UpgradeValidationFailedException exception = assertThrows(UpgradeValidationFailedException.class, () -> underTest.validate(request));

        assertEquals(EMBEDDED_MESSAGE, exception.getMessage());
    }

    @Test
    void testValidateEmbeddedDatabasePassesTheImagesEngineVersionAndTargetRuntimeToTheService() {
        ServiceUpgradeValidationRequest request = createRequest("7.3.2", "14", clusterView(false), true,
                Map.of("psql14", "14.25"), Map.of("psql14", "14.26"));

        underTest.validate(request);

        ArgumentCaptor<com.sequenceiq.cloudbreak.cloud.model.Image> currentImage = ArgumentCaptor.forClass(com.sequenceiq.cloudbreak.cloud.model.Image.class);
        ArgumentCaptor<Image> targetImage = ArgumentCaptor.forClass(Image.class);
        verify(embeddedDatabaseVersionService).isUpgradePermitted(currentImage.capture(), targetImage.capture(), eq("14"), eq("7.3.2"));
        assertEquals("14.25", currentImage.getValue().getPackageVersions().get("psql14"));
        assertEquals("14.26", targetImage.getValue().getPackageVersions().get("psql14"));
    }

    @Test
    void testValidateExternalDatabaseDoesNotCheckThePackages() {
        ServiceUpgradeValidationRequest request = createRequest("7.3.2", "14", clusterView(true), true);

        underTest.validate(request);

        verify(embeddedDatabaseVersionService, never()).isUpgradePermitted(any(), any(), any(), any());
    }

    @Test
    void testValidateDatalakeCreatedBeforeCb23190WithDatabaseServerCrnIsExternal() {
        // data lakes created before CB-23190 have no datalake database availability type but an RDS-backed database
        Database database = new Database();
        database.setExternalDatabaseAvailabilityType(HA);
        database.setDatalakeDatabaseAvailabilityType(null);
        database.setExternalDatabaseEngineVersion("11");
        ServiceUpgradeValidationRequest request = createRequest("7.3.1", database, clusterView(true), true, Map.of(), Map.of());

        UpgradeValidationFailedException exception = assertThrows(UpgradeValidationFailedException.class, () -> underTest.validate(request));

        assertEquals(EXTERNAL_MESSAGE, exception.getMessage());
        verify(embeddedDatabaseVersionService, never()).isUpgradePermitted(any(), any(), any(), any());
    }

    @Test
    void testValidateDatalakeCreatedBeforeCb23190WithDatabaseServerCrnPassesWithPostgreSql14() {
        Database database = new Database();
        database.setExternalDatabaseAvailabilityType(HA);
        database.setDatalakeDatabaseAvailabilityType(null);
        database.setExternalDatabaseEngineVersion("14");
        ServiceUpgradeValidationRequest request = createRequest("7.3.1", database, clusterView(true), true, Map.of(), Map.of());

        underTest.validate(request);

        verify(embeddedDatabaseVersionService, never()).isUpgradePermitted(any(), any(), any(), any());
    }

    @Test
    void testValidateWhenClusterIsMissingThenExternalBranchIsUsed() {
        ServiceUpgradeValidationRequest request = createRequest("7.3.1", "11", null, true);

        UpgradeValidationFailedException exception = assertThrows(UpgradeValidationFailedException.class, () -> underTest.validate(request));

        assertEquals(EXTERNAL_MESSAGE, exception.getMessage());
        verify(embeddedDatabaseVersionService, never()).isUpgradePermitted(any(), any(), any(), any());
    }

    private ClusterView clusterView(boolean externalDatabase) {
        when(clusterView.hasExternalDatabase()).thenReturn(externalDatabase);
        return clusterView;
    }

    private ServiceUpgradeValidationRequest createRequest(String targetRuntime, String databaseEngineVersion, ClusterView cluster,
            boolean upgradePermitted) {
        return createRequest(targetRuntime, databaseEngineVersion, cluster, upgradePermitted, Map.of(), Map.of());
    }

    private ServiceUpgradeValidationRequest createRequest(String targetRuntime, String databaseEngineVersion, ClusterView cluster,
            boolean upgradePermitted, Map<String, String> currentPackages, Map<String, String> targetPackages) {
        Database database = new Database();
        database.setExternalDatabaseEngineVersion(databaseEngineVersion);
        return createRequest(targetRuntime, database, cluster, upgradePermitted, currentPackages, targetPackages);
    }

    private ServiceUpgradeValidationRequest createRequest(String targetRuntime, Database database, ClusterView cluster, boolean upgradePermitted,
            Map<String, String> currentPackages, Map<String, String> targetPackages) {
        when(stackDto.getDatabase()).thenReturn(database);
        when(stackDto.getCluster()).thenReturn(cluster);
        if (cluster != null && !cluster.hasExternalDatabase()) {
            when(embeddedDatabaseVersionService.isUpgradePermitted(any(), any(), eq(database.getExternalDatabaseEngineVersion()), eq(targetRuntime)))
                    .thenReturn(upgradePermitted);
        }
        ClusterUpgradeProperties properties = ClusterUpgradePropertiesTestUtils.withPackageVersions(currentPackages, targetPackages, targetRuntime);
        return ServiceUpgradeValidationRequestTestUtils.of(stackDto, properties);
    }

}
