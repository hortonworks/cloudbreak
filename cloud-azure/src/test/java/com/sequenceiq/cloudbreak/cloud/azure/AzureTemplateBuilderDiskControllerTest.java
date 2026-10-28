package com.sequenceiq.cloudbreak.cloud.azure;

import static com.sequenceiq.cloudbreak.cloud.azure.subnetstrategy.AzureSubnetStrategy.SubnetStratgyType.FILL;
import static com.sequenceiq.cloudbreak.constant.AzureConstants.HYPER_V_GENERATION_TAG;
import static java.util.Collections.emptyList;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.ui.freemarker.FreeMarkerConfigurationFactoryBean;

import com.google.common.collect.ImmutableMap;
import com.sequenceiq.cloudbreak.cloud.azure.image.AzureImageHyperVGenerationResolver;
import com.sequenceiq.cloudbreak.cloud.azure.subnetstrategy.AzureSubnetStrategy;
import com.sequenceiq.cloudbreak.cloud.azure.util.AzureDiskControllerTypeResolver;
import com.sequenceiq.cloudbreak.cloud.azure.util.AzureVirtualMachineTypeProvider;
import com.sequenceiq.cloudbreak.cloud.azure.util.CustomVMImageNameProvider;
import com.sequenceiq.cloudbreak.cloud.azure.validator.AzureAcceleratedNetworkValidator;
import com.sequenceiq.cloudbreak.cloud.azure.view.AzureCredentialView;
import com.sequenceiq.cloudbreak.cloud.azure.view.AzureStackView;
import com.sequenceiq.cloudbreak.cloud.azure.view.AzureStorageView;
import com.sequenceiq.cloudbreak.cloud.context.CloudContext;
import com.sequenceiq.cloudbreak.cloud.model.AvailabilityZone;
import com.sequenceiq.cloudbreak.cloud.model.CloudCredential;
import com.sequenceiq.cloudbreak.cloud.model.CloudInstance;
import com.sequenceiq.cloudbreak.cloud.model.CloudStack;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmTypes;
import com.sequenceiq.cloudbreak.cloud.model.CloudVolumeUsageType;
import com.sequenceiq.cloudbreak.cloud.model.Group;
import com.sequenceiq.cloudbreak.cloud.model.Image;
import com.sequenceiq.cloudbreak.cloud.model.InstanceAuthentication;
import com.sequenceiq.cloudbreak.cloud.model.InstanceStatus;
import com.sequenceiq.cloudbreak.cloud.model.InstanceTemplate;
import com.sequenceiq.cloudbreak.cloud.model.Location;
import com.sequenceiq.cloudbreak.cloud.model.Network;
import com.sequenceiq.cloudbreak.cloud.model.PortDefinition;
import com.sequenceiq.cloudbreak.cloud.model.Region;
import com.sequenceiq.cloudbreak.cloud.model.Security;
import com.sequenceiq.cloudbreak.cloud.model.SecurityRule;
import com.sequenceiq.cloudbreak.cloud.model.Subnet;
import com.sequenceiq.cloudbreak.cloud.model.VmType;
import com.sequenceiq.cloudbreak.cloud.model.VmTypeMeta;
import com.sequenceiq.cloudbreak.cloud.model.Volume;
import com.sequenceiq.cloudbreak.common.network.NetworkConstants;
import com.sequenceiq.cloudbreak.common.type.TemporaryStorage;
import com.sequenceiq.cloudbreak.util.FreeMarkerTemplateUtils;
import com.sequenceiq.common.api.type.InstanceGroupType;

import freemarker.template.Configuration;

@ExtendWith(MockitoExtension.class)
class AzureTemplateBuilderDiskControllerTest {

    private static final String FLAVOR = "Standard_D16ds_v6";

    private static final String LATEST_TEMPLATE_PATH = "templates/arm-v2.ftl";

    private static final String CUSTOM_IMAGE_NAME = "cloudbreak-image.vhd";

    private static final Region REGION = Region.region("westus2");

    @InjectMocks
    private AzureTemplateBuilder azureTemplateBuilder = new AzureTemplateBuilder();

    @Mock
    private AzureUtils azureUtils;

    @Mock
    private AzureStorage azureStorage;

    @Mock
    private AzureAcceleratedNetworkValidator azureAcceleratedNetworkValidator;

    @Mock
    private CustomVMImageNameProvider customVMImageNameProvider;

    @Mock
    private AzurePlatformResources platformResources;

    @Spy
    private FreeMarkerTemplateUtils freeMarkerTemplateUtils;

    @Spy
    private AzureVirtualMachineTypeProvider azureVirtualMachineTypeProvider;

    @Spy
    private AzureImageHyperVGenerationResolver azureImageHyperVGenerationResolver;

    @Spy
    private AzureDiskControllerTypeResolver azureDiskControllerTypeResolver;

    private CloudContext cloudContext;

    private AzureCredentialView azureCredentialView;

    private AzureStorageView azureStorageView;

    private AzureSubnetStrategy azureSubnetStrategy;

    private InstanceAuthentication instanceAuthentication;

    @BeforeEach
    void setUp() throws Exception {
        FreeMarkerConfigurationFactoryBean factoryBean = new FreeMarkerConfigurationFactoryBean();
        factoryBean.setPreferFileSystemAccess(false);
        factoryBean.setTemplateLoaderPath("classpath:/");
        factoryBean.afterPropertiesSet();
        Configuration configuration = factoryBean.getObject();
        ReflectionTestUtils.setField(azureTemplateBuilder, "freemarkerConfiguration", configuration);
        ReflectionTestUtils.setField(azureTemplateBuilder, "armTemplateParametersPath", "templates/parameters.ftl");
        ReflectionTestUtils.setField(azureTemplateBuilder, "armTemplatePath", LATEST_TEMPLATE_PATH);
        instanceAuthentication = new InstanceAuthentication("sshkey", "", "cloudbreak");
        cloudContext = CloudContext.Builder.builder()
                .withId(7899L)
                .withName("diskcontrollertest")
                .withCrn("crn")
                .withPlatform("dummy1")
                .withLocation(Location.location(REGION, new AvailabilityZone("availabilityZone")))
                .withWorkspaceId(1L)
                .build();
        azureCredentialView = new AzureCredentialView(new CloudCredential("crn", "test", new HashMap<>(), "acc"));
        azureStorageView = new AzureStorageView(azureCredentialView, cloudContext, azureStorage, null);
        azureSubnetStrategy = AzureSubnetStrategy.getAzureSubnetStrategy(FILL, Collections.singletonList("existingSubnet"),
                ImmutableMap.of("existingSubnet", 100L));
        lenient().when(customVMImageNameProvider.getImageNameFromConnectionString(anyString())).thenCallRealMethod();
        lenient().when(azureUtils.getCustomResourceGroupName(any())).thenReturn("custom-resource-group-name");
        lenient().when(azureUtils.getCustomNetworkId(any())).thenReturn("custom-vnet-id");
        lenient().when(azureAcceleratedNetworkValidator.validate(any(), any())).thenReturn(Map.of(FLAVOR, false));
        lenient().when(azureStorage.getImageStorageName(any(AzureCredentialView.class), any(CloudContext.class), any(CloudStack.class))).thenReturn("test");
        lenient().when(azureStorage.getDiskContainerName(any(CloudContext.class))).thenReturn("testStorageContainer");
    }

    @ParameterizedTest(name = "diskControllerTypes={0}, hyperVGeneration={1}, expected={2}")
    @CsvSource(value = {
            "NVMe,2,NVMe",
            "'SCSI,NVMe',2,SCSI",
            "SCSI,2,",
            "NVMe,1,",
            "'SCSI,NVMe',1,",
            "NVMe,,",
            ",2,"
    })
    void testDiskControllerTypeInStorageProfile(String diskControllerTypes, String hyperVGeneration, String expectedDiskControllerType) {
        Map<String, String> imageTags = new HashMap<>();
        if (hyperVGeneration != null) {
            imageTags.put(HYPER_V_GENERATION_TAG, hyperVGeneration);
        }
        VmTypeMeta.VmTypeMetaBuilder metaBuilder = VmTypeMeta.VmTypeMetaBuilder.builder();
        if (diskControllerTypes != null) {
            metaBuilder.withDiskControllerTypes(diskControllerTypes);
        }
        VmType vmType = VmType.vmTypeWithMeta(FLAVOR, metaBuilder.create(), false);
        lenient().when(platformResources.virtualMachinesNonExtended(azureCredentialView.getCloudCredential(), REGION, null))
                .thenReturn(new CloudVmTypes(Map.of(REGION.value(), Set.of(vmType)), Map.of()));

        String template = build(imageTags);

        if (expectedDiskControllerType == null) {
            assertFalse(template.contains("diskControllerType"));
        } else {
            assertTrue(template.contains("\"diskControllerType\": \"" + expectedDiskControllerType + "\""));
        }
        AzureTestUtils.validateJson(template);
    }

    private String build(Map<String, String> imageTags) {
        List<Volume> volumes = List.of(new Volume("/hadoop/fs1", "HDD", 1, CloudVolumeUsageType.GENERAL));
        InstanceTemplate instanceTemplate = new InstanceTemplate(FLAVOR, "master", 0L, volumes, InstanceStatus.CREATE_REQUESTED,
                new HashMap<>(), 0L, "cb-centos66-amb200-2015-05-25", TemporaryStorage.ATTACHED_VOLUMES, 0L);
        Map<String, Object> params = new HashMap<>();
        params.put(NetworkConstants.SUBNET_ID, "existingSubnet");
        params.put(CloudInstance.ID, 1L);
        CloudInstance instance = new CloudInstance("SOME_ID", instanceTemplate, instanceAuthentication, "existingSubnet", null, params);
        List<SecurityRule> rules = Collections.singletonList(new SecurityRule("0.0.0.0/0",
                new PortDefinition[]{new PortDefinition("22", "22"), new PortDefinition("443", "443")}, "tcp"));
        Security security = new Security(rules, emptyList());
        Group group = Group.builder()
                .withName("master")
                .withType(InstanceGroupType.GATEWAY)
                .withInstances(Collections.singletonList(instance))
                .withSecurity(security)
                .build();
        List<Group> groups = List.of(group);
        Image image = new Image("cb-centos66-amb200-2015-05-25", Map.of(InstanceGroupType.GATEWAY, "GATEWAY", InstanceGroupType.CORE, "CORE"), "redhat6",
                "redhat6", "", "", "default", "default-id", new HashMap<>(), "2019-10-24", 1571884856L, imageTags);
        Map<String, String> parameters = new HashMap<>();
        parameters.put("persistentStorage", "persistentStorageTest");
        parameters.put("attachedStorageOption", "attachedStorageOptionTest");
        CloudStack cloudStack = CloudStack.builder()
                .groups(groups)
                .network(new Network(new Subnet("10.0.0.0/24")))
                .image(image)
                .parameters(parameters)
                .tags(new HashMap<>())
                .template(azureTemplateBuilder.getTemplateString())
                .instanceAuthentication(instanceAuthentication)
                .gatewayUserData("GATEWAY")
                .coreUserData("CORE")
                .build();
        AzureStackView azureStackView = new AzureStackView("mystack", 3, groups, azureStorageView, azureSubnetStrategy, Collections.emptyMap(), null);
        return azureTemplateBuilder.build("testStack", CUSTOM_IMAGE_NAME, azureCredentialView, azureStackView, cloudContext, cloudStack,
                AzureInstanceTemplateOperation.PROVISION, null);
    }
}
