package com.sequenceiq.it.cloudbreak.cloud.v4.gcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.StackV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.instancegroup.InstanceGroupV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.instancegroup.template.InstanceTemplateV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.instancegroup.template.volume.VolumeV4Request;
import com.sequenceiq.cloudbreak.cloud.gcp.conf.GcpInstanceTypeHyperDiskConfig;
import com.sequenceiq.cloudbreak.cloud.gcp.conf.GcpInstanceTypeHyperDiskConfig.InstanceFamilyConfig;
import com.sequenceiq.environment.api.v1.environment.model.request.AttachedFreeIpaRequest;
import com.sequenceiq.it.cloudbreak.cloud.v4.AbstractCloudProvider;
import com.sequenceiq.it.cloudbreak.cloud.v4.CommonCloudProperties;
import com.sequenceiq.it.cloudbreak.cloud.v4.FreeIpaProperties;
import com.sequenceiq.it.cloudbreak.cloud.v4.aws.AwsCloudProvider;
import com.sequenceiq.it.cloudbreak.cloud.v4.azure.AzureCloudProvider;
import com.sequenceiq.it.cloudbreak.dto.sdx.SdxTestDto;

class GcpCloudProviderTest {

    private static final String HYPERDISK = "hyperdisk-balanced";

    private final GcpProperties gcpProperties = new GcpProperties();

    private final CommonCloudProperties commonCloudProperties = mock(CommonCloudProperties.class);

    private final GcpCloudProvider underTest = new GcpCloudProvider();

    @BeforeEach
    void setUp() {
        gcpProperties.setMultiaz(false);
        gcpProperties.setFreeipa(new FreeIpaProperties());
        gcpProperties.getInstance().getTypes().setDefault("e2-highmem-8");
        gcpProperties.getInstance().getTypes().setDatalake(new HashMap<>(Map.of("idbroker", "e2-standard-2")));
        gcpProperties.getInstance().setHyperDiskBalanced(HYPERDISK);
        GcpInstanceTypeHyperDiskConfig hyperDiskConfig = new GcpInstanceTypeHyperDiskConfig(
                Map.of("n4", new InstanceFamilyConfig(HYPERDISK, false, false, false, false, true, false, true, 0)), Map.of());
        hyperDiskConfig.init();
        ReflectionTestUtils.setField(underTest, "gcpProperties", gcpProperties);
        ReflectionTestUtils.setField(underTest, "hyperDiskConfig", hyperDiskConfig);
        ReflectionTestUtils.setField(underTest, "commonCloudProperties", commonCloudProperties);
        when(commonCloudProperties.getTags()).thenReturn(Map.of());
    }

    @Test
    void testFreeIpaRequestHasNoInstanceTypeWhenBlank() {
        gcpProperties.getFreeipa().setInstanceType(" ");

        AttachedFreeIpaRequest request = underTest.getAttachedFreeIpaRequest();

        assertThat(request.getInstanceType()).isNull();
    }

    @Test
    void testFreeIpaRequestHasNoInstanceTypeWhenNull() {
        AttachedFreeIpaRequest request = underTest.getAttachedFreeIpaRequest();

        assertThat(request.getInstanceType()).isNull();
    }

    @Test
    void testFreeIpaRequestUsesConfiguredInstanceType() {
        gcpProperties.getFreeipa().setInstanceType("n4-standard-2");

        AttachedFreeIpaRequest request = underTest.getAttachedFreeIpaRequest();

        assertThat(request.getInstanceType()).isEqualTo("n4-standard-2");
    }

    @Test
    void testSdxGetsIdbrokerCustomInstanceGroup() {
        gcpProperties.getInstance().getTypes().getDatalake().put("idbroker", "n4-standard-2");
        SdxTestDto sdx = mock(SdxTestDto.class);

        SdxTestDto result = underTest.sdx(sdx);

        assertThat(result).isSameAs(sdx);
        verify(sdx).withCustomInstanceGroup("idbroker", "n4-standard-2");
    }

    @Test
    void testSdxHasNoCustomGroupWhenIdbrokerTypeIsBlank() {
        gcpProperties.getInstance().getTypes().getDatalake().put("idbroker", "");
        SdxTestDto sdx = mock(SdxTestDto.class);

        underTest.sdx(sdx);

        verify(sdx, never()).withCustomInstanceGroup(any(), any());
    }

    @Test
    void testSdxIsUnchangedOnAws() {
        assertSdxIsUnchanged(new AwsCloudProvider());
    }

    @Test
    void testSdxIsUnchangedOnAzure() {
        assertSdxIsUnchanged(new AzureCloudProvider());
    }

    @Test
    void testHyperdiskOnlyIdbrokerVolumeIsAligned() {
        StackV4Request request = stackRequest("n4-standard-2", "e2-highmem-8");

        underTest.alignIdbrokerVolumeType(request);

        assertThat(volumeTypes(request, "idbroker")).containsExactly(HYPERDISK);
        assertThat(volumeTypes(request, "master")).containsExactly("pd-balanced");
    }

    @Test
    void testPdCapableIdbrokerVolumeIsLeftAlone() {
        StackV4Request request = stackRequest("e2-standard-2", "e2-highmem-8");

        underTest.alignIdbrokerVolumeType(request);

        assertThat(volumeTypes(request, "idbroker")).containsExactly("pd-balanced");
    }

    @Test
    void testMasterOnHyperdiskFamilyIsNotTouched() {
        StackV4Request request = stackRequest("e2-standard-2", "n4-highmem-8");

        underTest.alignIdbrokerVolumeType(request);

        assertThat(volumeTypes(request, "master")).containsExactly("pd-balanced");
    }

    private void assertSdxIsUnchanged(AbstractCloudProvider provider) {
        ReflectionTestUtils.setField(provider, "commonCloudProperties", commonCloudProperties);
        SdxTestDto sdx = mock(SdxTestDto.class);

        SdxTestDto result = provider.sdx(sdx);

        assertThat(result).isSameAs(sdx);
        verify(sdx, never()).withCustomInstanceGroup(any(), any());
    }

    private static StackV4Request stackRequest(String idbrokerType, String masterType) {
        StackV4Request request = new StackV4Request();
        request.setInstanceGroups(List.of(group("master", masterType), group("idbroker", idbrokerType)));
        return request;
    }

    private static InstanceGroupV4Request group(String name, String instanceType) {
        VolumeV4Request volume = new VolumeV4Request();
        volume.setType("pd-balanced");
        volume.setSize(100);
        volume.setCount(1);
        InstanceTemplateV4Request template = new InstanceTemplateV4Request();
        template.setInstanceType(instanceType);
        template.setAttachedVolumes(Set.of(volume));
        InstanceGroupV4Request group = new InstanceGroupV4Request();
        group.setName(name);
        group.setTemplate(template);
        return group;
    }

    private static List<String> volumeTypes(StackV4Request request, String groupName) {
        return request.getInstanceGroups().stream()
                .filter(group -> groupName.equals(group.getName()))
                .flatMap(group -> group.getTemplate().getAttachedVolumes().stream())
                .map(VolumeV4Request::getType)
                .toList();
    }
}
