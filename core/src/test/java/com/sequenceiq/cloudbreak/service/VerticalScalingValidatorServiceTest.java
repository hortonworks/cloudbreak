package com.sequenceiq.cloudbreak.service;

import static com.sequenceiq.cloudbreak.cloud.model.Platform.platform;
import static com.sequenceiq.cloudbreak.cloud.model.VmType.vmTypeWithMeta;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.STACK_INSTANCE_TYPE_VALIDATION_VERTICAL_SCALE_FALLBACK_INCOMPATIBLE;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.STACK_VERTICALSCALE_INSTANCE_TYPES_NOT_IN_TEMPLATE;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.DiskType;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.StackDeleteVolumesRequest;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.StackVerticalScaleV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.instancegroup.template.InstanceTemplateV4Request;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.cloud.CloudConnector;
import com.sequenceiq.cloudbreak.cloud.PlatformParameters;
import com.sequenceiq.cloudbreak.cloud.azure.AzureAvailabilityZoneConnector;
import com.sequenceiq.cloudbreak.cloud.gcp.GcpDiskType;
import com.sequenceiq.cloudbreak.cloud.init.CloudPlatformConnectors;
import com.sequenceiq.cloudbreak.cloud.model.CloudCredential;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmTypes;
import com.sequenceiq.cloudbreak.cloud.model.DiskTypes;
import com.sequenceiq.cloudbreak.cloud.model.ExtendedCloudCredential;
import com.sequenceiq.cloudbreak.cloud.model.Variant;
import com.sequenceiq.cloudbreak.cloud.model.VmType;
import com.sequenceiq.cloudbreak.cloud.model.VmTypeMeta;
import com.sequenceiq.cloudbreak.cloud.model.Volume;
import com.sequenceiq.cloudbreak.cloud.model.VolumeParameterConfig;
import com.sequenceiq.cloudbreak.cloud.model.VolumeParameterType;
import com.sequenceiq.cloudbreak.cloud.service.CloudParameterCache;
import com.sequenceiq.cloudbreak.cloud.service.CloudParameterService;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.common.mappable.CloudPlatform;
import com.sequenceiq.cloudbreak.controller.validation.template.TemplateValidatorAndUpdater;
import com.sequenceiq.cloudbreak.converter.spi.CredentialToExtendedCloudCredentialConverter;
import com.sequenceiq.cloudbreak.domain.Template;
import com.sequenceiq.cloudbreak.domain.VolumeTemplate;
import com.sequenceiq.cloudbreak.domain.VolumeUsageType;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.instance.AvailabilityZone;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceGroup;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceMetaData;
import com.sequenceiq.cloudbreak.dto.credential.Credential;
import com.sequenceiq.cloudbreak.service.environment.credential.CredentialClientService;
import com.sequenceiq.cloudbreak.service.multiaz.ProviderBasedMultiAzSetupValidator;
import com.sequenceiq.cloudbreak.service.stack.InstanceGroupService;
import com.sequenceiq.cloudbreak.service.verticalscale.VerticalScaleInstanceProvider;
import com.sequenceiq.cloudbreak.structuredevent.event.CloudbreakEventService;
import com.sequenceiq.cloudbreak.validation.ValidationResult;
import com.sequenceiq.common.api.type.CdpResourceType;
import com.sequenceiq.common.api.type.OrchestratorType;
import com.sequenceiq.common.model.Architecture;

@ExtendWith(MockitoExtension.class)
public class VerticalScalingValidatorServiceTest {

    private static final String RESOURCE_CRN = "crn:cdp:datahub:us-west-1:default:cluster:b30acd9c-ef27-4ef5-9adf-205e87bd61f6";

    @Mock
    private CloudParameterService cloudParameterService;

    @Mock
    private CredentialToExtendedCloudCredentialConverter credentialToExtendedCloudCredentialConverter;

    @Mock
    private CredentialClientService credentialClientService;

    @Mock
    private VerticalScaleInstanceProvider verticalScaleInstanceProvider;

    @Mock
    private CloudPlatformConnectors cloudPlatformConnectors;

    @Mock
    private CloudConnector cloudConnector;

    @Mock
    private PlatformParameters platformParameters;

    @Mock
    private ProviderBasedMultiAzSetupValidator providerBasedMultiAzSetupValidator;

    @Mock
    private EntitlementService entitlementService;

    @Mock
    private CloudParameterCache cloudParameterCache;

    @InjectMocks
    private VerticalScalingValidatorService underTest;

    @Mock
    private Stack stack;

    @Mock
    private InstanceGroupService instanceGroupService;

    @Mock
    private TemplateValidatorAndUpdater templateValidatorAndUpdater;

    @Mock
    private CloudbreakEventService cloudbreakEventService;

    @Test
    public void testCloudPlatformVariantAWSInValidateRequest() {

        String instanceGroupNameInRequest = "compute";
        String instanceTypeNameInRequest = "m3.xlarge";

        InstanceTemplateV4Request instanceTemplateV4Request = new InstanceTemplateV4Request();
        instanceTemplateV4Request.setInstanceType(instanceTypeNameInRequest);

        StackVerticalScaleV4Request stackVerticalScaleV4Request = new StackVerticalScaleV4Request();
        stackVerticalScaleV4Request.setStackId(1L);
        stackVerticalScaleV4Request.setGroup(instanceGroupNameInRequest);
        stackVerticalScaleV4Request.setTemplate(instanceTemplateV4Request);
        stackVerticalScaleV4Request.setOrchestratorType(OrchestratorType.ONE_BY_ONE);

        when(stack.getPlatformVariant()).thenReturn("AWS");
        when(stack.getResourceCrn()).thenReturn(RESOURCE_CRN);

        BadRequestException badRequestException = assertThrows(BadRequestException.class,
                () -> underTest.validateRequest(stack, stackVerticalScaleV4Request));
        assertEquals("Clusters on the legacy AWS platform variant only support ALL_AT_ONCE vertical scaling. To use ONE_BY_ONE vertical scaling, " +
                "please perform an OS upgrade on the cluster. Cluster CRN: crn:cdp:datahub:us-west-1:default:cluster:b30acd9c-ef27-4ef5-9adf-205e87bd61f6",
                badRequestException.getMessage());
    }

    @Test
    public void testCloudPlatformVariantAWSNATIVEInValidateRequest() {

        String instanceGroupNameInRequest = "compute";
        String instanceTypeNameInRequest = "m3.xlarge";

        InstanceTemplateV4Request instanceTemplateV4Request = new InstanceTemplateV4Request();
        instanceTemplateV4Request.setInstanceType(instanceTypeNameInRequest);

        StackVerticalScaleV4Request stackVerticalScaleV4Request = new StackVerticalScaleV4Request();
        stackVerticalScaleV4Request.setStackId(1L);
        stackVerticalScaleV4Request.setGroup(instanceGroupNameInRequest);
        stackVerticalScaleV4Request.setTemplate(instanceTemplateV4Request);
        stackVerticalScaleV4Request.setOrchestratorType(OrchestratorType.ONE_BY_ONE);

        when(stack.getPlatformVariant()).thenReturn("AWS_NATIVE");

        underTest.validateRequest(stack, stackVerticalScaleV4Request);
    }

    @Test
    public void testCloudPlatformVariantAWSNATIVEWithAllAtOnceInValidateRequest() {

        String instanceGroupNameInRequest = "compute";
        String instanceTypeNameInRequest = "m3.xlarge";

        InstanceTemplateV4Request instanceTemplateV4Request = new InstanceTemplateV4Request();
        instanceTemplateV4Request.setInstanceType(instanceTypeNameInRequest);

        StackVerticalScaleV4Request stackVerticalScaleV4Request = new StackVerticalScaleV4Request();
        stackVerticalScaleV4Request.setStackId(1L);
        stackVerticalScaleV4Request.setGroup(instanceGroupNameInRequest);
        stackVerticalScaleV4Request.setTemplate(instanceTemplateV4Request);
        stackVerticalScaleV4Request.setOrchestratorType(OrchestratorType.ALL_AT_ONCE);

        when(stack.getPlatformVariant()).thenReturn("AWS_NATIVE");

        underTest.validateRequest(stack, stackVerticalScaleV4Request);
    }

    @Test
    public void testCloudPlatformVariantAWSWithAllAtOnceInValidateRequest() {

        String instanceGroupNameInRequest = "compute";
        String instanceTypeNameInRequest = "m3.xlarge";

        InstanceTemplateV4Request instanceTemplateV4Request = new InstanceTemplateV4Request();
        instanceTemplateV4Request.setInstanceType(instanceTypeNameInRequest);

        StackVerticalScaleV4Request stackVerticalScaleV4Request = new StackVerticalScaleV4Request();
        stackVerticalScaleV4Request.setStackId(1L);
        stackVerticalScaleV4Request.setGroup(instanceGroupNameInRequest);
        stackVerticalScaleV4Request.setTemplate(instanceTemplateV4Request);
        stackVerticalScaleV4Request.setOrchestratorType(OrchestratorType.ALL_AT_ONCE);

        when(stack.getPlatformVariant()).thenReturn("AWS");

        underTest.validateRequest(stack, stackVerticalScaleV4Request);
    }

    @Test
    public void testRequestValidateInstanceTypeForDeleteVolumesSuccess() {
        String instanceGroupNameInStack = "master1";
        String instanceGroupNameInRequest = "master1";
        String instanceTypeNameInStack = "m3.xlarge";
        String instanceTypeNameInRequest = "m3.xlarge";

        Template template = new Template();
        template.setInstanceStorageCount(1);

        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup(instanceGroupNameInStack, instanceTypeNameInStack, template)));

        StackDeleteVolumesRequest stackDeleteVolumesRequest = new StackDeleteVolumesRequest();
        stackDeleteVolumesRequest.setStackId(1L);
        stackDeleteVolumesRequest.setGroup(instanceGroupNameInRequest);

        underTest.validateInstanceTypeForDeletingDisks(stack, stackDeleteVolumesRequest);
    }

    @Test
    public void testInstanceTypeForDeleteVolumesBadRequestNoEphemeralVolume() {
        String instanceGroupNameInStack = "master1";
        String instanceGroupNameInRequest = "master1";
        String instanceTypeNameInStack = "m3.xlarge";
        String instanceTypeNameInRequest = "m3.xlarge";

        Template template = new Template();
        template.setInstanceStorageCount(0);

        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup(instanceGroupNameInStack, instanceTypeNameInStack, template)));

        StackDeleteVolumesRequest stackDeleteVolumesRequest = new StackDeleteVolumesRequest();
        stackDeleteVolumesRequest.setStackId(1L);
        stackDeleteVolumesRequest.setGroup(instanceGroupNameInRequest);

        BadRequestException badRequestException = assertThrows(BadRequestException.class,
                () -> underTest.validateInstanceTypeForDeletingDisks(stack, stackDeleteVolumesRequest));
        assertEquals("Deleting disks is only supported on instances with instance storage", badRequestException.getMessage());
    }

    @Test
    public void testRequestValidateInstanceTypeForDeleteVolumesSuccessWithLocalSsd() {
        String instanceGroupNameInStack = "master1";
        String instanceGroupNameInRequest = "master1";
        String instanceTypeNameInStack = "e2-standard-4";
        String instanceTypeNameInRequest = "e2-standard-4";

        Template template = new Template();
        template.setInstanceStorageCount(0);
        VolumeTemplate localSsdVolumeTemplate = new VolumeTemplate();
        localSsdVolumeTemplate.setVolumeType(GcpDiskType.LOCAL_SSD.value());
        template.setVolumeTemplates(Set.of(localSsdVolumeTemplate));

        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup(instanceGroupNameInStack, instanceTypeNameInStack, template)));

        StackDeleteVolumesRequest stackDeleteVolumesRequest = new StackDeleteVolumesRequest();
        stackDeleteVolumesRequest.setStackId(1L);
        stackDeleteVolumesRequest.setGroup(instanceGroupNameInRequest);

        assertDoesNotThrow(() -> underTest.validateInstanceTypeForDeletingDisks(stack, stackDeleteVolumesRequest));
    }

    @Test
    public void testInstanceTypeForDeleteVolumesBadRequestInvalidInstanceGroup() {
        String instanceGroupNameInStack = "master1";
        String instanceGroupNameInRequest = "compute";
        String instanceTypeNameInStack = "m3.xlarge";
        String instanceTypeNameInRequest = "m3.xlarge";

        Template template = new Template();
        template.setInstanceStorageCount(0);

        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup(instanceGroupNameInStack, instanceTypeNameInStack, template)));

        StackDeleteVolumesRequest stackDeleteVolumesRequest = new StackDeleteVolumesRequest();
        stackDeleteVolumesRequest.setStackId(1L);
        stackDeleteVolumesRequest.setGroup(instanceGroupNameInRequest);

        BadRequestException badRequestException = assertThrows(BadRequestException.class,
                () -> underTest.validateInstanceTypeForDeletingDisks(stack, stackDeleteVolumesRequest));
        assertEquals("Define a group which exists in Cluster. It can be [master1].", badRequestException.getMessage());
    }

    private InstanceGroup instanceGroup(String name, String instanceType, Template template) {
        AvailabilityZone az1 = new AvailabilityZone();
        az1.setAvailabilityZone("1");
        AvailabilityZone az2 = new AvailabilityZone();
        az2.setAvailabilityZone("2");
        InstanceGroup instanceGroup = new InstanceGroup();
        instanceGroup.setGroupName(name);
        template.setInstanceType(instanceType);
        instanceGroup.setTemplate(template);
        instanceGroup.setAvailabilityZones(Set.of(az1, az2));
        return instanceGroup;
    }

    @Test
    public void testValidateIfInstanceAvailableForDhVerticalScaling() {
        String accountId = "accountId";
        String requestedInstanceType = "m7.4xlarge";
        String cloudPlatform = "AWS";
        String cloudPlatformVariant = "AWS";
        when(cloudPlatformConnectors.get(platform(cloudPlatform), Variant.variant(cloudPlatformVariant))).thenReturn(cloudConnector);
        lenient().when(cloudConnector.parameters()).thenReturn(platformParameters);
        when(platformParameters.getDistroxEnabledInstanceTypes(Architecture.ARM64)).thenReturn(Set.of("m7.xlarge"));
        BadRequestException badRequestException = assertThrows(BadRequestException.class, () -> {
            underTest.validateIfInstanceAvailable(accountId, requestedInstanceType, Architecture.ARM64, cloudPlatformVariant, cloudPlatform);
        });
        assertEquals("The requested instancetype: m7.4xlarge is not enabled for vertical scaling.", badRequestException.getMessage());
    }

    @Test
    public void testValidateInstanceTypeForMultiAzSuccess() {
        String instanceGroupNameInRequest = "compute";
        String instanceTypeNameInStack = "m3.xlarge";
        String instanceTypeNameInRequest = "m3.xlarge";

        Template template = new Template();
        template.setInstanceStorageCount(0);

        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup(instanceGroupNameInRequest, instanceTypeNameInStack, template)));
        when(stack.getEnvironmentCrn()).thenReturn("crn");
        Credential credential = credential();
        ExtendedCloudCredential cloudCredential = extendedCloudCredential();
        when(credentialClientService.getByEnvironmentCrn(eq("crn"))).thenReturn(credential);
        when(credentialToExtendedCloudCredentialConverter.convert(eq(credential))).thenReturn(cloudCredential);
        CloudVmTypes cloudVmTypes = cloudVmTypes(
                "eu1",
                vmType(
                        instanceTypeNameInStack,
                        1,
                        1,
                        new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                        new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                        List.of("1", "2", "3")
                )
        );
        when(stack.isMultiAz()).thenReturn(true);
        when(stack.getEnvironmentCrn()).thenReturn("crn");
        when(stack.getRegion()).thenReturn("eu");
        when(stack.getAvailabilityZone()).thenReturn("eu1");
        when(stack.getPlatformVariant()).thenReturn("AWS");
        when(cloudParameterService.getVmTypesV2(any(), anyString(), anyString(), any(), any())).thenReturn(cloudVmTypes);
        when(instanceGroupService.findAvailabilityZonesByStackIdAndGroupId(any())).thenReturn(Set.of("1", "2"));
        when(providerBasedMultiAzSetupValidator.getAvailabilityZoneConnector(any())).thenReturn(new AzureAvailabilityZoneConnector());

        InstanceTemplateV4Request instanceTemplateV4Request = new InstanceTemplateV4Request();
        instanceTemplateV4Request.setInstanceType(instanceTypeNameInRequest);

        StackVerticalScaleV4Request stackVerticalScaleV4Request = new StackVerticalScaleV4Request();
        stackVerticalScaleV4Request.setStackId(1L);
        stackVerticalScaleV4Request.setGroup(instanceGroupNameInRequest);
        stackVerticalScaleV4Request.setTemplate(instanceTemplateV4Request);

        underTest.validateInstanceType(stack, stackVerticalScaleV4Request, true);

        verify(instanceGroupService, times(1)).findAvailabilityZonesByStackIdAndGroupId(any());
        verify(credentialClientService, times(1)).getByEnvironmentCrn(anyString());
        verify(credentialToExtendedCloudCredentialConverter, times(1)).convert(any());
        verify(cloudParameterService, times(1)).getVmTypesV2(any(), anyString(), anyString(), any(), eq(Map.of("architecture", "ALL")));
        verify(verticalScaleInstanceProvider, times(1)).validateInstanceTypeForVerticalScaling(any(), any(), any(), eq(Set.of("1", "2")), any());
    }

    @Test
    public void testValidateInstanceTypeForMultiAzWithNullAvailabilityZoneResolvesFromInstanceGroupAz() {
        String instanceGroupNameInRequest = "compute";
        String instanceTypeNameInStack = "e2-standard-2";
        String instanceTypeNameInRequest = "e2-standard-4";

        Template template = new Template();
        template.setInstanceStorageCount(0);

        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup(instanceGroupNameInRequest, instanceTypeNameInStack, template)));
        when(stack.getEnvironmentCrn()).thenReturn("crn");
        Credential credential = credential();
        ExtendedCloudCredential cloudCredential = extendedCloudCredential();
        when(credentialClientService.getByEnvironmentCrn(eq("crn"))).thenReturn(credential);
        when(credentialToExtendedCloudCredentialConverter.convert(eq(credential))).thenReturn(cloudCredential);
        CloudVmTypes cloudVmTypes = cloudVmTypes(
                "us-west2-a",
                vmType(
                        instanceTypeNameInStack,
                        1,
                        1,
                        new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                        new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                        List.of("us-west2-a", "us-west2-b")
                ),
                vmType(
                        instanceTypeNameInRequest,
                        2,
                        2,
                        new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                        new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                        List.of("us-west2-a", "us-west2-b")
                )
        );
        when(stack.isMultiAz()).thenReturn(true);
        when(stack.getRegion()).thenReturn("us-west2");
        when(stack.getAvailabilityZone()).thenReturn(null);
        when(stack.getPlatformVariant()).thenReturn("GCP");
        when(cloudParameterService.getVmTypesV2(any(), anyString(), anyString(), any(), any())).thenReturn(cloudVmTypes);
        when(providerBasedMultiAzSetupValidator.getAvailabilityZoneConnector(any())).thenReturn(new AzureAvailabilityZoneConnector());
        when(instanceGroupService.findAvailabilityZonesByStackIdAndGroupId(any())).thenReturn(Set.of("us-west2-a", "us-west2-b"));

        InstanceTemplateV4Request instanceTemplateV4Request = new InstanceTemplateV4Request();
        instanceTemplateV4Request.setInstanceType(instanceTypeNameInRequest);

        StackVerticalScaleV4Request stackVerticalScaleV4Request = new StackVerticalScaleV4Request();
        stackVerticalScaleV4Request.setStackId(1L);
        stackVerticalScaleV4Request.setGroup(instanceGroupNameInRequest);
        stackVerticalScaleV4Request.setTemplate(instanceTemplateV4Request);

        underTest.validateInstanceType(stack, stackVerticalScaleV4Request, true);

        verify(verticalScaleInstanceProvider, times(1))
                .validateInstanceTypeForVerticalScaling(any(), any(), any(), eq(Set.of("us-west2-a", "us-west2-b")), any());
    }

    @Test
    public void testValidateInstanceTypeForMultiAzAzureWithNullAvailabilityZoneFallsBackToRegion() {
        String instanceGroupNameInRequest = "compute";
        String instanceTypeNameInStack = "Standard_D8_v3";
        String instanceTypeNameInRequest = "Standard_D16_v3";

        Template template = new Template();
        template.setInstanceStorageCount(0);

        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup(instanceGroupNameInRequest, instanceTypeNameInStack, template)));
        when(stack.getEnvironmentCrn()).thenReturn("crn");
        Credential credential = credential();
        ExtendedCloudCredential cloudCredential = extendedCloudCredential();
        when(credentialClientService.getByEnvironmentCrn(eq("crn"))).thenReturn(credential);
        when(credentialToExtendedCloudCredentialConverter.convert(eq(credential))).thenReturn(cloudCredential);
        CloudVmTypes cloudVmTypes = cloudVmTypes(
                "westeurope",
                vmType(
                        instanceTypeNameInStack,
                        1,
                        1,
                        new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                        new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                        List.of("1", "2", "3")
                ),
                vmType(
                        instanceTypeNameInRequest,
                        2,
                        2,
                        new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                        new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                        List.of("1", "2", "3")
                )
        );
        when(stack.isMultiAz()).thenReturn(true);
        when(stack.getRegion()).thenReturn("westeurope");
        when(stack.getAvailabilityZone()).thenReturn(null);
        when(stack.getPlatformVariant()).thenReturn("AZURE");
        when(cloudParameterService.getVmTypesV2(any(), anyString(), anyString(), any(), any())).thenReturn(cloudVmTypes);
        when(providerBasedMultiAzSetupValidator.getAvailabilityZoneConnector(any())).thenReturn(new AzureAvailabilityZoneConnector());
        when(instanceGroupService.findAvailabilityZonesByStackIdAndGroupId(any())).thenReturn(Set.of("1", "2", "3"));

        InstanceTemplateV4Request instanceTemplateV4Request = new InstanceTemplateV4Request();
        instanceTemplateV4Request.setInstanceType(instanceTypeNameInRequest);

        StackVerticalScaleV4Request stackVerticalScaleV4Request = new StackVerticalScaleV4Request();
        stackVerticalScaleV4Request.setStackId(1L);
        stackVerticalScaleV4Request.setGroup(instanceGroupNameInRequest);
        stackVerticalScaleV4Request.setTemplate(instanceTemplateV4Request);

        underTest.validateInstanceType(stack, stackVerticalScaleV4Request, true);

        verify(verticalScaleInstanceProvider, times(1))
                .validateInstanceTypeForVerticalScaling(any(), any(), any(), eq(Set.of("1", "2", "3")), any());
    }

    @Test
    public void testValidateInstanceTypeForMultiAzStackNotMultiAz() {
        String instanceGroupNameInRequest = "compute";
        String instanceTypeNameInStack = "m3.xlarge";
        String instanceTypeNameInRequest = "m3.xlarge";

        Template template = new Template();
        template.setInstanceStorageCount(0);

        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup(instanceGroupNameInRequest, instanceTypeNameInStack, template)));
        when(stack.getEnvironmentCrn()).thenReturn("crn");
        Credential credential = credential();
        ExtendedCloudCredential cloudCredential = extendedCloudCredential();
        when(credentialClientService.getByEnvironmentCrn(eq("crn"))).thenReturn(credential);
        when(credentialToExtendedCloudCredentialConverter.convert(eq(credential))).thenReturn(cloudCredential);
        CloudVmTypes cloudVmTypes = cloudVmTypes(
                "eu1",
                vmType(
                        instanceTypeNameInStack,
                        1,
                        1,
                        new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                        new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                        List.of("1", "2", "3")
                )
        );
        when(stack.isMultiAz()).thenReturn(false);
        when(stack.getEnvironmentCrn()).thenReturn("crn");
        when(stack.getRegion()).thenReturn("eu");
        when(stack.getAvailabilityZone()).thenReturn("eu1");
        when(stack.getPlatformVariant()).thenReturn("AWS");
        when(cloudParameterService.getVmTypesV2(any(), anyString(), anyString(), any(), any())).thenReturn(cloudVmTypes);

        InstanceTemplateV4Request instanceTemplateV4Request = new InstanceTemplateV4Request();
        instanceTemplateV4Request.setInstanceType(instanceTypeNameInRequest);

        StackVerticalScaleV4Request stackVerticalScaleV4Request = new StackVerticalScaleV4Request();
        stackVerticalScaleV4Request.setStackId(1L);
        stackVerticalScaleV4Request.setGroup(instanceGroupNameInRequest);
        stackVerticalScaleV4Request.setTemplate(instanceTemplateV4Request);

        underTest.validateInstanceType(stack, stackVerticalScaleV4Request, true);

        verify(credentialClientService, times(1)).getByEnvironmentCrn(anyString());
        verify(credentialToExtendedCloudCredentialConverter, times(1)).convert(any());
        verify(cloudParameterService, times(1)).getVmTypesV2(any(), anyString(), anyString(), any(), any());
        verify(verticalScaleInstanceProvider, times(1)).validateInstanceTypeForVerticalScaling(any(), any(), any(), isNull(), any());
    }

    @Test
    public void testValidateInstanceTypeForMultiAzConnectorNotImplemented() {
        String instanceGroupNameInRequest = "compute";
        String instanceTypeNameInStack = "m3.xlarge";
        String instanceTypeNameInRequest = "m3.xlarge";

        Template template = new Template();
        template.setInstanceStorageCount(0);

        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup(instanceGroupNameInRequest, instanceTypeNameInStack, template)));
        when(stack.getEnvironmentCrn()).thenReturn("crn");
        Credential credential = credential();
        ExtendedCloudCredential cloudCredential = extendedCloudCredential();
        when(credentialClientService.getByEnvironmentCrn(eq("crn"))).thenReturn(credential);
        when(credentialToExtendedCloudCredentialConverter.convert(eq(credential))).thenReturn(cloudCredential);
        CloudVmTypes cloudVmTypes = cloudVmTypes(
                "eu1",
                vmType(
                        instanceTypeNameInStack,
                        1,
                        1,
                        new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                        new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                        List.of("1", "2", "3")
                )
        );
        when(stack.isMultiAz()).thenReturn(true);
        when(stack.getEnvironmentCrn()).thenReturn("crn");
        when(stack.getRegion()).thenReturn("eu");
        when(stack.getAvailabilityZone()).thenReturn("eu1");
        when(stack.getPlatformVariant()).thenReturn("AWS");
        when(cloudParameterService.getVmTypesV2(any(), anyString(), anyString(), any(), any())).thenReturn(cloudVmTypes);
        when(providerBasedMultiAzSetupValidator.getAvailabilityZoneConnector(any())).thenReturn(null);

        InstanceTemplateV4Request instanceTemplateV4Request = new InstanceTemplateV4Request();
        instanceTemplateV4Request.setInstanceType(instanceTypeNameInRequest);

        StackVerticalScaleV4Request stackVerticalScaleV4Request = new StackVerticalScaleV4Request();
        stackVerticalScaleV4Request.setStackId(1L);
        stackVerticalScaleV4Request.setGroup(instanceGroupNameInRequest);
        stackVerticalScaleV4Request.setTemplate(instanceTemplateV4Request);

        underTest.validateInstanceType(stack, stackVerticalScaleV4Request, true);

        verify(credentialClientService, times(1)).getByEnvironmentCrn(anyString());
        verify(credentialToExtendedCloudCredentialConverter, times(1)).convert(any());
        verify(cloudParameterService, times(1)).getVmTypesV2(any(), anyString(), anyString(), any(), any());
        verify(verticalScaleInstanceProvider, times(1)).validateInstanceTypeForVerticalScaling(any(), any(), any(), isNull(), any());
    }

    @Test
    public void testValidateInstanceTypeForMultiAzInstanceGroupNotPresent() {
        String instanceGroupNameInRequest = "compute";
        String instanceTypeNameInRequest = "m3.xlarge";

        InstanceTemplateV4Request instanceTemplateV4Request = new InstanceTemplateV4Request();
        instanceTemplateV4Request.setInstanceType(instanceTypeNameInRequest);

        StackVerticalScaleV4Request stackVerticalScaleV4Request = new StackVerticalScaleV4Request();
        stackVerticalScaleV4Request.setStackId(1L);
        stackVerticalScaleV4Request.setGroup(instanceGroupNameInRequest);
        stackVerticalScaleV4Request.setTemplate(instanceTemplateV4Request);

        BadRequestException badRequestException = assertThrows(BadRequestException.class, () -> {
            underTest.validateInstanceType(stack, stackVerticalScaleV4Request, true);
        });

        assertEquals("Define a group which exists in Cluster. It can be [].", badRequestException.getMessage());

        verify(credentialClientService, times(0)).getByEnvironmentCrn(anyString());
        verify(credentialToExtendedCloudCredentialConverter, times(0)).convert(any());
        verify(cloudParameterService, times(0)).getVmTypesV2(any(), anyString(), anyString(), any(), any());
        verify(verticalScaleInstanceProvider, never()).validateInstanceTypeForVerticalScaling(anyString(), any(), any(), isNull(), any());
    }

    @ParameterizedTest()
    @EnumSource(CloudPlatform.class)
    public void testValidateEntitlementForDelete(CloudPlatform cloudPlatform) {
        when(stack.getCloudPlatform()).thenReturn(cloudPlatform.name());
        if (cloudPlatform == CloudPlatform.AZURE) {
            when(stack.getResourceCrn()).thenReturn(RESOURCE_CRN);
            when(entitlementService.azureDeleteDiskEnabled("default")).thenReturn(true);
        }
        underTest.validateEntitlementForDelete(stack);
    }

    @Test
    public void testValidateEntitlementForDeleteThrowsException() {
        when(stack.getCloudPlatform()).thenReturn(CloudPlatform.AZURE.name());
        when(stack.getResourceCrn()).thenReturn(RESOURCE_CRN);
        when(entitlementService.azureDeleteDiskEnabled("default")).thenReturn(false);
        BadRequestException badRequestException = assertThrows(BadRequestException.class, () -> {
            underTest.validateEntitlementForDelete(stack);
        });
        assertEquals("Deleting Disk for Azure is not enabled for this account", badRequestException.getMessage());
    }

    @ParameterizedTest()
    @EnumSource(CloudPlatform.class)
    public void testValidateEntitlementForAddDisk(CloudPlatform cloudPlatform) {
        when(stack.getCloudPlatform()).thenReturn(cloudPlatform.name());
        if (cloudPlatform == CloudPlatform.AZURE) {
            when(stack.getResourceCrn()).thenReturn(RESOURCE_CRN);
            when(entitlementService.azureAddDiskEnabled("default")).thenReturn(true);
        }
        underTest.validateEntitlementForAddVolumes(stack);
    }

    @Test
    public void testValidateEntitlementForAddDiskThrowsException() {
        when(stack.getCloudPlatform()).thenReturn(CloudPlatform.AZURE.name());
        when(stack.getResourceCrn()).thenReturn(RESOURCE_CRN);
        when(entitlementService.azureAddDiskEnabled("default")).thenReturn(false);
        BadRequestException badRequestException = assertThrows(BadRequestException.class, () -> {
            underTest.validateEntitlementForAddVolumes(stack);
        });
        assertEquals("Adding Disk for Azure is not enabled for this account", badRequestException.getMessage());
    }

    @Test
    public void testValidateAddVolumesRequestForDiskUpdate() {
        String instanceGroupName = "compute";
        String volumeType = "gp3";
        int newSize = 200;

        // Setup instance group with volume templates
        Template template = new Template();
        VolumeTemplate volumeTemplate = new VolumeTemplate();
        volumeTemplate.setVolumeType("gp2");
        volumeTemplate.setVolumeSize(100);
        volumeTemplate.setVolumeCount(2);
        volumeTemplate.setUsageType(VolumeUsageType.GENERAL);
        template.setVolumeTemplates(Set.of(volumeTemplate));

        InstanceGroup instanceGroup = instanceGroup(instanceGroupName, "m5.xlarge", template);

        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup));
        when(stack.getCloudPlatform()).thenReturn("AWS");
        when(stack.getPlatformVariant()).thenReturn("AWS");
        when(stack.getEnvironmentCrn()).thenReturn("crn");

        Credential credential = credential();
        when(credentialClientService.getByEnvironmentCrn(eq("crn"))).thenReturn(credential);

        // Setup cloud connector and disk types
        when(cloudPlatformConnectors.get(platform("AWS"), Variant.variant("AWS"))).thenReturn(cloudConnector);
        when(cloudConnector.parameters()).thenReturn(platformParameters);

        DiskTypes diskTypes = new DiskTypes(
                List.of(com.sequenceiq.cloudbreak.cloud.model.DiskType.diskType("gp2"), com.sequenceiq.cloudbreak.cloud.model.DiskType.diskType("gp3")),
                com.sequenceiq.cloudbreak.cloud.model.DiskType.diskType("gp2"),
                Map.of("gp2", VolumeParameterType.AUTO_ATTACHED, "gp3", VolumeParameterType.AUTO_ATTACHED),
                Map.of()
        );
        when(platformParameters.diskTypes()).thenReturn(diskTypes);

        List<Volume> volumesToBeUpdated = List.of(
                new Volume("/dev/xvdb", "gp2", 100, null)
        );

        ValidationResult result = underTest.validateAddVolumesRequest(stack, volumesToBeUpdated, instanceGroupName,
                DiskType.ADDITIONAL_DISK.name(), volumeType, newSize);

        assertFalse(result.hasError());

        verify(credentialClientService, times(1)).getByEnvironmentCrn(anyString());
        verify(templateValidatorAndUpdater, times(1)).validateGroupForVerticalScale(
                any(Credential.class),
                eq(instanceGroup),
                eq(stack),
                eq(CdpResourceType.DATAHUB),
                any()
        );
    }

    @Test
    public void testValidateAddVolumesRequestForDiskUpdateWithRawFields() {
        String instanceGroupName = "compute";
        String volumeType = "gp3";
        int newSize = 200;

        Template template = new Template();
        VolumeTemplate volumeTemplate = new VolumeTemplate();
        volumeTemplate.setVolumeType("gp2");
        volumeTemplate.setVolumeSize(100);
        volumeTemplate.setVolumeCount(2);
        volumeTemplate.setUsageType(VolumeUsageType.GENERAL);
        template.setVolumeTemplates(Set.of(volumeTemplate));

        InstanceGroup instanceGroup = instanceGroup(instanceGroupName, "m5.xlarge", template);

        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup));
        when(stack.getCloudPlatform()).thenReturn("AWS");
        when(stack.getPlatformVariant()).thenReturn("AWS");
        when(stack.getEnvironmentCrn()).thenReturn("crn");

        Credential credential = credential();
        when(credentialClientService.getByEnvironmentCrn(eq("crn"))).thenReturn(credential);

        when(cloudPlatformConnectors.get(platform("AWS"), Variant.variant("AWS"))).thenReturn(cloudConnector);
        when(cloudConnector.parameters()).thenReturn(platformParameters);

        DiskTypes diskTypes = new DiskTypes(
                List.of(com.sequenceiq.cloudbreak.cloud.model.DiskType.diskType("gp2"), com.sequenceiq.cloudbreak.cloud.model.DiskType.diskType("gp3")),
                com.sequenceiq.cloudbreak.cloud.model.DiskType.diskType("gp2"),
                Map.of("gp2", VolumeParameterType.AUTO_ATTACHED, "gp3", VolumeParameterType.AUTO_ATTACHED),
                Map.of()
        );
        when(platformParameters.diskTypes()).thenReturn(diskTypes);

        List<Volume> volumesToBeUpdated = List.of(
                new Volume("/dev/xvdb", "gp2", 100, null)
        );

        ValidationResult result = underTest.validateAddVolumesRequest(stack, volumesToBeUpdated, instanceGroupName,
                DiskType.ADDITIONAL_DISK.name(), volumeType, newSize);

        assertFalse(result.hasError());
        verify(templateValidatorAndUpdater, times(1)).validateGroupForVerticalScale(
                any(Credential.class),
                eq(instanceGroup),
                eq(stack),
                eq(CdpResourceType.DATAHUB),
                any()
        );
    }

    @Test
    public void testValidateAddVolumesRequestForDatabaseDiskUpdate() {
        String instanceGroupName = "master";
        String volumeType = "Premium_LRS";
        int newSize = 1000;

        // Setup instance group with database volume template
        Template template = new Template();
        VolumeTemplate databaseVolumeTemplate = new VolumeTemplate();
        databaseVolumeTemplate.setVolumeType("Standard_LRS");
        databaseVolumeTemplate.setVolumeSize(500);
        databaseVolumeTemplate.setVolumeCount(1);
        databaseVolumeTemplate.setUsageType(VolumeUsageType.DATABASE);
        template.setVolumeTemplates(Set.of(databaseVolumeTemplate));

        InstanceGroup instanceGroup = instanceGroup(instanceGroupName, "Standard_D4s_v3", template);

        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup));
        when(stack.getCloudPlatform()).thenReturn("AZURE");
        when(stack.getPlatformVariant()).thenReturn("AZURE");
        when(stack.getEnvironmentCrn()).thenReturn("crn");

        Credential credential = credential();
        when(credentialClientService.getByEnvironmentCrn(eq("crn"))).thenReturn(credential);

        // Setup cloud connector and disk types
        when(cloudPlatformConnectors.get(platform("AZURE"), Variant.variant("AZURE"))).thenReturn(cloudConnector);
        when(cloudConnector.parameters()).thenReturn(platformParameters);

        DiskTypes diskTypes = new DiskTypes(
                List.of(com.sequenceiq.cloudbreak.cloud.model.DiskType.diskType("Standard_LRS"),
                        com.sequenceiq.cloudbreak.cloud.model.DiskType.diskType("Premium_LRS")),
                com.sequenceiq.cloudbreak.cloud.model.DiskType.diskType("Standard_LRS"),
                Map.of("Standard_LRS", VolumeParameterType.AUTO_ATTACHED, "Premium_LRS", VolumeParameterType.AUTO_ATTACHED),
                Map.of()
        );
        when(platformParameters.diskTypes()).thenReturn(diskTypes);

        List<Volume> volumesToBeUpdated = List.of(
                new Volume("/dev/sdc", "Standard_LRS", 500, null)
        );

        ValidationResult result = underTest.validateAddVolumesRequest(stack, volumesToBeUpdated, instanceGroupName,
                DiskType.DATABASE_DISK.name(), volumeType, newSize);

        assertFalse(result.hasError());

        verify(credentialClientService, times(1)).getByEnvironmentCrn(anyString());
        verify(templateValidatorAndUpdater, times(1)).validateGroupForVerticalScale(
                any(Credential.class),
                eq(instanceGroup),
                eq(stack),
                eq(CdpResourceType.DATAHUB),
                any()
        );
    }

    @Test
    public void testValidateProviderWhenEntitlementEnabledAndStackAvailable() {
        String message = "Vertical scaling";
        String cloudPlatform = "AWS";
        StackVerticalScaleV4Request request = new StackVerticalScaleV4Request();

        when(cloudParameterCache.isVerticalScalingSupported(cloudPlatform)).thenReturn(true);
        when(stack.getCloudPlatform()).thenReturn(cloudPlatform);
        when(stack.getResourceCrn()).thenReturn(RESOURCE_CRN);
        when(entitlementService.isVerticalScaleHaEnabled("default")).thenReturn(true);

        underTest.validateProvider(stack, message, request);

        verify(cloudParameterCache).isVerticalScalingSupported(cloudPlatform);
        verify(entitlementService).isVerticalScaleHaEnabled("default");
        verify(stack, never()).isStopped();
        verify(stack, never()).isAvailable();
    }

    @Test
    public void testValidateProviderWhenEntitlementEnabledAndStackStopped() {
        String message = "Vertical scaling";
        String cloudPlatform = "AWS";
        StackVerticalScaleV4Request request = new StackVerticalScaleV4Request();

        when(cloudParameterCache.isVerticalScalingSupported(cloudPlatform)).thenReturn(true);
        when(stack.getCloudPlatform()).thenReturn(cloudPlatform);
        when(stack.getResourceCrn()).thenReturn(RESOURCE_CRN);
        when(entitlementService.isVerticalScaleHaEnabled("default")).thenReturn(true);

        underTest.validateProvider(stack, message, request);

        verify(cloudParameterCache).isVerticalScalingSupported(cloudPlatform);
        verify(entitlementService).isVerticalScaleHaEnabled("default");
        verify(stack, never()).isStopped();
        verify(stack, never()).isAvailable();
    }

    @Test
    public void testValidateProviderWhenEntitlementDisabledAndStackStopped() {
        String message = "Vertical scaling";
        String cloudPlatform = "AWS";
        StackVerticalScaleV4Request request = new StackVerticalScaleV4Request();

        when(cloudParameterCache.isVerticalScalingSupported(cloudPlatform)).thenReturn(true);
        when(stack.getCloudPlatform()).thenReturn(cloudPlatform);
        when(stack.getResourceCrn()).thenReturn(RESOURCE_CRN);
        when(entitlementService.isVerticalScaleHaEnabled("default")).thenReturn(false);
        when(stack.isStopped()).thenReturn(true);

        underTest.validateProvider(stack, message, request);

        verify(cloudParameterCache).isVerticalScalingSupported(cloudPlatform);
        verify(entitlementService).isVerticalScaleHaEnabled("default");
        verify(stack).isStopped();
        verify(stack, never()).isAvailable();
    }

    @Test
    public void testValidateProviderWhenEntitlementDisabledAndStackNotStopped() {
        String message = "Vertical scaling";
        String cloudPlatform = "AWS";
        String stackName = "test-stack";
        StackVerticalScaleV4Request request = new StackVerticalScaleV4Request();

        when(cloudParameterCache.isVerticalScalingSupported(cloudPlatform)).thenReturn(true);
        when(stack.getCloudPlatform()).thenReturn(cloudPlatform);
        when(stack.getResourceCrn()).thenReturn(RESOURCE_CRN);
        when(entitlementService.isVerticalScaleHaEnabled("default")).thenReturn(false);
        when(stack.isStopped()).thenReturn(false);
        when(stack.getName()).thenReturn(stackName);

        BadRequestException badRequestException = assertThrows(BadRequestException.class, () -> {
            underTest.validateProvider(stack, message, request);
        });

        assertEquals("You must stop test-stack for Vertical scaling.", badRequestException.getMessage());
        verify(cloudParameterCache).isVerticalScalingSupported(cloudPlatform);
        verify(entitlementService).isVerticalScaleHaEnabled("default");
        verify(stack).isStopped();
        verify(stack, never()).isAvailable();
    }

    @Test
    public void testValidateInstanceTypeWithMultipleCurrentInstanceTypesSuccess() {
        String instanceGroupNameInRequest = "compute";
        String templateInstanceType = "m3.xlarge";
        String fallbackInstanceType = "m3.2xlarge";
        String actualProviderInstanceType1 = "m3.xlarge";
        String actualProviderInstanceType2 = "m3.2xlarge";

        Template template = new Template();
        template.setInstanceStorageCount(0);
        template.setFallbackInstanceTypes(new Json(List.of(fallbackInstanceType)));

        InstanceGroup instanceGroup = instanceGroup(instanceGroupNameInRequest, templateInstanceType, template);
        InstanceMetaData imd1 = new InstanceMetaData();
        imd1.setProviderInstanceType(actualProviderInstanceType1);
        InstanceMetaData imd2 = new InstanceMetaData();
        imd2.setProviderInstanceType(actualProviderInstanceType2);
        instanceGroup.setInstanceMetaData(Set.of(imd1, imd2));

        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup));
        when(stack.getEnvironmentCrn()).thenReturn("crn");
        Credential credential = credential();
        ExtendedCloudCredential cloudCredential = extendedCloudCredential();
        when(credentialClientService.getByEnvironmentCrn(eq("crn"))).thenReturn(credential);
        when(credentialToExtendedCloudCredentialConverter.convert(eq(credential))).thenReturn(cloudCredential);

        VmType vt1 = vmType(actualProviderInstanceType1, 1, 1, null, null, List.of("1"));
        VmType vt2 = vmType(actualProviderInstanceType2, 2, 2, null, null, List.of("1"));
        CloudVmTypes cloudVmTypes = cloudVmTypes("eu1", vt1, vt2);

        when(stack.isMultiAz()).thenReturn(false);
        when(stack.getRegion()).thenReturn("eu");
        when(stack.getAvailabilityZone()).thenReturn("eu1");
        when(stack.getPlatformVariant()).thenReturn("AWS");
        when(cloudParameterService.getVmTypesV2(any(), anyString(), anyString(), any(), any())).thenReturn(cloudVmTypes);

        InstanceTemplateV4Request instanceTemplateV4Request = new InstanceTemplateV4Request();
        instanceTemplateV4Request.setInstanceType(templateInstanceType);
        instanceTemplateV4Request.setFallbackInstanceTypes(List.of(fallbackInstanceType));

        StackVerticalScaleV4Request stackVerticalScaleV4Request = new StackVerticalScaleV4Request();
        stackVerticalScaleV4Request.setStackId(1L);
        stackVerticalScaleV4Request.setGroup(instanceGroupNameInRequest);
        stackVerticalScaleV4Request.setTemplate(instanceTemplateV4Request);

        underTest.validateInstanceType(stack, stackVerticalScaleV4Request, true);

        verify(verticalScaleInstanceProvider, times(1)).validateInstanceTypeForVerticalScaling(any(), any(), any(), isNull(), any());
    }

    @Test
    public void testValidateInstanceTypeWithProviderTypeNotInTemplateValidatesAllCurrentTypesAndNotifies() {
        VmType templateVmType = vmType("m3.xlarge", 1, 1, null, null, List.of("1"));
        VmType unexpectedVmType = vmType("m3.4xlarge", 4, 4, null, null, List.of("1"));
        VmType requestedVmType = vmType("m3.8xlarge", 8, 8, null, null, List.of("1"));
        Template template = new Template();
        template.setInstanceStorageCount(0);
        template.setFallbackInstanceTypes(new Json(List.of("m3.2xlarge")));
        InstanceGroup instanceGroup = instanceGroup("compute", "m3.xlarge", template);
        instanceGroup.setInstanceMetaData(Set.of(instanceMetaData("i-1", "m3.xlarge", InstanceStatus.SERVICES_HEALTHY),
                instanceMetaData("i-2", "m3.4xlarge", InstanceStatus.SERVICES_HEALTHY)));
        setupInstanceTypeValidation(instanceGroup, templateVmType, unexpectedVmType, requestedVmType);

        underTest.validateInstanceType(stack, verticalScaleRequest("compute", "m3.8xlarge"), true);

        verify(verticalScaleInstanceProvider).validateInstanceTypeForVerticalScaling(any(),
                eq(List.of(Optional.of(unexpectedVmType), Optional.of(templateVmType))), eq(List.of(Optional.of(requestedVmType))), isNull(), any());
        verify(cloudbreakEventService).fireCloudbreakInstanceGroupEvent(1L, "AVAILABLE", "compute", STACK_VERTICALSCALE_INSTANCE_TYPES_NOT_IN_TEMPLATE,
                List.of("compute", "m3.4xlarge", "m3.xlarge, m3.2xlarge"));
    }

    @Test
    public void testValidateInstanceTypeWithUniformProviderTypeNotInTemplateValidatesItAndNotifies() {
        VmType templateVmType = vmType("m3.xlarge", 1, 1, null, null, List.of("1"));
        VmType unexpectedVmType = vmType("m3.4xlarge", 4, 4, null, null, List.of("1"));
        VmType requestedVmType = vmType("m3.8xlarge", 8, 8, null, null, List.of("1"));
        Template template = new Template();
        template.setInstanceStorageCount(0);
        InstanceGroup instanceGroup = instanceGroup("compute", "m3.xlarge", template);
        instanceGroup.setInstanceMetaData(Set.of(instanceMetaData("i-1", "m3.4xlarge", InstanceStatus.SERVICES_HEALTHY),
                instanceMetaData("i-2", "m3.4xlarge", InstanceStatus.SERVICES_HEALTHY)));
        setupInstanceTypeValidation(instanceGroup, templateVmType, unexpectedVmType, requestedVmType);

        underTest.validateInstanceType(stack, verticalScaleRequest("compute", "m3.8xlarge"), true);

        verify(verticalScaleInstanceProvider).validateInstanceTypeForVerticalScaling(any(), eq(List.of(Optional.of(unexpectedVmType))),
                eq(List.of(Optional.of(requestedVmType))), isNull(), any());
        verify(cloudbreakEventService).fireCloudbreakInstanceGroupEvent(1L, "AVAILABLE", "compute", STACK_VERTICALSCALE_INSTANCE_TYPES_NOT_IN_TEMPLATE,
                List.of("compute", "m3.4xlarge", "m3.xlarge"));
    }

    @Test
    public void testValidateInstanceTypeWithProviderTypeNotInTemplateNotifiesAndExplainsDriftWhenCompatibilityCheckFails() {
        VmType templateVmType = vmType("m3.xlarge", 1, 1, null, null, List.of("1"));
        VmType unexpectedVmType = vmType("m3.4xlarge", 4, 4, null, null, List.of("1"));
        VmType requestedVmType = vmType("m3.8xlarge", 8, 8, null, null, List.of("1"));
        Template template = new Template();
        template.setInstanceStorageCount(0);
        template.setFallbackInstanceTypes(new Json(List.of("m3.2xlarge")));
        InstanceGroup instanceGroup = instanceGroup("compute", "m3.xlarge", template);
        instanceGroup.setInstanceMetaData(Set.of(instanceMetaData("i-1", "m3.xlarge", InstanceStatus.SERVICES_HEALTHY),
                instanceMetaData("i-2", "m3.4xlarge", InstanceStatus.SERVICES_HEALTHY)));
        setupInstanceTypeValidation(instanceGroup, templateVmType, unexpectedVmType, requestedVmType);
        BadRequestException compatibilityException = new BadRequestException("The current instancetype m3.4xlarge has more Ephemeral Disk " +
                "than the requested m3.8xlarge.");
        doThrow(compatibilityException).when(verticalScaleInstanceProvider).validateInstanceTypeForVerticalScaling(any(), any(), any(), any(), any());

        BadRequestException badRequestException = assertThrows(BadRequestException.class,
                () -> underTest.validateInstanceType(stack, verticalScaleRequest("compute", "m3.8xlarge"), true));

        assertEquals("The instance type(s) m3.4xlarge of the instances in host group 'compute' are not among the expected instance types " +
                "m3.xlarge, m3.2xlarge, so the requested instance type must be compatible with all instance types currently in use " +
                "(m3.4xlarge, m3.xlarge). The current instancetype m3.4xlarge has more Ephemeral Disk than the requested m3.8xlarge.",
                badRequestException.getMessage());
        assertEquals(compatibilityException, badRequestException.getCause());
        verify(cloudbreakEventService).fireCloudbreakInstanceGroupEvent(1L, "AVAILABLE", "compute", STACK_VERTICALSCALE_INSTANCE_TYPES_NOT_IN_TEMPLATE,
                List.of("compute", "m3.4xlarge", "m3.xlarge, m3.2xlarge"));
    }

    @Test
    public void testValidateInstanceTypeWithProviderTypeNotInTemplateExplainsDriftWhenOnlyValidating() {
        VmType templateVmType = vmType("m3.xlarge", 1, 1, null, null, List.of("1"));
        VmType unexpectedVmType = vmType("m3.4xlarge", 4, 4, null, null, List.of("1"));
        VmType requestedVmType = vmType("m3.8xlarge", 8, 8, null, null, List.of("1"));
        Template template = new Template();
        template.setInstanceStorageCount(0);
        InstanceGroup instanceGroup = instanceGroup("compute", "m3.xlarge", template);
        instanceGroup.setInstanceMetaData(Set.of(instanceMetaData("i-1", "m3.4xlarge", InstanceStatus.SERVICES_HEALTHY)));
        setupInstanceTypeValidation(instanceGroup, templateVmType, unexpectedVmType, requestedVmType);
        doThrow(new BadRequestException("Unable to resize since changing CPU architecture is not supported."))
                .when(verticalScaleInstanceProvider).validateInstanceTypeForVerticalScaling(any(), any(), any(), any(), any());

        BadRequestException badRequestException = assertThrows(BadRequestException.class,
                () -> underTest.validateInstanceType(stack, verticalScaleRequest("compute", "m3.8xlarge"), false));

        assertEquals("The instance type(s) m3.4xlarge of the instances in host group 'compute' are not among the expected instance types " +
                "m3.xlarge, so the requested instance type must be compatible with all instance types currently in use (m3.4xlarge). " +
                "Unable to resize since changing CPU architecture is not supported.", badRequestException.getMessage());
        verify(cloudbreakEventService, never()).fireCloudbreakInstanceGroupEvent(any(), any(), any(), any(), any());
    }

    @Test
    public void testValidateInstanceTypeWithoutDriftRethrowsCompatibilityErrorUnchanged() {
        VmType templateVmType = vmType("m3.xlarge", 1, 1, null, null, List.of("1"));
        VmType requestedVmType = vmType("m3.8xlarge", 8, 8, null, null, List.of("1"));
        Template template = new Template();
        template.setInstanceStorageCount(0);
        InstanceGroup instanceGroup = instanceGroup("compute", "m3.xlarge", template);
        instanceGroup.setInstanceMetaData(Set.of(instanceMetaData("i-1", "m3.xlarge", InstanceStatus.SERVICES_HEALTHY)));
        setupInstanceTypeValidation(instanceGroup, templateVmType, requestedVmType);
        BadRequestException compatibilityException = new BadRequestException("Unable to resize since changing CPU architecture is not supported.");
        doThrow(compatibilityException).when(verticalScaleInstanceProvider).validateInstanceTypeForVerticalScaling(any(), any(), any(), any(), any());

        BadRequestException badRequestException = assertThrows(BadRequestException.class,
                () -> underTest.validateInstanceType(stack, verticalScaleRequest("compute", "m3.8xlarge"), true));

        assertEquals(compatibilityException, badRequestException);
        verify(cloudbreakEventService, never()).fireCloudbreakInstanceGroupEvent(any(), any(), any(), any(), any());
    }

    @Test
    public void testValidateInstanceTypeWithProviderTypeNotInTemplateDoesNotNotifyWhenOnlyValidating() {
        VmType templateVmType = vmType("m3.xlarge", 1, 1, null, null, List.of("1"));
        VmType unexpectedVmType = vmType("m3.4xlarge", 4, 4, null, null, List.of("1"));
        VmType requestedVmType = vmType("m3.8xlarge", 8, 8, null, null, List.of("1"));
        Template template = new Template();
        template.setInstanceStorageCount(0);
        InstanceGroup instanceGroup = instanceGroup("compute", "m3.xlarge", template);
        instanceGroup.setInstanceMetaData(Set.of(instanceMetaData("i-1", "m3.4xlarge", InstanceStatus.SERVICES_HEALTHY)));
        setupInstanceTypeValidation(instanceGroup, templateVmType, unexpectedVmType, requestedVmType);

        underTest.validateInstanceType(stack, verticalScaleRequest("compute", "m3.8xlarge"), false);

        verify(verticalScaleInstanceProvider).validateInstanceTypeForVerticalScaling(any(), eq(List.of(Optional.of(unexpectedVmType))),
                eq(List.of(Optional.of(requestedVmType))), isNull(), any());
        verify(cloudbreakEventService, never()).fireCloudbreakInstanceGroupEvent(any(), any(), any(), any(), any());
    }

    @Test
    public void testValidateInstanceTypeIgnoresInstancesDeletedOnProviderSide() {
        VmType templateVmType = vmType("m3.xlarge", 1, 1, null, null, List.of("1"));
        VmType staleVmType = vmType("m3.4xlarge", 4, 4, null, null, List.of("1"));
        VmType requestedVmType = vmType("m3.8xlarge", 8, 8, null, null, List.of("1"));
        Template template = new Template();
        template.setInstanceStorageCount(0);
        InstanceGroup instanceGroup = instanceGroup("compute", "m3.xlarge", template);
        instanceGroup.setInstanceMetaData(Set.of(instanceMetaData("i-1", "m3.xlarge", InstanceStatus.SERVICES_HEALTHY),
                instanceMetaData("i-2", "m3.4xlarge", InstanceStatus.DELETED_ON_PROVIDER_SIDE),
                instanceMetaData("i-3", "m3.4xlarge", InstanceStatus.DELETED_BY_PROVIDER)));
        setupInstanceTypeValidation(instanceGroup, templateVmType, staleVmType, requestedVmType);

        underTest.validateInstanceType(stack, verticalScaleRequest("compute", "m3.8xlarge"), true);

        verify(verticalScaleInstanceProvider).validateInstanceTypeForVerticalScaling(any(), eq(List.of(Optional.of(templateVmType))),
                eq(List.of(Optional.of(requestedVmType))), isNull(), any());
        verify(cloudbreakEventService, never()).fireCloudbreakInstanceGroupEvent(any(), any(), any(), any(), any());
    }

    @Test
    public void testValidateInstanceTypeResolvesProviderTypesCaseInsensitivelyAndDeduplicatesThem() {
        VmType templateVmType = vmType("Standard_D8_v3", 1, 1, null, null, List.of("1"));
        VmType requestedVmType = vmType("Standard_D16_v3", 2, 2, null, null, List.of("1"));
        Template template = new Template();
        template.setInstanceStorageCount(0);
        InstanceGroup instanceGroup = instanceGroup("compute", "Standard_D8_v3", template);
        instanceGroup.setInstanceMetaData(Set.of(instanceMetaData("i-1", "standard_d8_v3", InstanceStatus.SERVICES_HEALTHY),
                instanceMetaData("i-2", "STANDARD_D8_V3", InstanceStatus.SERVICES_HEALTHY)));
        setupInstanceTypeValidation(instanceGroup, templateVmType, requestedVmType);

        underTest.validateInstanceType(stack, verticalScaleRequest("compute", "Standard_D16_v3"), true);

        verify(verticalScaleInstanceProvider).validateInstanceTypeForVerticalScaling(any(), eq(List.of(Optional.of(templateVmType))),
                eq(List.of(Optional.of(requestedVmType))), isNull(), any());
        verify(cloudbreakEventService, never()).fireCloudbreakInstanceGroupEvent(any(), any(), any(), any(), any());
    }

    private void setupInstanceTypeValidation(InstanceGroup instanceGroup, VmType... vmTypes) {
        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup));
        when(stack.getEnvironmentCrn()).thenReturn("crn");
        lenient().when(stack.getId()).thenReturn(1L);
        lenient().when(stack.getStatus()).thenReturn(Status.AVAILABLE);
        Credential credential = credential();
        when(credentialClientService.getByEnvironmentCrn(eq("crn"))).thenReturn(credential);
        when(credentialToExtendedCloudCredentialConverter.convert(eq(credential))).thenReturn(extendedCloudCredential());
        when(stack.isMultiAz()).thenReturn(false);
        when(stack.getRegion()).thenReturn("eu");
        when(stack.getAvailabilityZone()).thenReturn("eu1");
        when(stack.getPlatformVariant()).thenReturn("AWS");
        when(cloudParameterService.getVmTypesV2(any(), anyString(), anyString(), any(), any())).thenReturn(cloudVmTypes("eu1", vmTypes));
    }

    private StackVerticalScaleV4Request verticalScaleRequest(String group, String instanceType) {
        InstanceTemplateV4Request instanceTemplateV4Request = new InstanceTemplateV4Request();
        instanceTemplateV4Request.setInstanceType(instanceType);
        StackVerticalScaleV4Request stackVerticalScaleV4Request = new StackVerticalScaleV4Request();
        stackVerticalScaleV4Request.setStackId(1L);
        stackVerticalScaleV4Request.setGroup(group);
        stackVerticalScaleV4Request.setTemplate(instanceTemplateV4Request);
        return stackVerticalScaleV4Request;
    }

    private InstanceMetaData instanceMetaData(String instanceId, String providerInstanceType, InstanceStatus instanceStatus) {
        InstanceMetaData instanceMetaData = new InstanceMetaData();
        instanceMetaData.setInstanceId(instanceId);
        instanceMetaData.setProviderInstanceType(providerInstanceType);
        instanceMetaData.setInstanceStatus(instanceStatus);
        return instanceMetaData;
    }

    @Test
    public void testValidateInstanceTypeAcceptsCaseDifferenceBetweenTemplateAndProviderInstanceType() {
        String instanceGroupNameInRequest = "compute";
        String templateInstanceType = "Standard_D8_v3";
        String providerInstanceTypeDifferentCase = "standard_d8_v3";

        Template template = new Template();
        template.setInstanceStorageCount(0);

        InstanceGroup instanceGroup = instanceGroup(instanceGroupNameInRequest, templateInstanceType, template);
        InstanceMetaData imd1 = new InstanceMetaData();
        imd1.setProviderInstanceType(providerInstanceTypeDifferentCase);
        instanceGroup.setInstanceMetaData(Set.of(imd1));

        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup));
        when(stack.getEnvironmentCrn()).thenReturn("crn");
        Credential credential = credential();
        ExtendedCloudCredential cloudCredential = extendedCloudCredential();
        when(credentialClientService.getByEnvironmentCrn(eq("crn"))).thenReturn(credential);
        when(credentialToExtendedCloudCredentialConverter.convert(eq(credential))).thenReturn(cloudCredential);

        VmType vt = vmType(providerInstanceTypeDifferentCase, 1, 1, null, null, List.of("1"));
        VmType vtRequested = vmType("Standard_D16_v3", 2, 2, null, null, List.of("1"));
        CloudVmTypes cloudVmTypes = cloudVmTypes("eu1", vt, vtRequested);

        when(stack.isMultiAz()).thenReturn(false);
        when(stack.getRegion()).thenReturn("eu");
        when(stack.getAvailabilityZone()).thenReturn("eu1");
        when(stack.getPlatformVariant()).thenReturn("AZURE");
        when(cloudParameterService.getVmTypesV2(any(), anyString(), anyString(), any(), any())).thenReturn(cloudVmTypes);

        InstanceTemplateV4Request instanceTemplateV4Request = new InstanceTemplateV4Request();
        instanceTemplateV4Request.setInstanceType("Standard_D16_v3");

        StackVerticalScaleV4Request stackVerticalScaleV4Request = new StackVerticalScaleV4Request();
        stackVerticalScaleV4Request.setStackId(1L);
        stackVerticalScaleV4Request.setGroup(instanceGroupNameInRequest);
        stackVerticalScaleV4Request.setTemplate(instanceTemplateV4Request);

        underTest.validateInstanceType(stack, stackVerticalScaleV4Request, true);

        verify(verticalScaleInstanceProvider, times(1)).validateInstanceTypeForVerticalScaling(any(), any(), any(), isNull(), any());
    }

    @Test
    public void testValidateInstanceTypeIgnoresTerminatedAndZombieInstanceMetadata() {
        String instanceGroupNameInRequest = "compute";
        String templateInstanceType = "m3.xlarge";
        // Terminated/zombie metadata carries an obsolete instance type that's NOT in the template;
        // it must be filtered out and not cause a BadRequestException.
        String terminatedProviderInstanceType = "m3.legacy";

        Template template = new Template();
        template.setInstanceStorageCount(0);

        InstanceGroup instanceGroup = instanceGroup(instanceGroupNameInRequest, templateInstanceType, template);
        InstanceMetaData terminated =
                new InstanceMetaData();
        terminated.setProviderInstanceType(terminatedProviderInstanceType);
        terminated.setInstanceStatus(InstanceStatus.TERMINATED);
        InstanceMetaData zombie =
                new InstanceMetaData();
        zombie.setProviderInstanceType(terminatedProviderInstanceType);
        zombie.setInstanceStatus(InstanceStatus.ZOMBIE);
        instanceGroup.setInstanceMetaData(Set.of(terminated, zombie));

        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup));
        when(stack.getEnvironmentCrn()).thenReturn("crn");
        Credential credential = credential();
        ExtendedCloudCredential cloudCredential = extendedCloudCredential();
        when(credentialClientService.getByEnvironmentCrn(eq("crn"))).thenReturn(credential);
        when(credentialToExtendedCloudCredentialConverter.convert(eq(credential))).thenReturn(cloudCredential);

        VmType vt = vmType(templateInstanceType, 1, 1, null, null, List.of("1"));
        VmType vtRequested = vmType("m3.2xlarge", 2, 2, null, null, List.of("1"));
        CloudVmTypes cloudVmTypes = cloudVmTypes("eu1", vt, vtRequested);

        when(stack.isMultiAz()).thenReturn(false);
        when(stack.getRegion()).thenReturn("eu");
        when(stack.getAvailabilityZone()).thenReturn("eu1");
        when(stack.getPlatformVariant()).thenReturn("AWS");
        when(cloudParameterService.getVmTypesV2(any(), anyString(), anyString(), any(), any())).thenReturn(cloudVmTypes);

        InstanceTemplateV4Request instanceTemplateV4Request = new InstanceTemplateV4Request();
        instanceTemplateV4Request.setInstanceType("m3.2xlarge");

        StackVerticalScaleV4Request stackVerticalScaleV4Request = new StackVerticalScaleV4Request();
        stackVerticalScaleV4Request.setStackId(1L);
        stackVerticalScaleV4Request.setGroup(instanceGroupNameInRequest);
        stackVerticalScaleV4Request.setTemplate(instanceTemplateV4Request);

        underTest.validateInstanceType(stack, stackVerticalScaleV4Request, true);

        verify(verticalScaleInstanceProvider, times(1)).validateInstanceTypeForVerticalScaling(any(), any(), any(), isNull(), any());
    }

    @Test
    public void testValidateInstanceTypeDropsIncompatibleFallbacksAndNotifies() {
        Map<String, VmType> vmTypes = fallbackVmTypes();
        StackVerticalScaleV4Request request = setupFallbackFiltering(vmTypes, List.of("m5.4xlarge", "m5.8xlarge", "m5.12xlarge"));
        when(verticalScaleInstanceProvider.findVerticalScaleIncompatibility(any(), any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        when(verticalScaleInstanceProvider.findVerticalScaleIncompatibility(any(), any(), eq(Optional.of(vmTypes.get("m5.4xlarge"))), any(), any(), any()))
                .thenReturn(Optional.of("The current instancetype m5.xlarge has more Ephemeral Disk than the requested m5.4xlarge."));
        when(verticalScaleInstanceProvider.findVerticalScaleIncompatibility(any(), any(), eq(Optional.empty()), any(), any(), any()))
                .thenReturn(Optional.of("The requested instancetype does not exist on provider side."));

        underTest.validateInstanceType(stack, request, true);

        assertEquals(List.of("m5.8xlarge"), request.getTemplate().getFallbackInstanceTypes());
        verify(cloudbreakEventService).fireCloudbreakInstanceGroupEvent(1L, "AVAILABLE", "compute",
                STACK_INSTANCE_TYPE_VALIDATION_VERTICAL_SCALE_FALLBACK_INCOMPATIBLE,
                List.of("compute", "m5.xlarge", "m5.4xlarge (The current instancetype m5.xlarge has more Ephemeral Disk than the requested m5.4xlarge); "
                        + "m5.12xlarge (The requested instancetype does not exist on provider side)"));
    }

    @Test
    public void testValidateInstanceTypeDropsIncompatibleFallbacksWithoutNotification() {
        Map<String, VmType> vmTypes = fallbackVmTypes();
        StackVerticalScaleV4Request request = setupFallbackFiltering(vmTypes, List.of("m5.4xlarge", "m5.8xlarge"));
        when(verticalScaleInstanceProvider.findVerticalScaleIncompatibility(any(), any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        when(verticalScaleInstanceProvider.findVerticalScaleIncompatibility(any(), any(), eq(Optional.of(vmTypes.get("m5.4xlarge"))), any(), any(), any()))
                .thenReturn(Optional.of("Unable to resize since changing CPU architecture is not supported."));

        underTest.validateInstanceType(stack, request, false);

        assertEquals(List.of("m5.8xlarge"), request.getTemplate().getFallbackInstanceTypes());
        verify(cloudbreakEventService, never()).fireCloudbreakInstanceGroupEvent(any(), any(), any(), any(), any());
    }

    @Test
    public void testValidateInstanceTypeRemovesDuplicateAndRequestedFallbacksSilently() {
        StackVerticalScaleV4Request request = setupFallbackFiltering(fallbackVmTypes(), List.of("m5.2xlarge", "m5.8xlarge", "m5.8xlarge"));

        underTest.validateInstanceType(stack, request, true);

        assertEquals(List.of("m5.8xlarge"), request.getTemplate().getFallbackInstanceTypes());
        verify(verticalScaleInstanceProvider, times(1)).findVerticalScaleIncompatibility(any(), any(), any(), any(), any(), any());
        verify(cloudbreakEventService, never()).fireCloudbreakInstanceGroupEvent(any(), any(), any(), any(), any());
    }

    @Test
    public void testValidateInstanceTypeValidatesOnlyTheRequestedInstanceTypeStrictly() {
        Map<String, VmType> vmTypes = fallbackVmTypes();
        StackVerticalScaleV4Request request = setupFallbackFiltering(vmTypes, List.of("m5.8xlarge"));

        underTest.validateInstanceType(stack, request, true);

        verify(verticalScaleInstanceProvider).validateInstanceTypeForVerticalScaling(any(), eq(List.of(Optional.of(vmTypes.get("m5.xlarge")))),
                eq(List.of(Optional.of(vmTypes.get("m5.2xlarge")))), isNull(), any());
        verify(verticalScaleInstanceProvider).findVerticalScaleIncompatibility(any(), eq(List.of(Optional.of(vmTypes.get("m5.xlarge")))),
                eq(Optional.of(vmTypes.get("m5.8xlarge"))), isNull(), any(), eq(CdpResourceType.DEFAULT));
        assertEquals(List.of("m5.8xlarge"), request.getTemplate().getFallbackInstanceTypes());
    }

    @Test
    public void testValidateInstanceTypeFailsOnInvalidRequestedInstanceTypeWithoutFilteringFallbacks() {
        StackVerticalScaleV4Request request = setupFallbackFiltering(fallbackVmTypes(), List.of("m5.4xlarge", "m5.8xlarge"));
        doThrow(new BadRequestException("Unable to resize since changing CPU architecture is not supported."))
                .when(verticalScaleInstanceProvider).validateInstanceTypeForVerticalScaling(any(), any(), any(), any(), any());

        BadRequestException exception = assertThrows(BadRequestException.class, () -> underTest.validateInstanceType(stack, request, true));

        assertEquals("Unable to resize since changing CPU architecture is not supported.", exception.getMessage());
        assertEquals(List.of("m5.4xlarge", "m5.8xlarge"), request.getTemplate().getFallbackInstanceTypes());
        verify(verticalScaleInstanceProvider, never()).findVerticalScaleIncompatibility(any(), any(), any(), any(), any(), any());
        verify(cloudbreakEventService, never()).fireCloudbreakInstanceGroupEvent(any(), any(), any(), any(), any());
    }

    @Test
    public void testValidateInstanceTypeKeepsAndFiltersCurrentFallbacksWhenInstanceTypeUnchangedAndNoFallbacksRequested() {
        Map<String, VmType> vmTypes = fallbackVmTypes();
        StackVerticalScaleV4Request request = setupFallbackFiltering(vmTypes, null);
        InstanceGroup instanceGroup = stack.getInstanceGroups().iterator().next();
        instanceGroup.getTemplate().setFallbackInstanceTypes(new Json(List.of("m5.4xlarge", "m5.8xlarge")));
        request.getTemplate().setInstanceType("M5.XLARGE");
        when(verticalScaleInstanceProvider.findVerticalScaleIncompatibility(any(), any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        when(verticalScaleInstanceProvider.findVerticalScaleIncompatibility(any(), any(), eq(Optional.of(vmTypes.get("m5.4xlarge"))), any(), any(), any()))
                .thenReturn(Optional.of("Unable to resize since changing CPU architecture is not supported."));

        underTest.validateInstanceType(stack, request, false);

        assertEquals(List.of("m5.8xlarge"), request.getTemplate().getFallbackInstanceTypes());
    }

    @Test
    public void testValidateInstanceTypeDoesNotKeepCurrentFallbacksWhenInstanceTypeChanges() {
        StackVerticalScaleV4Request request = setupFallbackFiltering(fallbackVmTypes(), null);
        stack.getInstanceGroups().iterator().next().getTemplate().setFallbackInstanceTypes(new Json(List.of("m5.8xlarge")));

        underTest.validateInstanceType(stack, request, false);

        assertNull(request.getTemplate().getFallbackInstanceTypes());
        verify(verticalScaleInstanceProvider, never()).findVerticalScaleIncompatibility(any(), any(), any(), any(), any(), any());
    }

    @Test
    public void testValidateInstanceTypeDoesNotOverrideExplicitEmptyFallbacksWhenInstanceTypeUnchanged() {
        StackVerticalScaleV4Request request = setupFallbackFiltering(fallbackVmTypes(), List.of());
        stack.getInstanceGroups().iterator().next().getTemplate().setFallbackInstanceTypes(new Json(List.of("m5.8xlarge")));
        request.getTemplate().setInstanceType("m5.xlarge");

        underTest.validateInstanceType(stack, request, false);

        assertEquals(List.of(), request.getTemplate().getFallbackInstanceTypes());
    }

    @Test
    public void testValidateFallbackInstanceTypesPassesWhenAllCompatible() {
        Map<String, VmType> vmTypes = fallbackVmTypes();
        setupFallbackFiltering(vmTypes, null);
        InstanceGroup instanceGroup = stack.getInstanceGroups().iterator().next();
        when(verticalScaleInstanceProvider.findVerticalScaleIncompatibility(any(), any(), any(), any(), any(), any())).thenReturn(Optional.empty());

        List<String> result = underTest.validateFallbackInstanceTypes(stack, instanceGroup, List.of("m5.4xlarge", "m5.8xlarge"));

        assertEquals(List.of("m5.4xlarge", "m5.8xlarge"), result);
        verify(verticalScaleInstanceProvider).findVerticalScaleIncompatibility(any(), eq(List.of(Optional.of(vmTypes.get("m5.xlarge")))),
                eq(Optional.of(vmTypes.get("m5.4xlarge"))), isNull(), any(), eq(CdpResourceType.DEFAULT));
        verify(verticalScaleInstanceProvider).findVerticalScaleIncompatibility(any(), eq(List.of(Optional.of(vmTypes.get("m5.xlarge")))),
                eq(Optional.of(vmTypes.get("m5.8xlarge"))), isNull(), any(), eq(CdpResourceType.DEFAULT));
        verify(verticalScaleInstanceProvider, never()).validateInstanceTypeForVerticalScaling(any(), any(), any(), any(), any());
    }

    @Test
    public void testValidateFallbackInstanceTypesReturnsProviderCasing() {
        Map<String, VmType> vmTypes = fallbackVmTypes();
        setupFallbackFiltering(vmTypes, null);
        InstanceGroup instanceGroup = stack.getInstanceGroups().iterator().next();
        when(verticalScaleInstanceProvider.findVerticalScaleIncompatibility(any(), any(), any(), any(), any(), any())).thenReturn(Optional.empty());

        List<String> result = underTest.validateFallbackInstanceTypes(stack, instanceGroup, List.of("M5.4XLARGE", "m5.8XLarge"));

        assertEquals(List.of("m5.4xlarge", "m5.8xlarge"), result);
        verify(verticalScaleInstanceProvider).findVerticalScaleIncompatibility(any(), any(), eq(Optional.of(vmTypes.get("m5.4xlarge"))), any(), any(),
                any());
    }

    @Test
    public void testValidateFallbackInstanceTypesRejectsAllIncompatibleOnesWithReasons() {
        Map<String, VmType> vmTypes = fallbackVmTypes();
        setupFallbackFiltering(vmTypes, null);
        InstanceGroup instanceGroup = stack.getInstanceGroups().iterator().next();
        when(verticalScaleInstanceProvider.findVerticalScaleIncompatibility(any(), any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        when(verticalScaleInstanceProvider.findVerticalScaleIncompatibility(any(), any(), eq(Optional.of(vmTypes.get("m5.4xlarge"))), any(), any(), any()))
                .thenReturn(Optional.of("Unable to resize since changing CPU architecture is not supported."));
        when(verticalScaleInstanceProvider.findVerticalScaleIncompatibility(any(), any(), eq(Optional.empty()), any(), any(), any()))
                .thenReturn(Optional.of("The requested instancetype does not exist on provider side."));

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validateFallbackInstanceTypes(stack, instanceGroup, List.of("m5.4xlarge", "m5.8xlarge", "m5.12xlarge")));

        assertEquals("The following fallback instance type(s) cannot replace the instance type(s) currently in use (m5.xlarge) in host group 'compute': "
                + "m5.4xlarge (Unable to resize since changing CPU architecture is not supported); "
                + "m5.12xlarge (The requested instancetype does not exist on provider side).", exception.getMessage());
    }

    @Test
    public void testValidateFallbackInstanceTypesValidatesAgainstProviderInstanceTypesNotInTemplate() {
        Map<String, VmType> vmTypes = fallbackVmTypes();
        setupFallbackFiltering(vmTypes, null);
        InstanceGroup instanceGroup = stack.getInstanceGroups().iterator().next();
        InstanceMetaData onFallbackType = new InstanceMetaData();
        onFallbackType.setInstanceStatus(InstanceStatus.SERVICES_HEALTHY);
        onFallbackType.setProviderInstanceType("m5.2xlarge");
        instanceGroup.setInstanceMetaData(Set.of(onFallbackType));
        when(verticalScaleInstanceProvider.findVerticalScaleIncompatibility(any(), any(), any(), any(), any(), any())).thenReturn(Optional.empty());

        assertEquals(List.of("m5.8xlarge"), underTest.validateFallbackInstanceTypes(stack, instanceGroup, List.of("m5.8xlarge")));

        verify(verticalScaleInstanceProvider).findVerticalScaleIncompatibility(any(), eq(List.of(Optional.of(vmTypes.get("m5.2xlarge")))),
                eq(Optional.of(vmTypes.get("m5.8xlarge"))), isNull(), any(), eq(CdpResourceType.DEFAULT));
    }

    @Test
    public void testGetDistroxEnabledInstanceTypes() {
        when(cloudPlatformConnectors.get(platform("AWS"), Variant.variant("AWS_NATIVE"))).thenReturn(cloudConnector);
        when(cloudConnector.parameters()).thenReturn(platformParameters);
        when(platformParameters.getDistroxEnabledInstanceTypes(Architecture.X86_64)).thenReturn(Set.of("m5.xlarge"));

        assertEquals(Set.of("m5.xlarge"), underTest.getDistroxEnabledInstanceTypes(Architecture.X86_64, "AWS_NATIVE", "AWS"));
    }

    @Test
    public void testValidateIfInstanceAvailableMatchesEnabledInstanceTypesCaseSensitively() {
        when(cloudPlatformConnectors.get(any(), any())).thenReturn(cloudConnector);
        when(cloudConnector.parameters()).thenReturn(platformParameters);
        when(platformParameters.getDistroxEnabledInstanceTypes(Architecture.X86_64)).thenReturn(Set.of("m5.xlarge"));
        when(entitlementService.enableDistroxInstanceTypesEnabled("accountId")).thenReturn(false);

        underTest.validateIfInstanceAvailable("accountId", "m5.xlarge", Architecture.X86_64, "AWS_NATIVE", "AWS");
        BadRequestException badRequestException = assertThrows(BadRequestException.class,
                () -> underTest.validateIfInstanceAvailable("accountId", "M5.XLARGE", Architecture.X86_64, "AWS_NATIVE", "AWS"));
        assertEquals("The requested instancetype: M5.XLARGE is not enabled for vertical scaling.", badRequestException.getMessage());
    }

    @Test
    public void testValidateIfInstanceAvailablePassesWithEntitlement() {
        when(cloudPlatformConnectors.get(any(), any())).thenReturn(cloudConnector);
        when(cloudConnector.parameters()).thenReturn(platformParameters);
        when(platformParameters.getDistroxEnabledInstanceTypes(Architecture.X86_64)).thenReturn(Set.of("m5.xlarge"));
        when(entitlementService.enableDistroxInstanceTypesEnabled("accountId")).thenReturn(true);

        underTest.validateIfInstanceAvailable("accountId", "m5.8xlarge", Architecture.X86_64, "AWS_NATIVE", "AWS");
    }

    private Map<String, VmType> fallbackVmTypes() {
        // m5.12xlarge is intentionally not offered by the provider
        return List.of("m5.xlarge", "m5.2xlarge", "m5.4xlarge", "m5.8xlarge").stream()
                .collect(Collectors.toMap(name -> name, name -> vmType(name, 16, 4, null, null, List.of("1"))));
    }

    private StackVerticalScaleV4Request setupFallbackFiltering(Map<String, VmType> vmTypes, List<String> fallbackInstanceTypes) {
        String group = "compute";
        Template template = new Template();
        template.setInstanceStorageCount(0);
        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup(group, "m5.xlarge", template)));
        when(stack.getEnvironmentCrn()).thenReturn("crn");
        lenient().when(stack.getId()).thenReturn(1L);
        lenient().when(stack.getStatus()).thenReturn(Status.AVAILABLE);
        Credential credential = credential();
        when(credentialClientService.getByEnvironmentCrn(eq("crn"))).thenReturn(credential);
        when(credentialToExtendedCloudCredentialConverter.convert(eq(credential))).thenReturn(extendedCloudCredential());
        when(stack.isMultiAz()).thenReturn(false);
        when(stack.getRegion()).thenReturn("eu");
        when(stack.getAvailabilityZone()).thenReturn("eu1");
        when(stack.getPlatformVariant()).thenReturn("AWS");
        when(cloudParameterService.getVmTypesV2(any(), anyString(), anyString(), any(), any()))
                .thenReturn(cloudVmTypes("eu1", vmTypes.values().toArray(new VmType[0])));

        InstanceTemplateV4Request instanceTemplateV4Request = new InstanceTemplateV4Request();
        instanceTemplateV4Request.setInstanceType("m5.2xlarge");
        instanceTemplateV4Request.setFallbackInstanceTypes(fallbackInstanceTypes);
        StackVerticalScaleV4Request request = new StackVerticalScaleV4Request();
        request.setStackId(1L);
        request.setGroup(group);
        request.setTemplate(instanceTemplateV4Request);
        return request;
    }

    private Credential credential() {
        return Credential.builder().crn("crn").name("name").cloudPlatform("aws").account("accountId").attributes(new Json("")).build();
    }

    private ExtendedCloudCredential extendedCloudCredential() {
        return new ExtendedCloudCredential(
                new CloudCredential(),
                "aws",
                "",
                "accountId",
                List.of());
    }

    private CloudVmTypes cloudVmTypes(String zone, VmType... vmTypes) {
        CloudVmTypes cloudVmTypes = new CloudVmTypes();
        Map<String, Set<VmType>> map = new HashMap<>();
        map.put(zone, Arrays.stream(vmTypes).collect(Collectors.toSet()));
        cloudVmTypes.setCloudVmResponses(map);
        return cloudVmTypes;
    }

    public VmType vmType(String name, int memory, int cpu, VolumeParameterConfig autoAttached, VolumeParameterConfig ephemeral, List<String> availabilityZones) {
        return vmTypeWithMeta(name,
                VmTypeMeta.VmTypeMetaBuilder.builder()
                        .withAutoAttachedConfig(autoAttached)
                        .withCpuAndMemory(cpu, memory)
                        .withEphemeralConfig(ephemeral)
                        .withAvailabilityZones(availabilityZones)
                        .create(),
                false);
    }
}
