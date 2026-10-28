package com.sequenceiq.cloudbreak.service.verticalscale;

import static com.sequenceiq.cloudbreak.cloud.model.VmType.vmTypeWithMeta;
import static com.sequenceiq.cloudbreak.cloud.model.instance.AzureInstanceTemplate.ENCRYPTION_AT_HOST_ENABLED;
import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.cloud.model.CloudVmTypes;
import com.sequenceiq.cloudbreak.cloud.model.VmType;
import com.sequenceiq.cloudbreak.cloud.model.VmTypeMeta;
import com.sequenceiq.cloudbreak.cloud.model.VolumeParameterConfig;
import com.sequenceiq.cloudbreak.cloud.model.VolumeParameterType;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.mappable.CloudPlatform;
import com.sequenceiq.cloudbreak.filter.MinimalHardwareFilter;
import com.sequenceiq.common.api.type.CdpResourceType;
import com.sequenceiq.common.model.Architecture;

@ExtendWith(MockitoExtension.class)
public class VerticalScaleInstanceProviderTest {

    private static final String INSTANCE_TYPE_M5_XLARGE = "m5.xlarge";

    private static final String INSTANCE_TYPE_M5_2XLARGE = "m5.2xlarge";

    private static final String AVAILABILITY_ZONE_1 = "availabilityZone1";

    private static final String AVAILABILITY_ZONE_2 = "availabilityZone2";

    @Mock
    private MinimalHardwareFilter minimalHardwareFilter;

    @InjectMocks
    private VerticalScaleInstanceProvider underTest;

    @Test
    public void testRequestWhenWeAreRequestedSmallerMemoryInstancesShouldDropBadRequest() {
        String instanceTypeNameInStack = "m3.xlarge";
        String instanceTypeNameInRequest = "m2.xlarge";
        Optional<VmType> current = vmTypeOptional(
                instanceTypeNameInStack,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1)
        );
        Optional<VmType> requested = vmTypeOptional(
                instanceTypeNameInRequest,
                0,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1)
        );

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(false);
        when(minimalHardwareFilter.minMemory()).thenReturn(16);

        BadRequestException badRequestException = assertThrows(BadRequestException.class, () -> {
            underTest.validateInstanceTypeForVerticalScaling("AWS", List.of(current), List.of(requested),
                    null, Map.of());
        });

        assertEquals("The requested instancetype m2.xlarge has less Memory than the minimum 16 GB.",
                badRequestException.getMessage());
    }

    @Test
    public void testRequestWhenWeAreRequestedAHostEncryptionNotSupportedVmOnAHostEncryptedVMShouldDropBadRequest() {
        String instanceTypeNameInStack = "m3.xlarge";
        String instanceTypeNameInRequest = "m2.xlarge";
        Optional<VmType> current = vmTypeOptional(
                instanceTypeNameInStack,
                16,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                false,
                true,
                List.of()
        );
        Optional<VmType> requested = vmTypeOptional(
                instanceTypeNameInRequest,
                32,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                false,
                false,
                List.of()
        );

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        BadRequestException badRequestException = assertThrows(BadRequestException.class, () -> {
            underTest.validateInstanceTypeForVerticalScaling("AWS", List.of(current), List.of(requested),
                    Set.of(), Map.of(ENCRYPTION_AT_HOST_ENABLED, true));
        });

        assertEquals("Unable to resize since changing from host encrypted m3.xlarge instance type " +
                        "to m2.xlarge instance type which does not support host encryption.",
                badRequestException.getMessage());
    }

    @Test
    public void testRequestWhenWeAreRequestedDifferentArchitectureInstancesShouldDropBadRequest() {
        String instanceTypeNameInStack = "m3.xlarge";
        String instanceTypeNameInRequest = "r7gd.2xlarge";
        Optional<VmType> current = vmTypeOptional(
                instanceTypeNameInStack,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1)
        );
        Optional<VmType> requested = vmTypeOptional(
                instanceTypeNameInRequest,
                1,
                0,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1)
        );
        requested.get().getMetaData().getProperties().put(VmTypeMeta.ARCHITECTURE, Architecture.ARM64);

        BadRequestException badRequestException = assertThrows(BadRequestException.class, () -> {
            underTest.validateInstanceTypeForVerticalScaling("AWS", List.of(current), List.of(requested), null, Map.of());
        });

        assertEquals("Unable to resize since changing CPU architecture is not supported.",
                badRequestException.getMessage());
    }

    @Test
    public void testRequestWhenCurrentAndRequestedShareTheSameArchitectureShouldNotThrow() {
        String instanceTypeNameInStack = "Standard_D8ps_v5";
        String instanceTypeNameInRequest = "Standard_E4pds_v5";
        Optional<VmType> current = vmTypeOptional(
                instanceTypeNameInStack,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1)
        );
        current.get().getMetaData().getProperties().put(VmTypeMeta.ARCHITECTURE, Architecture.ARM64);
        Optional<VmType> requested = vmTypeOptional(
                instanceTypeNameInRequest,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1)
        );
        requested.get().getMetaData().getProperties().put(VmTypeMeta.ARCHITECTURE, Architecture.ARM64);

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validateInstanceTypeForVerticalScaling("AZURE", List.of(current), List.of(requested), null, Map.of()));
    }

    @Test
    public void testRequestWhenWeAreRequestedSmallerCpuInstancesShouldDropBadRequest() {
        String instanceTypeNameInStack = "m3.xlarge";
        String instanceTypeNameInRequest = "m2.xlarge";
        Optional<VmType> current = vmTypeOptional(
                instanceTypeNameInStack,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1)
        );
        Optional<VmType> requested = vmTypeOptional(
                instanceTypeNameInRequest,
                1,
                0,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1)
        );

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(false);
        when(minimalHardwareFilter.minCpu()).thenReturn(4);

        BadRequestException badRequestException = assertThrows(BadRequestException.class, () -> {
            underTest.validateInstanceTypeForVerticalScaling("AWS", List.of(current), List.of(requested), null, Map.of());
        });

        assertEquals("The requested instancetype m2.xlarge has less Cpu than the minimum 4 core.",
                badRequestException.getMessage());
    }

    @Test
    public void testRequestWhenWeAreRequestedInstanceWithLessEphemeralShouldDropBadRequest() {
        String instanceTypeNameInStack = "m3.xlarge";
        String instanceTypeNameInRequest = "m2.xlarge";
        Optional<VmType> current = vmTypeOptional(
                instanceTypeNameInStack,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1)
        );
        Optional<VmType> requested = vmTypeOptional(
                instanceTypeNameInRequest,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 0, 0, 0, 0)
        );

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        BadRequestException badRequestException = assertThrows(BadRequestException.class, () -> {
            underTest.validateInstanceTypeForVerticalScaling("AWS", List.of(current), List.of(requested), null, Map.of());
        });

        assertEquals("The current instancetype m3.xlarge has more Ephemeral Disk than the requested m2.xlarge.",
                badRequestException.getMessage());
    }

    @Test
    public void testRequestWhenWeAreRequestedInstanceWithLessAutoAttachedShouldDropBadRequest() {
        String instanceTypeNameInStack = "m3.xlarge";
        String instanceTypeNameInRequest = "m2.xlarge";
        Optional<VmType> current = vmTypeOptional(
                instanceTypeNameInStack,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1)
        );
        Optional<VmType> requested = vmTypeOptional(
                instanceTypeNameInRequest,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 0, 0, 0, 0),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1)
        );

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        BadRequestException badRequestException = assertThrows(BadRequestException.class, () -> {
            underTest.validateInstanceTypeForVerticalScaling("AWS", List.of(current), List.of(requested), null, Map.of());
        });

        assertEquals("The current instancetype m3.xlarge has more Auto Attached Disk than the requested m2.xlarge.",
                badRequestException.getMessage());
    }

    @Test
    public void testRequestWhenWeAreRequestedInstanceWithResourceDiskButTheInstanceHasNoAttachedDisk() {
        String instanceTypeNameInStack = "Standard_D6S_v5";
        String instanceTypeNameInRequest = "Standard_D64_v5";
        Optional<VmType> current = vmTypeOptional(
                instanceTypeNameInStack,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                false,
                false,
                List.of()
        );
        Optional<VmType> requested = vmTypeOptional(
                instanceTypeNameInRequest,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                true,
                false,
                List.of()
        );

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        BadRequestException badRequestException = assertThrows(BadRequestException.class, () -> {
            underTest.validateInstanceTypeForVerticalScaling("AWS", List.of(current), List.of(requested), null, Map.of());
        });

        assertEquals("Unable to resize since changing from resource disk to non-resource disk VM size and " +
                        "vice-versa is not allowed. Please refer to https://aka.ms/AAah4sj for more details.",
                badRequestException.getMessage());
    }

    @Test
    public void testRequestWhenRequestedMultiAzInstanceWithWrongAvailabilityZones() {
        String instanceTypeNameInStack = "Standard_D6S_v5";
        String instanceTypeNameInRequest = "Standard_D64_v5";
        Optional<VmType> current = vmTypeOptional(
                instanceTypeNameInStack,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                true,
                false,
                List.of("2", "3")
        );
        Optional<VmType> requested = vmTypeOptional(
                instanceTypeNameInRequest,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                true,
                false,
                List.of("1", "2")
        );

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        BadRequestException badRequestException = assertThrows(BadRequestException.class, () -> {
            underTest.validateInstanceTypeForVerticalScaling("AWS", List.of(current), List.of(requested), Set.of("2", "3"), Map.of());
        });

        assertEquals("Stack is MultiAz enabled but requested instance type is not supported in existing " +
                "Availability Zones for Instance Group. Supported Availability Zones for Instance type Standard_D64_v5 : 1,2. " +
                "Existing Availability Zones for Instance Group : 2,3", badRequestException.getMessage());
    }

    @Test
    public void testRequestWhenRequestedInstanceIsValid() {
        String instanceTypeNameInStack = "Standard_D6S_v5";
        String instanceTypeNameInRequest = "Standard_D64_v5";
        Optional<VmType> current = vmTypeOptional(
                instanceTypeNameInStack,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                true,
                false,
                List.of("1", "2")
        );
        Optional<VmType> requested = vmTypeOptional(
                instanceTypeNameInRequest,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                true,
                false,
                List.of("1", "2")
        );

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validateInstanceTypeForVerticalScaling("AWS", List.of(current), List.of(requested),
                Set.of("1", "2"), Map.of()));
    }

    @Test
    public void testRequestWhenRequestedInstanceIsValidButTheInstanceUsingHyperdiskAndTheRequestDoesNotSupportHyperdisk() {
        String instanceTypeNameInStack = "Standard_D6S_v5";
        String instanceTypeNameInRequest = "Standard_D64_v5";
        Optional<VmType> current = vmTypeOptional(
                instanceTypeNameInStack,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                true,
                false,
                List.of("1", "2")
        );
        current.get().getMetaData().setHyperdiskBalancedConfig(
                new VolumeParameterConfig(VolumeParameterType.HYPERDISK_BALANCED, 1, 1, 1, 1));
        Optional<VmType> requested = vmTypeOptional(
                instanceTypeNameInRequest,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                true,
                false,
                List.of("1", "2")
        );

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        BadRequestException badRequestException = assertThrows(BadRequestException.class, () -> {
            underTest.validateInstanceTypeForVerticalScaling("GCP", List.of(current), List.of(requested), Set.of("1", "2"), Map.of());
        });
        assertEquals("The requested instancetype does not support Hyperdisk as attached disk " +
                "but the current instancetype is using Hyperdisk. " +
                "In Google Cloud, you cannot \"switch\" a disk type from Hyperdisk (like Hyperdisk Balanced or Extreme) " +
                "to a non-Hyperdisk type (like pd-standard or pd-balanced) by simply changing a setting.", badRequestException.getMessage());
    }

    @Test
    void listInstanceTypesTestWhenNoCloudVmResponses() {
        CloudVmTypes allVmTypes = new CloudVmTypes(Map.of(), Map.of());

        CloudVmTypes result = underTest.listInstanceTypes(CloudPlatform.GCP.name(), AVAILABILITY_ZONE_1, INSTANCE_TYPE_M5_XLARGE, allVmTypes);

        assertThat(result).isNotNull();
        assertThat(result.getCloudVmResponses()).isEqualTo(Map.of());
        assertThat(result.getDefaultCloudVmResponses()).isEqualTo(Map.of());
    }

    @ParameterizedTest(name = "availabilityZone=\"{0}\"")
    @ValueSource(strings = {"", " "})
    @NullSource
    void listInstanceTypesTestWhenSuitableInstancesAndUnspecifiedAvailabilityZone(String availabilityZone) {
        VmType current = vmType(
                INSTANCE_TYPE_M5_XLARGE,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                false,
                false,
                List.of()
        );

        CloudVmTypes allVmTypes = new CloudVmTypes(Map.ofEntries(entry(AVAILABILITY_ZONE_1, Set.of(current))),
                Map.ofEntries(entry(AVAILABILITY_ZONE_1, current)));

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        CloudVmTypes result = underTest.listInstanceTypes("AWS", availabilityZone, INSTANCE_TYPE_M5_XLARGE, allVmTypes);

        verifySuitableInstances(result);
    }

    private void verifySuitableInstances(CloudVmTypes result) {
        assertThat(result).isNotNull();

        Map<String, Set<VmType>> cloudVmResponses = result.getCloudVmResponses();
        assertThat(cloudVmResponses).isNotNull();
        assertThat(cloudVmResponses).hasSize(1);
        Set<VmType> vmTypes = cloudVmResponses.get(AVAILABILITY_ZONE_1);
        assertThat(vmTypes).isNotNull();
        assertThat(vmTypes).hasSize(1);
        VmType vmType = vmTypes.iterator().next();
        assertThat(vmType.getValue()).isEqualTo(INSTANCE_TYPE_M5_XLARGE);

        Map<String, VmType> defaultCloudVmResponses = result.getDefaultCloudVmResponses();
        assertThat(defaultCloudVmResponses).isNotNull();
        assertThat(defaultCloudVmResponses).hasSize(1);
        VmType vmTypeDefault = defaultCloudVmResponses.get(AVAILABILITY_ZONE_1);
        assertThat(vmTypeDefault.getValue()).isEqualTo(INSTANCE_TYPE_M5_XLARGE);
    }

    @Test
    void listInstanceTypesTestWhenInvalidAvailabilityZone() {
        VmType current = vmType(
                INSTANCE_TYPE_M5_XLARGE,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                false,
                false,
                List.of()
        );

        CloudVmTypes allVmTypes = new CloudVmTypes(Map.ofEntries(entry(AVAILABILITY_ZONE_1, Set.of(current))),
                Map.ofEntries(entry(AVAILABILITY_ZONE_1, current)));

        CloudVmTypes result = underTest.listInstanceTypes("AWS", AVAILABILITY_ZONE_2, INSTANCE_TYPE_M5_XLARGE, allVmTypes);

        assertThat(result).isNotNull();
        assertThat(result.getCloudVmResponses()).isEqualTo(Map.of(AVAILABILITY_ZONE_2, Set.of()));
        assertThat(result.getDefaultCloudVmResponses()).isEqualTo(Map.of());
    }

    @Test
    void listInstanceTypesTestWhenInvalidCurrentInstanceType() {
        VmType current = vmType(
                INSTANCE_TYPE_M5_XLARGE,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                false,
                false,
                List.of()
        );

        CloudVmTypes allVmTypes = new CloudVmTypes(Map.ofEntries(entry(AVAILABILITY_ZONE_1, Set.of(current))),
                Map.ofEntries(entry(AVAILABILITY_ZONE_1, current)));

        CloudVmTypes result = underTest.listInstanceTypes("AWS", AVAILABILITY_ZONE_1, INSTANCE_TYPE_M5_2XLARGE, allVmTypes);

        assertThat(result).isNotNull();
        assertThat(result.getCloudVmResponses()).isEqualTo(Map.of(AVAILABILITY_ZONE_1, Set.of()));
        assertThat(result.getDefaultCloudVmResponses()).isEqualTo(Map.of());
    }

    @Test
    void listInstanceTypesTestWhenNoSuitableInstances() {
        VmType current = vmType(
                INSTANCE_TYPE_M5_XLARGE,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                false,
                false,
                List.of()
        );

        CloudVmTypes allVmTypes = new CloudVmTypes(Map.ofEntries(entry(AVAILABILITY_ZONE_1, Set.of(current))),
                Map.ofEntries(entry(AVAILABILITY_ZONE_1, current)));

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(false);
        when(minimalHardwareFilter.minCpu()).thenReturn(4);

        CloudVmTypes result = underTest.listInstanceTypes("AWS", AVAILABILITY_ZONE_1, INSTANCE_TYPE_M5_XLARGE, allVmTypes);

        assertThat(result).isNotNull();
        assertThat(result.getCloudVmResponses()).isEqualTo(Map.of(AVAILABILITY_ZONE_1, Set.of()));
        assertThat(result.getDefaultCloudVmResponses()).isEqualTo(Map.of());
    }

    @Test
    void listInstanceTypesTestWhenSuitableInstancesAndGivenAvailabilityZone() {
        VmType current = vmType(
                INSTANCE_TYPE_M5_XLARGE,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                false,
                false,
                List.of()
        );

        CloudVmTypes allVmTypes = new CloudVmTypes(Map.ofEntries(entry(AVAILABILITY_ZONE_1, Set.of(current))),
                Map.ofEntries(entry(AVAILABILITY_ZONE_1, current)));

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        CloudVmTypes result = underTest.listInstanceTypes("AWS", AVAILABILITY_ZONE_1, INSTANCE_TYPE_M5_XLARGE, allVmTypes);

        verifySuitableInstances(result);
    }

    @Test
    public void testValidateInstanceTypeWithMultipleCurrentAndRequestedTypesSuccess() {
        Optional<VmType> current1 = vmTypeOptional(INSTANCE_TYPE_M5_XLARGE, 16, 4, null, null);
        Optional<VmType> current2 = vmTypeOptional("m5d.xlarge", 16, 4, null, null);
        Optional<VmType> requested1 = vmTypeOptional(INSTANCE_TYPE_M5_2XLARGE, 32, 8, null, null);
        Optional<VmType> requested2 = vmTypeOptional("m5d.2xlarge", 32, 8, null, null);

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validateInstanceTypeForVerticalScaling("AWS",
                List.of(current1, current2), List.of(requested1, requested2), null, Map.of()));
    }

    @Test
    public void testValidateInstanceTypeWithMultipleCurrentAndRequestedTypesFailure() {
        Optional<VmType> current = vmTypeOptional("m3.xlarge", 16, 4, null, null);
        Optional<VmType> requested = vmTypeOptional(INSTANCE_TYPE_M5_XLARGE, 16, 4, null, null);

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        Optional<VmType> currentWithEphemeral = vmTypeOptional("m3.xlarge", 16, 4, null,
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 2, 2, 2, 2));
        Optional<VmType> requestedWithLessEphemeral = vmTypeOptional(INSTANCE_TYPE_M5_XLARGE, 16, 4, null,
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1));

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        BadRequestException badRequestException = assertThrows(BadRequestException.class, () -> {
            underTest.validateInstanceTypeForVerticalScaling("AWS",
                    List.of(currentWithEphemeral, current), List.of(requested, requestedWithLessEphemeral), null, Map.of());
        });

        assertEquals("The current instancetype m3.xlarge has more Ephemeral Disk than the requested m5.xlarge.",
                badRequestException.getMessage());
    }

    @Test
    public void testValidateInstanceTypeWithMixedResourceDiskCurrentTypesOnAzureShouldDropBadRequest() {
        Optional<VmType> currentWithoutResourceDisk = vmTypeOptional("Standard_D4as_v5", 16, 4, null, null, false, false, List.of());
        Optional<VmType> currentWithResourceDisk = vmTypeOptional("Standard_D4s_v3", 16, 4, null, null, true, false, List.of());
        Optional<VmType> requestedWithResourceDisk = vmTypeOptional("Standard_D8s_v3", 32, 8, null, null, true, false, List.of());

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        BadRequestException badRequestException = assertThrows(BadRequestException.class, () ->
                underTest.validateInstanceTypeForVerticalScaling("AZURE",
                        List.of(currentWithResourceDisk, currentWithoutResourceDisk), List.of(requestedWithResourceDisk), null, Map.of()));

        assertEquals("Unable to resize since changing from resource disk to non-resource disk VM size and " +
                        "vice-versa is not allowed. Please refer to https://aka.ms/AAah4sj for more details.",
                badRequestException.getMessage());
    }

    @Test
    void listInstanceTypesTestDeprecatedVmTypesArePropagated() {
        VmType regular = vmType(
                INSTANCE_TYPE_M5_2XLARGE,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                false,
                false,
                List.of()
        );
        VmType deprecated = vmType(
                INSTANCE_TYPE_M5_XLARGE,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                false,
                false,
                List.of()
        );

        CloudVmTypes allVmTypes = new CloudVmTypes(
                Map.ofEntries(entry(AVAILABILITY_ZONE_1, Set.of(regular, deprecated))),
                Map.ofEntries(entry(AVAILABILITY_ZONE_1, Set.of(deprecated))),
                Map.ofEntries(entry(AVAILABILITY_ZONE_1, regular))
        );

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        CloudVmTypes result = underTest.listInstanceTypes("AWS", AVAILABILITY_ZONE_1, INSTANCE_TYPE_M5_XLARGE, allVmTypes);

        assertThat(result.getCloudVmResponses().get(AVAILABILITY_ZONE_1)).containsExactlyInAnyOrder(regular, deprecated);
        assertThat(result.getDeprecatedCloudVmResponses().get(AVAILABILITY_ZONE_1)).containsExactly(deprecated);
    }

    @Test
    void listInstanceTypesTestDeprecatedVmTypesExcludedWhenFilteredOut() {
        // current has autoAttached max=2; a deprecated candidate with max=1 fails validation (current > requested)
        VmType current = vmType(
                INSTANCE_TYPE_M5_XLARGE,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 2, 2, 2, 2),
                null,
                false,
                false,
                List.of()
        );
        VmType regular = vmType(
                INSTANCE_TYPE_M5_2XLARGE,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 2, 2, 2, 2),
                null,
                false,
                false,
                List.of()
        );
        VmType deprecated = vmType(
                "Standard_F4s",
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                null,
                false,
                false,
                List.of()
        );

        CloudVmTypes allVmTypes = new CloudVmTypes(
                Map.ofEntries(entry(AVAILABILITY_ZONE_1, Set.of(current, regular, deprecated))),
                Map.ofEntries(entry(AVAILABILITY_ZONE_1, Set.of(deprecated))),
                Map.ofEntries(entry(AVAILABILITY_ZONE_1, current))
        );

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        CloudVmTypes result = underTest.listInstanceTypes("AWS", AVAILABILITY_ZONE_1, INSTANCE_TYPE_M5_XLARGE, allVmTypes);

        assertThat(result.getCloudVmResponses().get(AVAILABILITY_ZONE_1)).containsExactlyInAnyOrder(current, regular);
        assertThat(result.getDeprecatedCloudVmResponses().get(AVAILABILITY_ZONE_1)).isEmpty();
    }

    @Test
    void listInstanceTypesTestWithMultipleCurrentInstanceTypes() {
        VmType current1 = vmType(
                INSTANCE_TYPE_M5_XLARGE,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                false,
                false,
                List.of()
        );
        VmType current2 = vmType(
                INSTANCE_TYPE_M5_2XLARGE,
                1,
                1,
                new VolumeParameterConfig(VolumeParameterType.AUTO_ATTACHED, 1, 1, 1, 1),
                new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1),
                false,
                false,
                List.of()
        );

        CloudVmTypes allVmTypes = new CloudVmTypes(Map.ofEntries(entry(AVAILABILITY_ZONE_1, Set.of(current1, current2))),
                Map.ofEntries(entry(AVAILABILITY_ZONE_1, current1)));

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        CloudVmTypes result = underTest.listInstanceTypes("AWS", AVAILABILITY_ZONE_1,
                List.of(INSTANCE_TYPE_M5_XLARGE, INSTANCE_TYPE_M5_2XLARGE), allVmTypes, null,
                com.sequenceiq.common.api.type.CdpResourceType.DEFAULT);

        assertThat(result).isNotNull();
        assertThat(result.getCloudVmResponses().get(AVAILABILITY_ZONE_1)).containsExactlyInAnyOrder(current1, current2);
    }

    private Optional<VmType> vmTypeOptional(String name, int memory, int cpu, VolumeParameterConfig autoAttached, VolumeParameterConfig ephemeral) {
        return Optional.of(vmType(name, memory, cpu, autoAttached, ephemeral, false, false, List.of()));
    }

    private Optional<VmType> vmTypeOptional(String name, int memory, int cpu, VolumeParameterConfig autoAttached,
            VolumeParameterConfig ephemeral, boolean resourceDisk, boolean hostEncryptionSupported, List<String> availabilityZones) {
        return Optional.of(vmType(name, memory, cpu, autoAttached, ephemeral, resourceDisk, hostEncryptionSupported, availabilityZones));
    }

    private VmType vmType(String name, int memory, int cpu, VolumeParameterConfig autoAttached, VolumeParameterConfig ephemeral,
            boolean resourceDisk, boolean hostEncryptionSupported, List<String> availabilityZones) {
        return vmTypeWithMeta(name,
                VmTypeMeta.VmTypeMetaBuilder.builder()
                        .withAutoAttachedConfig(autoAttached)
                        .withCpuAndMemory(cpu, memory)
                        .withEphemeralConfig(ephemeral)
                        .withResourceDiskAttached(resourceDisk)
                        .withAvailabilityZones(availabilityZones)
                        .withHostEncryptionSupport(hostEncryptionSupported)
                        .withArchitecture(Architecture.X86_64)
                        .create(),
                false);
    }

    @Test
    public void testAwsScalingSkipsGenerationCheck() {
        Optional<VmType> current = vmTypeOptional("m6i.xlarge", 16, 4, null, null);
        Optional<VmType> requested = vmTypeOptional(INSTANCE_TYPE_M5_XLARGE, 16, 4, null, null);

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        assertDoesNotThrow(() ->
                underTest.validateInstanceTypeForVerticalScaling(
                        CloudPlatform.AWS.name(), List.of(current), List.of(requested), null, Map.of()));
    }

    @Test
    void findVerticalScaleIncompatibilityTestWhenCompatible() {
        Optional<VmType> current = vmTypeOptional(INSTANCE_TYPE_M5_XLARGE, 16, 4, null, null);
        Optional<VmType> requested = vmTypeOptional(INSTANCE_TYPE_M5_2XLARGE, 32, 8, null, null);

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        Optional<String> result = underTest.findVerticalScaleIncompatibility("AWS", List.of(current), requested, null, Map.of(), CdpResourceType.DEFAULT);

        assertThat(result).isEmpty();
    }

    @Test
    void findVerticalScaleIncompatibilityTestWhenLessEphemeral() {
        Optional<VmType> current = vmTypeOptional(INSTANCE_TYPE_M5_XLARGE, 16, 4, null, new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 2, 2, 2, 2));
        Optional<VmType> requested = vmTypeOptional(INSTANCE_TYPE_M5_2XLARGE, 32, 8, null, new VolumeParameterConfig(VolumeParameterType.EPHEMERAL, 1, 1, 1, 1));

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        Optional<String> result = underTest.findVerticalScaleIncompatibility("AWS", List.of(current), requested, null, Map.of(), CdpResourceType.DEFAULT);

        assertThat(result).hasValue("The current instancetype m5.xlarge has more Ephemeral Disk than the requested m5.2xlarge.");
    }

    @Test
    void findVerticalScaleIncompatibilityTestWhenNotInEveryAvailabilityZone() {
        Optional<VmType> current = vmTypeOptional(INSTANCE_TYPE_M5_XLARGE, 16, 4, null, null, false, false,
                List.of(AVAILABILITY_ZONE_1, AVAILABILITY_ZONE_2));
        Optional<VmType> requested = vmTypeOptional(INSTANCE_TYPE_M5_2XLARGE, 32, 8, null, null, false, false, List.of(AVAILABILITY_ZONE_1));

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        Optional<String> result = underTest.findVerticalScaleIncompatibility("AWS", List.of(current), requested,
                Set.of(AVAILABILITY_ZONE_1, AVAILABILITY_ZONE_2), Map.of(), CdpResourceType.DEFAULT);

        assertThat(result).hasValueSatisfying(reason -> assertThat(reason).startsWith("Stack is MultiAz enabled but requested instance type is not supported"));
    }

    @Test
    void findVerticalScaleIncompatibilityTestWhenRequestedDoesNotExist() {
        Optional<VmType> current = vmTypeOptional(INSTANCE_TYPE_M5_XLARGE, 16, 4, null, null);

        Optional<String> result = underTest.findVerticalScaleIncompatibility("AWS", List.of(current), Optional.empty(), null, Map.of(),
                CdpResourceType.DEFAULT);

        assertThat(result).hasValue("The requested instancetype does not exist on provider side.");
    }

    @Test
    public void testGcpScalingSkipsGenerationCheck() {
        Optional<VmType> current = vmTypeOptional("n2-standard-8", 32, 8, null, null);
        Optional<VmType> requested = vmTypeOptional("n1-standard-8", 32, 8, null, null);

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        assertDoesNotThrow(() ->
                underTest.validateInstanceTypeForVerticalScaling(
                        CloudPlatform.GCP.name(), List.of(current), List.of(requested), null, Map.of()));
    }

    @Test
    public void testAzureScalingFromScsiToNvmeOnlyInstanceTypeShouldDropBadRequest() {
        Optional<VmType> current = vmTypeWithDiskControllerTypes("Standard_D8ds_v5", "SCSI");
        Optional<VmType> requested = vmTypeWithDiskControllerTypes("Standard_D8ds_v6", "NVMe");

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        BadRequestException badRequestException = assertThrows(BadRequestException.class, () ->
                underTest.validateInstanceTypeForVerticalScaling(
                        CloudPlatform.AZURE.name(), List.of(current), List.of(requested), null, Map.of()));

        assertEquals("Unable to resize since changing between an instance type that supports the SCSI disk controller and an NVMe-only instance type "
                + "is not supported. Current instance type Standard_D8ds_v5 supports SCSI, requested instance type Standard_D8ds_v6 supports NVMe.",
                badRequestException.getMessage());
    }

    @Test
    public void testAzureScalingFromNvmeOnlyToScsiInstanceTypeShouldDropBadRequest() {
        Optional<VmType> current = vmTypeWithDiskControllerTypes("Standard_D8ds_v6", "NVMe");
        Optional<VmType> requested = vmTypeWithDiskControllerTypes("Standard_D8ds_v5", "SCSI");

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        assertThrows(BadRequestException.class, () ->
                underTest.validateInstanceTypeForVerticalScaling(
                        CloudPlatform.AZURE.name(), List.of(current), List.of(requested), null, Map.of()));
    }

    @Test
    public void testAzureScalingBetweenNvmeOnlyInstanceTypes() {
        Optional<VmType> current = vmTypeWithDiskControllerTypes("Standard_D8ds_v6", "NVMe");
        Optional<VmType> requested = vmTypeWithDiskControllerTypes("Standard_D16ds_v6", "NVMe");

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        assertDoesNotThrow(() ->
                underTest.validateInstanceTypeForVerticalScaling(
                        CloudPlatform.AZURE.name(), List.of(current), List.of(requested), null, Map.of()));
    }

    @Test
    public void testAzureScalingFromScsiToScsiAndNvmeInstanceType() {
        Optional<VmType> current = vmTypeWithDiskControllerTypes("Standard_D8ds_v5", "SCSI");
        Optional<VmType> requested = vmTypeWithDiskControllerTypes("Standard_E8ds_v5", "SCSI,NVMe");

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        assertDoesNotThrow(() ->
                underTest.validateInstanceTypeForVerticalScaling(
                        CloudPlatform.AZURE.name(), List.of(current), List.of(requested), null, Map.of()));
    }

    @Test
    public void testAzureScalingWhenDiskControllerTypesUnknown() {
        Optional<VmType> current = vmTypeWithDiskControllerTypes("Standard_D8ds_v5", null);
        Optional<VmType> requested = vmTypeWithDiskControllerTypes("Standard_D8ds_v6", "NVMe");

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        assertDoesNotThrow(() ->
                underTest.validateInstanceTypeForVerticalScaling(
                        CloudPlatform.AZURE.name(), List.of(current), List.of(requested), null, Map.of()));
    }

    @Test
    public void testAzureScalingFromBlankDiskControllerTypesToNvmeOnlyInstanceTypeShouldDropBadRequest() {
        Optional<VmType> current = vmTypeWithDiskControllerTypes("Standard_D8ds_v5", " ");
        Optional<VmType> requested = vmTypeWithDiskControllerTypes("Standard_D8ds_v6", "NVMe");

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        assertThrows(BadRequestException.class, () ->
                underTest.validateInstanceTypeForVerticalScaling(
                        CloudPlatform.AZURE.name(), List.of(current), List.of(requested), null, Map.of()));
    }

    @Test
    public void testAzureScalingFromBlankToScsiDiskControllerTypesShouldNotThrow() {
        Optional<VmType> current = vmTypeWithDiskControllerTypes("Standard_D8ds_v5", " ");
        Optional<VmType> requested = vmTypeWithDiskControllerTypes("Standard_E8ds_v5", "SCSI");

        when(minimalHardwareFilter.suitableAsMinimumHardwareForCpu(any(), any())).thenReturn(true);
        when(minimalHardwareFilter.suitableAsMinimumHardwareForMemory(any(), any())).thenReturn(true);

        assertDoesNotThrow(() ->
                underTest.validateInstanceTypeForVerticalScaling(
                        CloudPlatform.AZURE.name(), List.of(current), List.of(requested), null, Map.of()));
    }

    private Optional<VmType> vmTypeWithDiskControllerTypes(String name, String diskControllerTypes) {
        return Optional.of(vmTypeWithMeta(name,
                VmTypeMeta.VmTypeMetaBuilder.builder()
                        .withCpuAndMemory(8, 32)
                        .withArchitecture(Architecture.X86_64)
                        .withDiskControllerTypes(diskControllerTypes)
                        .create(),
                false));
    }

}