package com.sequenceiq.cloudbreak.controller.v4;

import static com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider.doAs;
import static com.sequenceiq.cloudbreak.common.domain.SslCertStatus.OUTDATED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.StackType;
import com.sequenceiq.cloudbreak.api.endpoint.v4.dto.NameOrCrn;
import com.sequenceiq.cloudbreak.api.endpoint.v4.rotation.requests.StackDatabaseServerCertificateStatusV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.rotation.requests.StackV4SecretRotationRequest;
import com.sequenceiq.cloudbreak.api.endpoint.v4.rotation.response.StackDatabaseServerCertificateStatusV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.rotation.response.StackDatabaseServerCertificateStatusV4Responses;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.ChangeImageCatalogV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.DiskUpdateRequest;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.RotateSaltPasswordRequest;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.StackResourceUpdateRequest;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.StackVerticalScaleV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.UpdateFallbackInstanceTypesV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.UpdateNetworkCidrsRequest;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.cluster.cm.ClouderaManagerV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.SaltPasswordStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.SaltPasswordStatusResponse;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.rotaterdscert.StackRotateRdsCertificateV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.upgrade.StackCcmUpgradeV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.upgrade.UpgradeReinitiableV4Response;
import com.sequenceiq.cloudbreak.api.model.CcmUpgradeResponseType;
import com.sequenceiq.cloudbreak.api.model.RotateRdsCertResponseType;
import com.sequenceiq.cloudbreak.api.model.RotateSaltPasswordReason;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.service.migraterds.StackMigrateRdsService;
import com.sequenceiq.cloudbreak.service.rotaterdscert.StackRotateRdsCertificateService;
import com.sequenceiq.cloudbreak.service.stack.StackService;
import com.sequenceiq.cloudbreak.service.stack.flow.StackOperationService;
import com.sequenceiq.cloudbreak.service.stack.flow.StackRotationService;
import com.sequenceiq.cloudbreak.service.upgrade.ccm.StackCcmUpgradeService;
import com.sequenceiq.cloudbreak.structuredevent.CloudbreakRestRequestThreadLocalService;
import com.sequenceiq.distrox.api.v1.distrox.model.upgrade.reinit.UpgradeReinitiateStatus;
import com.sequenceiq.distrox.v1.distrox.StackOperations;
import com.sequenceiq.distrox.v1.distrox.StackUpgradeOperations;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.flow.api.model.FlowType;

@ExtendWith(MockitoExtension.class)
class StackV4ControllerTest {

    private static final String USER_CRN = "crn:cdp:iam:us-west-1:hortonworks:user:test@test.com";

    private static final String STACK_CRN = "crn:cdp:datalake:us-west-1:hortonworks:datalake:guid";

    private static final long WORKSPACE_ID = 1236L;

    private static final String ACCOUNT_ID = "hortonworks";

    private static final String STACK_NAME = "stack name";

    @Mock
    private StackOperations stackOperations;

    @Mock
    private StackOperationService stackOperationService;

    @Mock
    private CloudbreakRestRequestThreadLocalService restRequestThreadLocalService;

    @Mock
    private StackCcmUpgradeService stackCcmUpgradeService;

    @Mock
    private StackUpgradeOperations stackUpgradeOperations;

    @Mock
    private StackRotateRdsCertificateService stackRotateRdsCertificateService;

    @Mock
    private StackMigrateRdsService migrateRdsService;

    @Mock
    private StackService stackService;

    @Mock
    private StackRotationService stackRotationService;

    @InjectMocks
    private StackV4Controller underTest;

    @BeforeEach
    void setUp() {
        lenient().when(restRequestThreadLocalService.getRequestedWorkspaceId()).thenReturn(WORKSPACE_ID);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void forwardsComponentsForDatalakeUpgradeAndPreparation(boolean prepare) {
        ClouderaManagerV4Request components = new ClouderaManagerV4Request();
        FlowIdentifier flow = new FlowIdentifier(FlowType.FLOW_CHAIN, "flow");
        if (prepare) {
            when(stackUpgradeOperations.prepareClusterUpgrade(NameOrCrn.ofCrn(STACK_CRN), ACCOUNT_ID, "image", components)).thenReturn(flow);
            assertSame(flow, doAs(USER_CRN,
                    () -> underTest.prepareClusterUpgradeByCrnInternal(WORKSPACE_ID, STACK_CRN, "image", USER_CRN, components)));
        } else {
            when(stackUpgradeOperations.upgradeCluster(NameOrCrn.ofName(STACK_NAME), ACCOUNT_ID, "image", false, components)).thenReturn(flow);
            assertSame(flow, doAs(USER_CRN,
                    () -> underTest.upgradeClusterByNameInternal(WORKSPACE_ID, STACK_NAME, "image", USER_CRN, false, components)));
        }
    }

    @Test
    void changeImageCatalogInternalTest() {
        String imageCatalog = "image-catalog";
        ChangeImageCatalogV4Request request = new ChangeImageCatalogV4Request();
        request.setImageCatalog(imageCatalog);

        underTest.changeImageCatalogInternal(WORKSPACE_ID, STACK_NAME, USER_CRN, request);

        verify(stackOperations).changeImageCatalog(NameOrCrn.ofName(STACK_NAME), WORKSPACE_ID, imageCatalog);
    }

    @Test
    void rangerRazEnabledTest() {
        String stackCrn = "test-crn";

        underTest.rangerRazEnabledInternal(WORKSPACE_ID, stackCrn, USER_CRN);

        verify(stackOperationService).rangerRazEnabled(stackCrn);
    }

    @Test
    void verticalScalingValidateByNameDelegatesToStackOperations() {
        StackVerticalScaleV4Request request = new StackVerticalScaleV4Request();
        Stack stack = mock(Stack.class);
        when(stackService.getByNameOrCrnAndWorkspaceIdWithLists(NameOrCrn.ofName(STACK_NAME), WORKSPACE_ID)).thenReturn(stack);

        underTest.verticalScalingValidateByName(WORKSPACE_ID, STACK_NAME, USER_CRN, request);

        verify(stackOperations).validateVerticalScaling(stack, request);
    }

    @Test
    void updateFallbackInstanceTypesByNameDelegatesToStackOperations() {
        UpdateFallbackInstanceTypesV4Request request = new UpdateFallbackInstanceTypesV4Request();

        underTest.updateFallbackInstanceTypesByName(WORKSPACE_ID, STACK_NAME, USER_CRN, request);

        verify(stackOperations).updateFallbackInstanceTypes(NameOrCrn.ofName(STACK_NAME), WORKSPACE_ID,
                EnumSet.of(StackType.DATALAKE), request);
    }

    @Test
    void generateImageCatalogInternalTest() {
        underTest.generateImageCatalogInternal(WORKSPACE_ID, STACK_NAME, USER_CRN);

        verify(stackOperations).generateImageCatalog(NameOrCrn.ofName(STACK_NAME), WORKSPACE_ID);
    }

    @Test
    void testCcmUpgrade() {
        FlowIdentifier flowId = new FlowIdentifier(FlowType.FLOW, "1");
        StackCcmUpgradeV4Response actual = new StackCcmUpgradeV4Response(CcmUpgradeResponseType.TRIGGERED, flowId, null, STACK_CRN);
        when(stackCcmUpgradeService.upgradeCcm(NameOrCrn.ofCrn(STACK_CRN))).thenReturn(actual);
        StackCcmUpgradeV4Response result = underTest.upgradeCcmByCrnInternal(WORKSPACE_ID, STACK_CRN, USER_CRN);
        assertSame(actual, result);
    }

    @Test
    void rotateSaltPasswordInternal() {
        String stackCrn = "crn";
        RotateSaltPasswordRequest request = new RotateSaltPasswordRequest(com.sequenceiq.cloudbreak.api.model.RotateSaltPasswordReason.MANUAL);

        doAs(USER_CRN, () -> underTest.rotateSaltPasswordInternal(WORKSPACE_ID, stackCrn, request, USER_CRN));

        verify(stackOperations).rotateSaltPassword(NameOrCrn.ofCrn(stackCrn), ACCOUNT_ID, RotateSaltPasswordReason.MANUAL);
    }

    @Test
    void getSaltPasswordStatus() {
        String stackCrn = "crn";
        when(stackOperations.getSaltPasswordStatus(NameOrCrn.ofCrn(stackCrn), ACCOUNT_ID)).thenReturn(SaltPasswordStatus.OK);

        SaltPasswordStatusResponse response = doAs(USER_CRN, () -> underTest.getSaltPasswordStatus(WORKSPACE_ID, stackCrn));

        assertEquals(SaltPasswordStatus.OK, response.getStatus());
    }

    @Test
    void modifyProxyConfigInternal() {
        String stackCrn = "crn";
        String previousProxyConfigCrn = "proxy-crn";

        doAs(USER_CRN, () -> underTest.modifyProxyConfigInternal(WORKSPACE_ID, stackCrn, previousProxyConfigCrn, USER_CRN));

        verify(stackOperations).modifyProxyConfig(NameOrCrn.ofCrn(stackCrn), ACCOUNT_ID, previousProxyConfigCrn);
    }

    @Test
    void testGetClusterUpgradeReinitiableByNameInternal() {
        UpgradeReinitiableV4Response upgradeReinitiableV4Response = getUpgradeReinitiableV4Response();
        when(stackUpgradeOperations.upgradeReinitiable(NameOrCrn.ofName(STACK_NAME), WORKSPACE_ID)).thenReturn(upgradeReinitiableV4Response);

        UpgradeReinitiableV4Response result = underTest.getClusterUpgradeReinitiableByNameInternal(WORKSPACE_ID, STACK_NAME, USER_CRN);

        assertEquals(upgradeReinitiableV4Response, result);
    }

    private UpgradeReinitiableV4Response getUpgradeReinitiableV4Response() {
        return new UpgradeReinitiableV4Response(
                UpgradeReinitiateStatus.NON_REINITIABLE,
                "There were no upgrades for this cluster, therefore upgrade reinitiation is not needed."
        );
    }

    @Test
    void prewarmInternalUpgradeStillUsesExistingService() {
        FlowIdentifier flow = new FlowIdentifier(FlowType.FLOW, "pollId");
        when(stackUpgradeOperations.upgradeCluster(NameOrCrn.ofName(STACK_NAME), ACCOUNT_ID, "image", false, null)).thenReturn(flow);

        FlowIdentifier result = doAs(USER_CRN,
                () -> underTest.upgradeClusterByNameInternal(WORKSPACE_ID, STACK_NAME, "image", USER_CRN, false, null));

        assertEquals(flow, result);
    }

    @Test
    void testPrepareClusterUpgradeByCrnInternal() {
        String imageId = "imageId";
        FlowIdentifier flowIdentifier = new FlowIdentifier(FlowType.FLOW, "pollId");
        when(stackUpgradeOperations.prepareClusterUpgrade(NameOrCrn.ofCrn(STACK_CRN), ACCOUNT_ID, imageId, null)).thenReturn(flowIdentifier);

        FlowIdentifier result = doAs(USER_CRN, () -> underTest.prepareClusterUpgradeByCrnInternal(WORKSPACE_ID, STACK_CRN, imageId, USER_CRN, null));

        assertEquals(flowIdentifier, result);
    }

    @Test
    void syncTest() {
        FlowIdentifier flowIdentifier = mock(FlowIdentifier.class);
        when(stackOperations.sync(NameOrCrn.ofName(STACK_NAME), ACCOUNT_ID, EnumSet.of(StackType.WORKLOAD, StackType.DATALAKE))).thenReturn(flowIdentifier);

        FlowIdentifier result = doAs(USER_CRN, () -> underTest.sync(WORKSPACE_ID, STACK_NAME, "dummyAccountId"));

        assertThat(result).isSameAs(flowIdentifier);
    }

    @Test
    void testRotateRdsCertificate() {
        FlowIdentifier flowId = new FlowIdentifier(FlowType.FLOW, "1");
        StackRotateRdsCertificateV4Response actual = new StackRotateRdsCertificateV4Response(RotateRdsCertResponseType.TRIGGERED, flowId, null, STACK_CRN);
        when(stackRotateRdsCertificateService.rotateRdsCertificate(NameOrCrn.ofCrn(STACK_CRN), ACCOUNT_ID)).thenReturn(actual);
        StackRotateRdsCertificateV4Response result = doAs(USER_CRN, () ->
                underTest.rotateRdsCertificateByCrnInternal(WORKSPACE_ID, STACK_CRN, USER_CRN));
        assertSame(actual, result);
    }

    @Test
    public void testListDatabaseServersCertificateStatus() {
        StackDatabaseServerCertificateStatusV4Request request = new StackDatabaseServerCertificateStatusV4Request();

        StackDatabaseServerCertificateStatusV4Response mockResponse1 = new StackDatabaseServerCertificateStatusV4Response();
        mockResponse1.setSslStatus(OUTDATED);
        mockResponse1.setCrn("crn-1");

        StackDatabaseServerCertificateStatusV4Response mockResponse2 = new StackDatabaseServerCertificateStatusV4Response();
        mockResponse2.setSslStatus(OUTDATED);
        mockResponse2.setCrn("crn-2");

        List<StackDatabaseServerCertificateStatusV4Response> mockResponsesList = Arrays.asList(mockResponse1, mockResponse2);
        StackDatabaseServerCertificateStatusV4Responses mockClusterResponses = new StackDatabaseServerCertificateStatusV4Responses();
        mockClusterResponses.setResponses(mockResponsesList);

        when(stackOperationService.listDatabaseServersCertificateStatus(request, USER_CRN)).thenReturn(mockClusterResponses);

        StackDatabaseServerCertificateStatusV4Responses result = doAs(USER_CRN, () ->
                underTest.internalListDatabaseServersCertificateStatus(0L, request, USER_CRN));

        assertNotNull(result);
        assertEquals(2, result.getResponses().size());

        StackDatabaseServerCertificateStatusV4Response resultResponse1 = result.getResponses()
                .stream()
                .filter(e -> e.getCrn().equals("crn-1"))
                .findFirst()
                .get();
        assertEquals(OUTDATED, resultResponse1.getSslStatus());
        assertEquals("crn-1", resultResponse1.getCrn());

        StackDatabaseServerCertificateStatusV4Response resultResponse2 = result.getResponses()
                .stream()
                .filter(e -> e.getCrn().equals("crn-2"))
                .findFirst()
                .get();
        assertEquals(OUTDATED, resultResponse2.getSslStatus());
        assertEquals("crn-2", resultResponse2.getCrn());

        verify(stackOperationService, times(1)).listDatabaseServersCertificateStatus(request, USER_CRN);
    }

    @Test
    void testUpdateRootVolumeByStackCrn() throws Exception {
        DiskUpdateRequest diskUpdateRequest = mock(DiskUpdateRequest.class);
        doAs(USER_CRN, () -> {
            try {
                underTest.updateRootVolumeByStackCrnInternal(WORKSPACE_ID, STACK_CRN, diskUpdateRequest, USER_CRN);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        verify(stackOperationService).rootVolumeDiskUpdate(NameOrCrn.ofCrn(STACK_CRN), diskUpdateRequest, "hortonworks");
    }

    @Test
    void testDiskUpdateValidateByCrnInternal() {
        DiskUpdateRequest diskUpdateRequest = mock(DiskUpdateRequest.class);
        doAs(USER_CRN, () -> underTest.validateDiskUpdateByCrnInternal(WORKSPACE_ID, STACK_CRN, diskUpdateRequest));

        verify(stackOperationService).validateStackDiskUpdate(NameOrCrn.ofCrn(STACK_CRN), diskUpdateRequest, ACCOUNT_ID);
    }

    @Test
    void testValidateRootVolumeUpdateByCrnInternal() {
        DiskUpdateRequest diskUpdateRequest = mock(DiskUpdateRequest.class);
        doAs(USER_CRN, () -> underTest.validateRootVolumeUpdateByCrnInternal(WORKSPACE_ID, STACK_CRN, diskUpdateRequest));

        verify(stackOperationService).validateRootVolumeDiskUpdate(NameOrCrn.ofCrn(STACK_CRN), diskUpdateRequest, ACCOUNT_ID);
    }

    @Test
    void testMigrateDatabaseByCrnInternal() {
        doAs(USER_CRN, () -> {
            underTest.migrateDatabaseByCrnInternal(WORKSPACE_ID, STACK_CRN, USER_CRN);
        });
        verify(migrateRdsService).migrateRds(NameOrCrn.ofCrn(STACK_CRN), "hortonworks");
    }

    @Test
    void testEnableEncryptionProfileByCrn() {
        String encryptionProfileCrn = "epCrn";
        doAs(USER_CRN, () -> {
            underTest.enableEncryptionProfileByCrn(WORKSPACE_ID, STACK_CRN, encryptionProfileCrn);
        });
        verify(stackOperationService).enableEncryptionProfileOnCluster(NameOrCrn.ofCrn(STACK_CRN), "hortonworks", encryptionProfileCrn);
    }

    @Test
    void testTriggerUserDefinedTagsUpdateInternal() {
        Map<String, String> userDefinedTags = Map.of("owner", "john doe");
        doAs(USER_CRN, () -> {
            underTest.triggerUserDefinedTagsUpdateInternal(WORKSPACE_ID, STACK_CRN, userDefinedTags);
        });
        verify(stackOperationService).triggerUserDefinedTagsUpdate(STACK_CRN, ACCOUNT_ID, userDefinedTags);
    }

    @Test
    void testUpdateVolumeResourcesByCrnInternal() {
        StackResourceUpdateRequest request = new StackResourceUpdateRequest();
        doAs(USER_CRN, () -> {
            underTest.updateStackVolumeResourcesByCrn(WORKSPACE_ID, request, USER_CRN);
        });
        verify(stackOperationService).updateVolumeResourcesByCrn(request, ACCOUNT_ID);
    }

    @Test
    void testUpdateNetworkCidrsByEnvironmentInternal() {
        List<String> networkCidrs = List.of("10.84.128.0/17", "10.84.0.0/17");
        String envCrn = "crn:cdp:environments:us-west-1:acc:environment:env";
        UpdateNetworkCidrsRequest request = new UpdateNetworkCidrsRequest(networkCidrs);
        doAs(USER_CRN, () -> {
            underTest.updateNetworkCidrsByEnvironmentInternal(WORKSPACE_ID, envCrn, request);
        });
        verify(stackOperationService).updateNetworkCidrsForEnvironment(envCrn, networkCidrs);
    }

    @Test
    void rotateSecretsDropsMaintenanceWindowProperties() {
        StackV4SecretRotationRequest request = new StackV4SecretRotationRequest();
        request.setCrn(STACK_CRN);
        request.setSecret("SECRET_TYPE");
        request.setAdditionalProperties(Map.of(
                "maintenance-window-task-id", "10",
                "maintenance-window-run-id", "20",
                "ignore-prevalidate-errors", "true"));

        underTest.rotateSecrets(WORKSPACE_ID, request, USER_CRN);

        verify(stackRotationService).rotateSecrets(STACK_CRN, List.of("SECRET_TYPE"), null, Map.of("ignore-prevalidate-errors", "true"));
    }
}
