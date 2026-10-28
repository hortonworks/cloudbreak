package com.sequenceiq.cloudbreak.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AzureDiskControllerTypeUtilTest {

    @ParameterizedTest
    @CsvSource(value = {"null,false", "'',false", "' ',false", "SCSI,false", "'SCSI,NVMe',false", "NVMe,true"}, nullValues = "null")
    void testIsNvmeOnly(String diskControllerTypes, boolean expected) {
        assertEquals(expected, AzureDiskControllerTypeUtil.isNvmeOnly(diskControllerTypes));
    }
}
