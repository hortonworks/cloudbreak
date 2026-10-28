package com.sequenceiq.cloudbreak.cloud.azure;

import java.util.List;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;

import com.azure.resourcemanager.compute.models.ResourceSkuCapabilities;
import com.sequenceiq.cloudbreak.constant.AzureConstants;
import com.sequenceiq.cloudbreak.util.AzureDiskControllerTypeUtil;
import com.sequenceiq.common.model.Architecture;

public class AzureVmCapabilities {

    private static final String ENCRYPTION_AT_HOST_SUPPORTED = "EncryptionAtHostSupported";

    private static final String ACCELERATED_NETWORKING_ENABLED = "AcceleratedNetworkingEnabled";

    private static final String CPU_ARCHITECTURE_TYPE = "CpuArchitectureType";

    private static final String AZURE_ARM64 = "Arm64";

    private static final String AZURE_X64 = "x64";

    private static final String HYPER_V_GENERATIONS = "HyperVGenerations";

    private static final String DISK_CONTROLLER_TYPES = "DiskControllerTypes";

    private static final String NVME_DISK_SIZE_IN_MIB = "NvmeDiskSizeInMiB";

    private static final String NVME_SIZE_PER_DISK_IN_MIB = "NvmeSizePerDiskInMiB";

    private final String name;

    private boolean encryptionAtHostSupported;

    private boolean acceleratedNetworkingEnabled;

    private Architecture architecture = Architecture.X86_64;

    private String hyperVGenerations;

    private String diskControllerTypes;

    private long nvmeDiskSizeInMiB;

    private long nvmeSizePerDiskInMiB;

    public AzureVmCapabilities(String name, List<ResourceSkuCapabilities> skuCapabilities) {
        this.name = name;
        if (skuCapabilities != null) {
            skuCapabilities.stream()
                    .filter(c -> ENCRYPTION_AT_HOST_SUPPORTED.equalsIgnoreCase(c.name()))
                    .findFirst().ifPresent(resourceSkuCapabilities -> encryptionAtHostSupported = Boolean.parseBoolean(resourceSkuCapabilities.value()));
            skuCapabilities.stream()
                    .filter(c -> ACCELERATED_NETWORKING_ENABLED.equalsIgnoreCase(c.name()))
                    .findFirst().ifPresent(resourceSkuCapabilities -> acceleratedNetworkingEnabled = Boolean.parseBoolean(resourceSkuCapabilities.value()));
            skuCapabilities.stream()
                    .filter(c -> CPU_ARCHITECTURE_TYPE.equalsIgnoreCase(c.name()))
                    .findFirst().ifPresent(resourceSkuCapabilities -> architecture = toArchitecture(resourceSkuCapabilities.value()));
            skuCapabilities.stream()
                    .filter(c -> HYPER_V_GENERATIONS.equalsIgnoreCase(c.name()))
                    .findFirst().ifPresent(c -> hyperVGenerations = c.value());
            skuCapabilities.stream()
                    .filter(c -> DISK_CONTROLLER_TYPES.equalsIgnoreCase(c.name()))
                    .findFirst().ifPresent(c -> diskControllerTypes = c.value());
            skuCapabilities.stream()
                    .filter(c -> NVME_DISK_SIZE_IN_MIB.equalsIgnoreCase(c.name()))
                    .findFirst().ifPresent(c -> nvmeDiskSizeInMiB = toLong(c.value()));
            skuCapabilities.stream()
                    .filter(c -> NVME_SIZE_PER_DISK_IN_MIB.equalsIgnoreCase(c.name()))
                    .findFirst().ifPresent(c -> nvmeSizePerDiskInMiB = toLong(c.value()));
        }
    }

    private static Architecture toArchitecture(String value) {
        if (AZURE_ARM64.equalsIgnoreCase(value)) {
            return Architecture.ARM64;
        } else if (AZURE_X64.equalsIgnoreCase(value)) {
            return Architecture.X86_64;
        }
        return Architecture.X86_64;
    }

    private static long toLong(String value) {
        return NumberUtils.toLong(value == null ? null : value.trim(), 0L);
    }

    public String getName() {
        return name;
    }

    public boolean isEncryptionAtHostSupported() {
        return encryptionAtHostSupported;
    }

    public boolean isAcceleratedNetworkingEnabled() {
        return acceleratedNetworkingEnabled;
    }

    public Architecture getArchitecture() {
        return architecture;
    }

    public String getHyperVGenerations() {
        return hyperVGenerations;
    }

    public boolean isGen1Supported() {
        return hyperVGenerations == null || hyperVGenerations.contains("V1");
    }

    public boolean isGen2Supported() {
        return hyperVGenerations == null || hyperVGenerations.contains("V2");
    }

    public String getDiskControllerTypes() {
        return StringUtils.isBlank(diskControllerTypes) ? AzureConstants.DISK_CONTROLLER_TYPE_SCSI : diskControllerTypes;
    }

    public boolean isScsiSupported() {
        return !AzureDiskControllerTypeUtil.isNvmeOnly(getDiskControllerTypes());
    }

    public long getNvmeDiskSizeInMiB() {
        return nvmeDiskSizeInMiB;
    }

    public long getNvmeSizePerDiskInMiB() {
        return nvmeSizePerDiskInMiB;
    }
}
