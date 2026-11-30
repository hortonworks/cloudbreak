package com.sequenceiq.cloudbreak.service.stack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.cloud.model.AutoscaleRecommendation;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmTypes;
import com.sequenceiq.cloudbreak.cloud.model.ExtendedCloudCredential;
import com.sequenceiq.cloudbreak.cloud.model.PlatformDisks;
import com.sequenceiq.cloudbreak.cloud.model.PlatformRecommendation;
import com.sequenceiq.cloudbreak.cloud.model.ResizeRecommendation;
import com.sequenceiq.cloudbreak.cloud.model.ScaleRecommendation;
import com.sequenceiq.cloudbreak.cloud.model.VmType;
import com.sequenceiq.cloudbreak.cloud.service.CloudParameterService;
import com.sequenceiq.cloudbreak.cmtemplate.CmTemplateProcessorFactory;
import com.sequenceiq.cloudbreak.common.exception.NotFoundException;
import com.sequenceiq.cloudbreak.common.service.TransactionService;
import com.sequenceiq.cloudbreak.converter.spi.CredentialToExtendedCloudCredentialConverter;
import com.sequenceiq.cloudbreak.domain.Blueprint;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.cluster.Cluster;
import com.sequenceiq.cloudbreak.dto.credential.Credential;
import com.sequenceiq.cloudbreak.service.blueprint.BlueprintService;
import com.sequenceiq.cloudbreak.service.blueprint.BlueprintTextProcessorFactory;
import com.sequenceiq.cloudbreak.service.environment.credential.CredentialClientService;
import com.sequenceiq.cloudbreak.template.processor.BlueprintTextProcessor;
import com.sequenceiq.cloudbreak.workspace.model.Tenant;
import com.sequenceiq.cloudbreak.workspace.model.Workspace;
import com.sequenceiq.common.api.type.CdpResourceType;
import com.sequenceiq.common.model.Architecture;

@ExtendWith(MockitoExtension.class)
class CloudResourceAdvisorTest {

    private static final String VERSION_7_2_1 = "7.2.1";

    private static final String VERSION_7_2_0 = "7.2.0";

    private static final String TEST_BLUEPRINT_NAME = "testBp";

    private static final String USER_CRN = "crn:cdp:iam:us-west-1:account1:user:user1";

    @Mock
    private Workspace workspace;

    @Mock
    private BlueprintTextProcessor blueprintTextProcessor;

    @Mock
    private CredentialClientService credentialClientService;

    @Mock
    private CloudParameterService cloudParameterService;

    @Mock
    private CredentialToExtendedCloudCredentialConverter extendedCloudCredentialConverter;

    @Mock
    private TransactionService transactionService;

    @Mock
    private VmAdvisor vmAdvisor;

    @InjectMocks
    private CloudResourceAdvisor underTest;

    @Mock
    private BlueprintService blueprintService;

    @Mock
    private Blueprint blueprint;

    @Mock
    private BlueprintTextProcessorFactory blueprintTextProcessorFactory;

    @Mock
    private CmTemplateProcessorFactory cmTemplateProcessorFactory;

    @Mock
    private EntitlementService entitlementService;

    @Mock
    private Credential credential;

    @Mock
    private ExtendedCloudCredential extendedCloudCredential;

    @Test
    void testRecommendAutoscaleWhenCloudManagerVersionLessThanEqualTo720() {
        when(blueprintTextProcessor.getVersion()).thenReturn(java.util.Optional.of(VERSION_7_2_0));
        Blueprint blueprint = createBlueprint();
        when(entitlementService.getEntitlements(anyString())).thenReturn(Collections.emptyList());
        when(blueprintTextProcessorFactory.createBlueprintTextProcessor("{\"Blueprints\":{123:2}}")).thenReturn(blueprintTextProcessor);
        when(blueprintService.getByNameForWorkspaceId(any(), anyLong())).thenReturn(blueprint);
        assertEquals(new AutoscaleRecommendation(Set.of(), Set.of()),
                ThreadBasedUserCrnProvider.doAs(USER_CRN, () -> underTest.getAutoscaleRecommendation(workspace.getId(), TEST_BLUEPRINT_NAME)));
    }

    @Test
    void testRecommendAutoscaleWhenCloudManagerVersionGreaterThanEqualTo721() {
        when(blueprintTextProcessor.getVersion()).thenReturn(Optional.of(VERSION_7_2_1));
        when(entitlementService.getEntitlements(anyString())).thenReturn(Collections.emptyList());
        Blueprint blueprint = createBlueprint();
        when(blueprintTextProcessorFactory.createBlueprintTextProcessor("{\"Blueprints\":{123:2}}")).thenReturn(blueprintTextProcessor);
        when(blueprintTextProcessor.recommendAutoscale(any(), any())).thenReturn(new AutoscaleRecommendation(Set.of("compute"), Set.of("compute")));
        when(blueprintService.getByNameForWorkspaceId(any(), anyLong())).thenReturn(blueprint);
        assertEquals(new AutoscaleRecommendation(Set.of("compute"), Set.of("compute")),
                ThreadBasedUserCrnProvider.doAs(USER_CRN, () -> underTest.getAutoscaleRecommendation(workspace.getId(), TEST_BLUEPRINT_NAME)));
    }

    @Test
    void testGetAutoscaleRecommendationForStackWithoutBlueprintEntity() {
        when(blueprintTextProcessor.getVersion()).thenReturn(Optional.of(VERSION_7_2_1));
        when(entitlementService.getEntitlements(anyString())).thenReturn(Collections.emptyList());
        when(blueprintTextProcessorFactory.createBlueprintTextProcessor("{\"Blueprints\":{123:2}}")).thenReturn(blueprintTextProcessor);
        when(blueprintTextProcessor.recommendAutoscale(any(), any())).thenReturn(new AutoscaleRecommendation(Set.of("compute"), Set.of("compute")));

        Stack stack = new Stack();
        stack.setResourceCrn("crn:cdp:datahub:us-west-1:account1:cluster:id");
        Cluster cluster = new Cluster();
        cluster.setExtendedBlueprintText("{\"Blueprints\":{123:2}}");
        stack.setCluster(cluster);

        assertEquals(new AutoscaleRecommendation(Set.of("compute"), Set.of("compute")),
                ThreadBasedUserCrnProvider.doAs(USER_CRN, () -> underTest.getAutoscaleRecommendation(stack)));
    }

    @Test
    void throwsNotFoundWhenStackHasNoBlueprintAtAll() {
        Stack stack = new Stack();
        stack.setResourceCrn("crn:cdp:datahub:us-west-1:account1:cluster:id");
        Cluster cluster = new Cluster();
        stack.setCluster(cluster);

        assertThrows(NotFoundException.class,
                () -> ThreadBasedUserCrnProvider.doAs(USER_CRN, () -> underTest.getAutoscaleRecommendation(stack)));
    }

    @Test
    void testRecommendAutoscaleWhenComputeHasBlackListedRole() {
        when(blueprintTextProcessor.getVersion()).thenReturn(Optional.of(VERSION_7_2_1));
        when(entitlementService.getEntitlements(anyString())).thenReturn(Collections.emptyList());
        Blueprint blueprint = createBlueprint();
        when(blueprintTextProcessorFactory.createBlueprintTextProcessor("{\"Blueprints\":{123:2}}")).thenReturn(blueprintTextProcessor);
        when(blueprintTextProcessor.recommendAutoscale(any(), any())).thenReturn(new AutoscaleRecommendation(Set.of(), Set.of()));
        when(blueprintService.getByNameForWorkspaceId(any(), anyLong())).thenReturn(blueprint);
        assertEquals(new AutoscaleRecommendation(Set.of(), Set.of()),
                ThreadBasedUserCrnProvider.doAs(USER_CRN, () -> underTest.getAutoscaleRecommendation(workspace.getId(), TEST_BLUEPRINT_NAME)));
    }

    @Test
    void testReturnEmptyScaleRecommendationForBlueprintWhenCloudManagerVersionLessThanEqualTo720() {
        when(blueprintTextProcessor.getVersion()).thenReturn(java.util.Optional.of(VERSION_7_2_0));
        when(entitlementService.getEntitlements(anyString())).thenReturn(Collections.emptyList());
        Blueprint blueprint = createBlueprint();
        when(blueprintTextProcessorFactory.createBlueprintTextProcessor("{\"Blueprints\":{123:2}}")).thenReturn(blueprintTextProcessor);
        when(blueprintTextProcessor.recommendResize(anyList(), any())).thenReturn(new ResizeRecommendation(Set.of(), Set.of()));
        ScaleRecommendation scaleRecommendation = ThreadBasedUserCrnProvider.doAs(USER_CRN,
                () -> underTest.createForBlueprint(this.workspace.getId(), blueprint));
        assertEquals(new AutoscaleRecommendation(Set.of(), Set.of()), scaleRecommendation.getAutoscaleRecommendation());
        assertEquals(new ResizeRecommendation(Set.of(), Set.of()), scaleRecommendation.getResizeRecommendation());
    }

    @Test
    void testReturnScaleRecommendationForBlueprintWhenCloudManagerVersionGreaterThanEqualTo721() {
        when(blueprintTextProcessor.getVersion()).thenReturn(java.util.Optional.of(VERSION_7_2_1));
        when(entitlementService.getEntitlements(anyString())).thenReturn(Collections.emptyList());
        Blueprint blueprint = createBlueprint();
        when(blueprintTextProcessorFactory.createBlueprintTextProcessor("{\"Blueprints\":{123:2}}")).thenReturn(blueprintTextProcessor);
        when(blueprintTextProcessor.recommendAutoscale(any(), any())).thenReturn(new AutoscaleRecommendation(Set.of("compute"), Set.of("compute")));
        when(blueprintTextProcessor.recommendResize(anyList(), any())).thenReturn(new ResizeRecommendation(Set.of("compute"), Set.of("compute")));
        ScaleRecommendation scaleRecommendation = ThreadBasedUserCrnProvider.doAs(USER_CRN,
                () -> underTest.createForBlueprint(this.workspace.getId(), blueprint));
        assertEquals(new AutoscaleRecommendation(Set.of("compute"), Set.of("compute")), scaleRecommendation.getAutoscaleRecommendation());
        assertEquals(new ResizeRecommendation(Set.of("compute"), Set.of("compute")), scaleRecommendation.getResizeRecommendation());
    }

    @Test
    void testGetPlatformRecommendationForBluePrint() throws TransactionService.TransactionExecutionException {
        when(credentialClientService.getByName(anyString())).thenReturn(credential);
        Blueprint blueprint = createBlueprint();
        when(blueprintService.getByNameForWorkspaceId(any(), any())).thenReturn(blueprint);
        when(blueprintTextProcessorFactory.createBlueprintTextProcessor("{\"Blueprints\":{123:2}}")).thenReturn(blueprintTextProcessor);
        when(cloudParameterService.getDiskTypes()).thenReturn(new PlatformDisks(new HashMap<>(), new HashMap<>(), new HashMap<>(), new HashMap<>()));
        when(transactionService.required(any(Supplier.class))).thenReturn(Map.of("gatewayGroup", "master", "architecture", "arm64"));
        when(vmAdvisor.recommendVmTypes(any(), any(), any(), any(), any(), any())).thenReturn(new CloudVmTypes(new HashMap<>(), new HashMap<>()));
        when(blueprintTextProcessor.recommendResize(any(), any())).thenReturn(new ResizeRecommendation(Set.of(), Set.of()));

        underTest.createForBlueprint(workspace.getId(), "definitionName", TEST_BLUEPRINT_NAME, "credName",
                "region", "platformVariant", "az1", CdpResourceType.DATAHUB);

        verify(vmAdvisor).recommendVmTypes(any(), any(), any(), any(), any(), eq(Architecture.ARM64));
    }

    @Test
    void testGetPlatformRecommendationForBluePrintUsesDeprecatedVmTypesForAvailabilityZone() throws TransactionService.TransactionExecutionException {
        when(credentialClientService.getByName(anyString())).thenReturn(credential);
        when(credential.cloudPlatform()).thenReturn("AWS");
        when(credential.getAccount()).thenReturn("acc");
        when(entitlementService.getEntitlements("acc")).thenReturn(Collections.emptyList());
        Blueprint blueprint = createBlueprint();
        when(blueprintService.getByNameForWorkspaceId(any(), any())).thenReturn(blueprint);
        when(blueprintTextProcessorFactory.createBlueprintTextProcessor("{\"Blueprints\":{123:2}}")).thenReturn(blueprintTextProcessor);
        when(blueprintTextProcessor.getComponentsByHostGroup()).thenReturn(Map.of("master", Set.of("CM_SERVER")));
        when(blueprintTextProcessor.getCardinalityByHostGroup()).thenReturn(Map.of("master", com.sequenceiq.cloudbreak.cloud.model.InstanceCount.EXACTLY_ONE));
        when(blueprintTextProcessor.getVersion()).thenReturn(Optional.of(VERSION_7_2_0));
        when(blueprintTextProcessor.recommendResize(anyList(), any())).thenReturn(new ResizeRecommendation(Set.of(), Set.of()));
        when(cloudParameterService.getDiskTypes()).thenReturn(new PlatformDisks(new HashMap<>(), new HashMap<>(), new HashMap<>(), new HashMap<>()));
        when(transactionService.required(any(Supplier.class))).thenReturn(Map.of("gatewayGroup", "master", "architecture", "arm64"));

        Set<VmType> availableVmTypes = Set.of(VmType.vmType("m5.xlarge"));
        Set<VmType> deprecatedVmTypes = Set.of(VmType.vmType("m4.xlarge"));
        CloudVmTypes cloudVmTypes = new CloudVmTypes(
                Map.of("az1", availableVmTypes),
                Map.of("az1", deprecatedVmTypes),
                new HashMap<>());
        when(vmAdvisor.recommendVmTypes(any(), any(), any(), any(), any(), any())).thenReturn(cloudVmTypes);

        PlatformRecommendation recommendation = underTest.createForBlueprint(workspace.getId(), "definitionName", TEST_BLUEPRINT_NAME, "credName",
                "region", "platformVariant", "az1", CdpResourceType.DATAHUB);

        assertEquals(availableVmTypes, recommendation.getVirtualMachines());
        assertEquals(deprecatedVmTypes, recommendation.getDeprecatedVirtualMachines());
    }

    @Test
    void testGetPlatformRecommendationForBluePrintReturnsEmptyDeprecatedWhenDeprecatedCloudVmResponsesIsNull()
            throws TransactionService.TransactionExecutionException {
        when(credentialClientService.getByName(anyString())).thenReturn(credential);
        when(credential.cloudPlatform()).thenReturn("AWS");
        when(credential.getAccount()).thenReturn("acc");
        when(entitlementService.getEntitlements("acc")).thenReturn(Collections.emptyList());
        Blueprint blueprint = createBlueprint();
        when(blueprintService.getByNameForWorkspaceId(any(), any())).thenReturn(blueprint);
        when(blueprintTextProcessorFactory.createBlueprintTextProcessor("{\"Blueprints\":{123:2}}")).thenReturn(blueprintTextProcessor);
        when(blueprintTextProcessor.getComponentsByHostGroup()).thenReturn(Map.of("master", Set.of("CM_SERVER")));
        when(blueprintTextProcessor.getCardinalityByHostGroup()).thenReturn(Map.of("master", com.sequenceiq.cloudbreak.cloud.model.InstanceCount.EXACTLY_ONE));
        when(blueprintTextProcessor.getVersion()).thenReturn(Optional.of(VERSION_7_2_0));
        when(blueprintTextProcessor.recommendResize(anyList(), any())).thenReturn(new ResizeRecommendation(Set.of(), Set.of()));
        when(cloudParameterService.getDiskTypes()).thenReturn(new PlatformDisks(new HashMap<>(), new HashMap<>(), new HashMap<>(), new HashMap<>()));
        when(transactionService.required(any(Supplier.class))).thenReturn(Map.of("gatewayGroup", "master", "architecture", "arm64"));

        Set<VmType> expectedAvailableVmTypes = Set.of(VmType.vmType("m5.2xlarge"));
        Map<String, Set<VmType>> cloudVmResponses = new LinkedHashMap<>();
        cloudVmResponses.put("az2", expectedAvailableVmTypes);
        cloudVmResponses.put("az1", Set.of(VmType.vmType("m5.xlarge")));
        CloudVmTypes cloudVmTypes = new CloudVmTypes(cloudVmResponses, new HashMap<>());
        cloudVmTypes.setDeprecatedCloudVmResponses(null);
        when(vmAdvisor.recommendVmTypes(any(), any(), any(), any(), any(), any())).thenReturn(cloudVmTypes);

        PlatformRecommendation recommendation = underTest.createForBlueprint(workspace.getId(), "definitionName", TEST_BLUEPRINT_NAME, "credName",
                "region", "platformVariant", null, CdpResourceType.DATAHUB);

        assertEquals(expectedAvailableVmTypes, recommendation.getVirtualMachines());
        assertEquals(Collections.emptySet(), recommendation.getDeprecatedVirtualMachines());
    }

    @Test
    void testGetPlatformRecommendationForBluePrintUsesSameFallbackAzForVirtualAndDeprecatedVmTypes()
            throws TransactionService.TransactionExecutionException {
        when(credentialClientService.getByName(anyString())).thenReturn(credential);
        when(credential.cloudPlatform()).thenReturn("AWS");
        when(credential.getAccount()).thenReturn("acc");
        when(entitlementService.getEntitlements("acc")).thenReturn(Collections.emptyList());
        Blueprint blueprint = createBlueprint();
        when(blueprintService.getByNameForWorkspaceId(any(), any())).thenReturn(blueprint);
        when(blueprintTextProcessorFactory.createBlueprintTextProcessor("{\"Blueprints\":{123:2}}")).thenReturn(blueprintTextProcessor);
        when(blueprintTextProcessor.getComponentsByHostGroup()).thenReturn(Map.of("master", Set.of("CM_SERVER")));
        when(blueprintTextProcessor.getCardinalityByHostGroup())
                .thenReturn(Map.of("master", com.sequenceiq.cloudbreak.cloud.model.InstanceCount.EXACTLY_ONE));
        when(blueprintTextProcessor.getVersion()).thenReturn(Optional.of(VERSION_7_2_0));
        when(blueprintTextProcessor.recommendResize(anyList(), any())).thenReturn(new ResizeRecommendation(Set.of(), Set.of()));
        when(cloudParameterService.getDiskTypes()).thenReturn(new PlatformDisks(new HashMap<>(), new HashMap<>(), new HashMap<>(), new HashMap<>()));
        when(transactionService.required(any(Supplier.class))).thenReturn(Map.of("gatewayGroup", "master", "architecture", "arm64"));

        Set<VmType> az2Available = Set.of(VmType.vmType("m5.2xlarge"));
        Set<VmType> az1Available = Set.of(VmType.vmType("m5.xlarge"));
        Map<String, Set<VmType>> cloudVmResponses = new LinkedHashMap<>();
        cloudVmResponses.put("az2", az2Available);
        cloudVmResponses.put("az1", az1Available);

        Set<VmType> az2Deprecated = Set.of(VmType.vmType("m4.2xlarge"));
        Set<VmType> az1Deprecated = Set.of(VmType.vmType("m4.xlarge"));
        Map<String, Set<VmType>> deprecatedCloudVmResponses = new LinkedHashMap<>();
        deprecatedCloudVmResponses.put("az1", az1Deprecated);
        deprecatedCloudVmResponses.put("az2", az2Deprecated);

        CloudVmTypes cloudVmTypes = new CloudVmTypes(cloudVmResponses, deprecatedCloudVmResponses, new HashMap<>());
        when(vmAdvisor.recommendVmTypes(any(), any(), any(), any(), any(), any())).thenReturn(cloudVmTypes);

        PlatformRecommendation recommendation = underTest.createForBlueprint(workspace.getId(), "definitionName", TEST_BLUEPRINT_NAME, "credName",
                "region", "platformVariant", null, CdpResourceType.DATAHUB);

        assertEquals(az2Available, recommendation.getVirtualMachines());
        assertEquals(az2Deprecated, recommendation.getDeprecatedVirtualMachines());
    }

    private Blueprint createBlueprint() {
        Blueprint blueprint = new Blueprint();
        Workspace workspace = new Workspace();
        Tenant tenant = new Tenant();
        tenant.setName("tenant");
        workspace.setTenant(tenant);
        blueprint.setWorkspace(workspace);
        blueprint.setBlueprintText("{\"Blueprints\":{123:2}}");
        return blueprint;
    }
}