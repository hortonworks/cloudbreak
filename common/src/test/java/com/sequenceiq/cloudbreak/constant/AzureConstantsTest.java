package com.sequenceiq.cloudbreak.constant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.regex.Matcher;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class AzureConstantsTest {

    @ParameterizedTest
    @CsvSource({
            "/dev/disk/azure/scsi[1-9]/lun0, 0",
            "/dev/disk/azure/scsi[1-9]/lun12, 12",
            "/dev/disk/azure/data/by-lun/0, 0",
            "/dev/disk/azure/data/by-lun/15, 15"
    })
    void testLunDeviceRegexPatternMatchesScsiAndNvmePaths(String device, int expectedLun) {
        Matcher matcher = AzureConstants.LUN_DEVICE_REGEX_PATTERN.matcher(device);

        assertTrue(matcher.matches());
        assertEquals(expectedLun, Integer.parseInt(matcher.group(1)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/dev/sdc", "/dev/nvme0n2", "/dev/disk/azure/scsi1/lun0", "/dev/disk/azure/data/by-lun/", "/dev/disk/azure/data/by-lun/x"})
    void testLunDeviceRegexPatternDoesNotMatchOtherPaths(String device) {
        assertFalse(AzureConstants.LUN_DEVICE_REGEX_PATTERN.matcher(device).matches());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 3, 15})
    void testLunDeviceNameTemplatesRoundTripThroughRegex(int lun) {
        Matcher scsi = AzureConstants.LUN_DEVICE_REGEX_PATTERN.matcher(String.format(AzureConstants.LUN_DEVICE_NAME_TEMPLATE, lun));
        Matcher nvme = AzureConstants.LUN_DEVICE_REGEX_PATTERN.matcher(String.format(AzureConstants.LUN_DEVICE_NAME_TEMPLATE_NVME, lun));

        assertTrue(scsi.matches());
        assertEquals(lun, Integer.parseInt(scsi.group(1)));
        assertTrue(nvme.matches());
        assertEquals(lun, Integer.parseInt(nvme.group(1)));
    }
}
