package com.sequenceiq.cloudbreak.util;

import static com.sequenceiq.cloudbreak.constant.AzureConstants.DISK_CONTROLLER_TYPE_SCSI;

import org.apache.commons.lang3.StringUtils;

public class AzureDiskControllerTypeUtil {

    private AzureDiskControllerTypeUtil() {
    }

    /**
     * @param diskControllerTypes the comma separated supported disk controller types of an instance type, e.g. "SCSI,NVMe"
     * @return true when the disk controller types are known and do not include SCSI. Unknown (null or blank) disk controller types are not NVMe-only.
     */
    public static boolean isNvmeOnly(String diskControllerTypes) {
        return StringUtils.isNotBlank(diskControllerTypes) && !diskControllerTypes.contains(DISK_CONTROLLER_TYPE_SCSI);
    }
}
