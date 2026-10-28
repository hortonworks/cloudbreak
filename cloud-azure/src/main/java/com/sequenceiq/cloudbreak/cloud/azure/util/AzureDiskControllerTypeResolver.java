package com.sequenceiq.cloudbreak.cloud.azure.util;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.azure.resourcemanager.compute.models.DiskControllerTypes;
import com.azure.resourcemanager.compute.models.StorageProfile;
import com.azure.resourcemanager.compute.models.VirtualMachine;
import com.sequenceiq.cloudbreak.constant.AzureConstants;
import com.sequenceiq.cloudbreak.util.AzureDiskControllerTypeUtil;

@Component
public class AzureDiskControllerTypeResolver {

    public boolean isNvmeOnly(Optional<String> diskControllerTypes) {
        return diskControllerTypes.map(AzureDiskControllerTypeUtil::isNvmeOnly).orElse(false);
    }

    public Optional<String> resolveForTemplate(Optional<String> diskControllerTypes, boolean gen2Image) {
        if (!gen2Image || diskControllerTypes.isEmpty()) {
            return Optional.empty();
        }
        if (isNvmeOnly(diskControllerTypes)) {
            return Optional.of(DiskControllerTypes.NVME.toString());
        }
        if (diskControllerTypes.get().contains(DiskControllerTypes.NVME.toString())) {
            return Optional.of(DiskControllerTypes.SCSI.toString());
        }
        return Optional.empty();
    }

    public boolean isNvme(VirtualMachine vm) {
        return Optional.ofNullable(vm.storageProfile())
                .map(StorageProfile::diskControllerType)
                .map(DiskControllerTypes.NVME::equals)
                .orElse(false);
    }

    public String getLunDevicePathPrefix(VirtualMachine vm) {
        return isNvme(vm) ? AzureConstants.LUN_DEVICE_PATH_PREFIX_NVME : AzureConstants.LUN_DEVICE_PATH_PREFIX;
    }
}
