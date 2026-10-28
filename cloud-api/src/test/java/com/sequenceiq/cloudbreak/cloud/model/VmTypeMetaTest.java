package com.sequenceiq.cloudbreak.cloud.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.sequenceiq.cloudbreak.cloud.model.VmTypeMeta.VmTypeMetaBuilder;

class VmTypeMetaTest {

    @ParameterizedTest
    @CsvSource(value = {"null,false", "'',false", "SCSI,false", "'SCSI,NVMe',false", "NVMe,true"}, nullValues = "null")
    void testIsNvmeOnly(String diskControllerTypes, boolean expected) {
        VmTypeMeta underTest = VmTypeMetaBuilder.builder().withDiskControllerTypes(diskControllerTypes).create();

        assertEquals(expected, underTest.isNvmeOnly());
    }
}
