package com.sequenceiq.cloudbreak.cloud.azure.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.azure.resourcemanager.compute.models.DiskControllerTypes;
import com.azure.resourcemanager.compute.models.StorageProfile;
import com.azure.resourcemanager.compute.models.VirtualMachine;

class AzureDiskControllerTypeResolverTest {

    private final AzureDiskControllerTypeResolver underTest = new AzureDiskControllerTypeResolver();

    @ParameterizedTest
    @CsvSource({"NVMe,true", "'SCSI,NVMe',false", "SCSI,false", "'NVMe,SCSI',false"})
    void testIsNvmeOnly(String types, boolean expected) {
        assertEquals(expected, underTest.isNvmeOnly(Optional.of(types)));
    }

    @Test
    void testIsNvmeOnlyWhenTypesUnknown() {
        assertFalse(underTest.isNvmeOnly(Optional.empty()));
    }

    @ParameterizedTest
    @CsvSource({"NVMe,true,NVMe", "'SCSI,NVMe',true,SCSI", "'NVMe,SCSI',true,SCSI", "SCSI,true,", "NVMe,false,", "'SCSI,NVMe',false,", "SCSI,false,"})
    void testResolveForTemplate(String types, boolean gen2Image, String expected) {
        assertEquals(Optional.ofNullable(expected), underTest.resolveForTemplate(Optional.of(types), gen2Image));
    }

    @Test
    void testResolveForTemplateWhenTypesUnknown() {
        assertTrue(underTest.resolveForTemplate(Optional.empty(), true).isEmpty());
        assertTrue(underTest.resolveForTemplate(Optional.empty(), false).isEmpty());
    }

    @Test
    void testIsNvmeWhenStorageProfileSaysNvme() {
        VirtualMachine vm = vm(DiskControllerTypes.NVME);

        assertTrue(underTest.isNvme(vm));
        assertEquals("/dev/disk/azure/data/by-lun/", underTest.getLunDevicePathPrefix(vm));
    }

    @Test
    void testIsNvmeWhenStorageProfileSaysScsi() {
        VirtualMachine vm = vm(DiskControllerTypes.SCSI);

        assertFalse(underTest.isNvme(vm));
        assertEquals("/dev/disk/azure/scsi[1-9]/lun", underTest.getLunDevicePathPrefix(vm));
    }

    @Test
    void testIsNvmeWhenControllerTypeUnset() {
        assertFalse(underTest.isNvme(vm(null)));
    }

    @Test
    void testIsNvmeWhenNoStorageProfile() {
        assertFalse(underTest.isNvme(mock(VirtualMachine.class)));
    }

    private VirtualMachine vm(DiskControllerTypes diskControllerType) {
        VirtualMachine vm = mock(VirtualMachine.class);
        when(vm.storageProfile()).thenReturn(new StorageProfile().withDiskControllerType(diskControllerType));
        return vm;
    }
}
