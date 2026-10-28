package com.sequenceiq.cloudbreak.service.diskupdate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.commons.collections4.MultiValuedMap;
import org.apache.commons.collections4.multimap.ArrayListValuedHashMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.cloud.model.VolumeRecord;
import com.sequenceiq.cloudbreak.common.orchestration.Node;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.job.disk.model.InstanceResourceDto;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorFailedException;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.service.GatewayConfigService;
import com.sequenceiq.cloudbreak.service.stack.flow.diskvalidator.LsblkFetcher;
import com.sequenceiq.cloudbreak.util.CloudConnectorHelper;
import com.sequenceiq.cloudbreak.util.ResourceSyncUtil;
import com.sequenceiq.cloudbreak.util.StackUtil;

@ExtendWith(MockitoExtension.class)
class DiskInstanceInfoCollectorTest {

    @Mock
    private LsblkFetcher lsblkFetcher;

    @Mock
    private ResourceSyncUtil resourceSyncUtil;

    @Mock
    private GatewayConfigService gatewayConfigService;

    @Mock
    private StackUtil stackUtil;

    @Mock
    private CloudConnectorHelper cloudConnectorHelper;

    @InjectMocks
    private DiskInstanceInfoCollector underTest;

    @Test
    void testGetInstanceResourceDtoAws() {
        VolumeRecord vol = new VolumeRecord("vol-1", "dev1", 100, "type1");
        Map<String, List<VolumeRecord>> cloudMetadata = Map.of("inst1", List.of(vol));

        MultiValuedMap<String, InstanceResourceDto.VolumeDto> lsblkLines = new ArrayListValuedHashMap<>();
        lsblkLines.put("fqdn1", new InstanceResourceDto.VolumeDto(null, "nvme0n1", "/hadoopfs/", 100, "disk", "uuid", "vol1", null, null));

        InstanceResourceDto result = underTest.getInstanceResourceDto(lsblkLines.get("fqdn1"), cloudMetadata, "inst1", "AWS", Map.of());

        assertNotNull(result);
        assertEquals(1, result.getVolumes().size());
        assertEquals("vol-1", result.getVolumes().get(0).volumeId());
    }

    @Test
    void testGetInstanceResourceDtoAzure() {
        VolumeRecord vol = new VolumeRecord("volA", "/dev/disk/azure/scsi[1-9]/lun3", 100, "type1");
        Map<String, List<VolumeRecord>> cloudMetadata = Map.of("inst1", List.of(vol));

        MultiValuedMap<String, InstanceResourceDto.VolumeDto> lsblkLines = new ArrayListValuedHashMap<>();
        lsblkLines.put("host", new InstanceResourceDto.VolumeDto(null, "sdc", "/hadoopfs/", 100, "disk", "uuid", "serialX", "1:0:0:3", null));

        InstanceResourceDto result = underTest.getInstanceResourceDto(lsblkLines.get("host"), cloudMetadata, "inst1", "AZURE", Map.of());

        assertNotNull(result);
        assertEquals(1, result.getVolumes().size());
        assertEquals("volA", result.getVolumes().get(0).volumeId());
    }

    @Test
    void testGetInstanceResourceDtoAzureBlankHctlSkipped() {
        VolumeRecord vol = new VolumeRecord("volA", "/dev/disk/azure/scsi[1-9]/lun3", 100, "type1");
        Map<String, List<VolumeRecord>> cloudMetadata = Map.of("inst1", List.of(vol));

        MultiValuedMap<String, InstanceResourceDto.VolumeDto> lsblkLines = new ArrayListValuedHashMap<>();
        lsblkLines.put("host", new InstanceResourceDto.VolumeDto(null, "nvme0n2", "/hadoopfs/ephfs1", 100, "disk", "uuid", "serialX", "", null));
        lsblkLines.put("host", new InstanceResourceDto.VolumeDto(null, "nvme0n3", "/hadoopfs/ephfs2", 100, "disk", "uuid", "serialY", "1:0:0", null));

        InstanceResourceDto result = underTest.getInstanceResourceDto(lsblkLines.get("host"), cloudMetadata, "inst1", "AZURE", Map.of());

        assertNotNull(result);
        assertTrue(result.getVolumes().isEmpty());
    }

    @Test
    void testGetInstanceResourceDtoAzureMixedSkipsOnlyBadDisk() {
        VolumeRecord vol = new VolumeRecord("volA", "/dev/disk/azure/scsi[1-9]/lun3", 100, "type1");
        Map<String, List<VolumeRecord>> cloudMetadata = Map.of("inst1", List.of(vol));

        MultiValuedMap<String, InstanceResourceDto.VolumeDto> lsblkLines = new ArrayListValuedHashMap<>();
        lsblkLines.put("host", new InstanceResourceDto.VolumeDto(null, "sdc", "/hadoopfs/", 100, "disk", "uuid", "serialX", "1:0:0:3", null));
        lsblkLines.put("host", new InstanceResourceDto.VolumeDto(null, "nvme0n2", "/hadoopfs/ephfs1", 100, "disk", "uuid", "serialY", "", null));

        InstanceResourceDto result = underTest.getInstanceResourceDto(lsblkLines.get("host"), cloudMetadata, "inst1", "AZURE", Map.of());

        assertNotNull(result);
        assertEquals(1, result.getVolumes().size());
        assertEquals("volA", result.getVolumes().get(0).volumeId());
    }

    @Test
    void testGetInstanceResourceDtoAzureScsiByHctl() {
        VolumeRecord vol = new VolumeRecord("vol1", "/dev/disk/azure/scsi[1-9]/lun1", 100, "type1");
        Map<String, List<VolumeRecord>> cloudMetadata = Map.of("inst1", List.of(vol));

        MultiValuedMap<String, InstanceResourceDto.VolumeDto> lsblkLines = new ArrayListValuedHashMap<>();
        lsblkLines.put("host", new InstanceResourceDto.VolumeDto(null, "sdd", "/hadoopfs/fs2", 100, "disk", "uuid", null, "1:0:0:1", "xfs"));

        InstanceResourceDto result = underTest.getInstanceResourceDto(lsblkLines.get("host"), cloudMetadata, "inst1", "AZURE", Map.of());

        assertEquals(1, result.getVolumes().size());
        assertEquals("vol1", result.getVolumes().get(0).volumeId());
        assertEquals("/dev/disk/azure/scsi[1-9]/lun1", result.getVolumes().get(0).deviceName());
    }

    @Test
    void testGetInstanceResourceDtoAzureNvme() {
        VolumeRecord vol0 = new VolumeRecord("vol0", "/dev/disk/azure/data/by-lun/0", 100, "type1");
        VolumeRecord vol1 = new VolumeRecord("vol1", "/dev/disk/azure/data/by-lun/1", 200, "type1");
        Map<String, List<VolumeRecord>> cloudMetadata = Map.of("inst1", List.of(vol0, vol1));

        MultiValuedMap<String, InstanceResourceDto.VolumeDto> lsblkLines = new ArrayListValuedHashMap<>();
        lsblkLines.put("host", new InstanceResourceDto.VolumeDto(null, "nvme0n1", "/", 100, "disk", "root-uuid", "serial-os", null, "xfs"));
        lsblkLines.put("host", new InstanceResourceDto.VolumeDto(null, "nvme0n2", "/hadoopfs/fs1", 100, "disk", "uuid0", "serial0", null, "xfs"));
        lsblkLines.put("host", new InstanceResourceDto.VolumeDto(null, "nvme0n3", "/hadoopfs/fs2", 200, "disk", "uuid1", null, null, "xfs"));

        InstanceResourceDto result = underTest.getInstanceResourceDto(lsblkLines.get("host"), cloudMetadata, "inst1", "AZURE",
                Map.of("nvme0n2", "0", "nvme0n3", "1"));

        assertEquals(2, result.getVolumes().size());
        assertEquals("vol0", result.getVolumes().get(0).volumeId());
        assertEquals("/dev/disk/azure/data/by-lun/0", result.getVolumes().get(0).deviceName());
        assertEquals("/hadoopfs/fs1", result.getVolumes().get(0).mountPoint());
        assertEquals("vol1", result.getVolumes().get(1).volumeId());
        assertEquals("/dev/disk/azure/data/by-lun/1", result.getVolumes().get(1).deviceName());
        assertEquals("/hadoopfs/fs2", result.getVolumes().get(1).mountPoint());
    }

    @Test
    void testGetInstanceResourceDtoAzureNvmeNotInByLunMapSkipped() {
        VolumeRecord vol0 = new VolumeRecord("vol0", "/dev/disk/azure/data/by-lun/0", 100, "type1");
        Map<String, List<VolumeRecord>> cloudMetadata = Map.of("inst1", List.of(vol0));

        MultiValuedMap<String, InstanceResourceDto.VolumeDto> lsblkLines = new ArrayListValuedHashMap<>();
        lsblkLines.put("host", new InstanceResourceDto.VolumeDto(null, "nvme0n2", "/hadoopfs/fs1", 100, "disk", "uuid0", null, null, "xfs"));

        InstanceResourceDto result = underTest.getInstanceResourceDto(lsblkLines.get("host"), cloudMetadata, "inst1", "AZURE", Map.of());

        assertTrue(result.getVolumes().isEmpty());
    }

    @Test
    void testGetInstanceResourceDtoAzureNvmeMappedBySymlinkWithLocalNvmeDisk() {
        VolumeRecord vol0 = new VolumeRecord("vol0", "/dev/disk/azure/data/by-lun/0", 100, "type1");
        VolumeRecord vol1 = new VolumeRecord("vol1", "/dev/disk/azure/data/by-lun/1", 200, "type1");
        Map<String, List<VolumeRecord>> cloudMetadata = Map.of("inst1", List.of(vol0, vol1));

        MultiValuedMap<String, InstanceResourceDto.VolumeDto> lsblkLines = new ArrayListValuedHashMap<>();
        lsblkLines.put("host", new InstanceResourceDto.VolumeDto(null, "nvme0n1", "/hadoopfs/ephfs1", 400, "disk", "uuid-local", null, null, "xfs"));
        lsblkLines.put("host", new InstanceResourceDto.VolumeDto(null, "nvme1n1", "/hadoopfs/fs1", 100, "disk", "uuid0", null, null, "xfs"));
        lsblkLines.put("host", new InstanceResourceDto.VolumeDto(null, "nvme2n1", "/hadoopfs/fs2", 200, "disk", "uuid1", null, null, "xfs"));

        InstanceResourceDto result = underTest.getInstanceResourceDto(lsblkLines.get("host"), cloudMetadata, "inst1", "AZURE",
                Map.of("nvme1n1", "0", "nvme2n1", "1"));

        assertEquals(2, result.getVolumes().size());
        assertEquals("vol0", result.getVolumes().get(0).volumeId());
        assertEquals("/hadoopfs/fs1", result.getVolumes().get(0).mountPoint());
        assertEquals("vol1", result.getVolumes().get(1).volumeId());
        assertEquals("/hadoopfs/fs2", result.getVolumes().get(1).mountPoint());
    }

    @Test
    void testGetAndParseSaltInfoAzureUsesByLunMap() throws Exception {
        StackDto stackDto = mock(StackDto.class);
        when(stackDto.getId()).thenReturn(1L);
        when(resourceSyncUtil.getFstabInformation(1L)).thenReturn(Map.of("fqdn1", "fstab content"));
        GatewayConfig gatewayConfig = mock(GatewayConfig.class);
        when(gatewayConfigService.getAllGatewayConfigs(stackDto)).thenReturn(List.of(gatewayConfig));
        Node node = mock(Node.class);
        when(node.getHostname()).thenReturn("fqdn1");
        when(stackUtil.collectNodes(stackDto)).thenReturn(Set.of(node));
        MultiValuedMap<String, InstanceResourceDto.VolumeDto> lsblkLines = new ArrayListValuedHashMap<>();
        lsblkLines.put("fqdn1", new InstanceResourceDto.VolumeDto(null, "nvme1n1", "/hadoopfs/fs1", 100, "disk", "uuid0", null, null, "xfs"));
        when(lsblkFetcher.getLsblkResults(anyList(), anySet())).thenReturn(lsblkLines);
        when(lsblkFetcher.getAzureDataDiskLuns(anyList(), anySet())).thenReturn(Map.of("fqdn1", Map.of("nvme1n1", "0")));

        Map<String, String> fqdnInstanceIdMap = Map.of("fqdn1", "inst1");
        Map<String, List<VolumeRecord>> cloudMetadata = Map.of("inst1", List.of(new VolumeRecord("vol0", "/dev/disk/azure/data/by-lun/0", 100, "t1")));

        Map<String, InstanceResourceDto> result = underTest.getAndParseSaltInfo(stackDto, fqdnInstanceIdMap, cloudMetadata, "AZURE");

        assertEquals(1, result.get("inst1").getVolumes().size());
        assertEquals("vol0", result.get("inst1").getVolumes().get(0).volumeId());
    }

    @Test
    void testGetAndParseSaltInfo() throws Exception {
        StackDto stackDto = mock(StackDto.class);
        when(stackDto.getId()).thenReturn(1L);

        when(resourceSyncUtil.getFstabInformation(1L)).thenReturn(Map.of("fqdn1", "fstab content"));

        GatewayConfig gatewayConfig = mock(GatewayConfig.class);
        when(gatewayConfigService.getAllGatewayConfigs(stackDto)).thenReturn(List.of(gatewayConfig));
        Node node = mock(Node.class);
        when(node.getHostname()).thenReturn("fqdn1");
        when(stackUtil.collectNodes(stackDto)).thenReturn(Set.of(node));
        MultiValuedMap<String, InstanceResourceDto.VolumeDto> lsblkLines = new ArrayListValuedHashMap<>();
        lsblkLines.put("fqdn1", new InstanceResourceDto.VolumeDto(null, "nvme0n1", "/hadoopfs/", 100, "disk", "uuid", "vol1", null, null));

        when(lsblkFetcher.getLsblkResults(anyList(), anySet())).thenReturn(lsblkLines);

        Map<String, String> fqdnInstanceIdMap = Map.of("fqdn1", "inst1");
        Map<String, List<VolumeRecord>> cloudMetadata = Map.of("inst1", List.of(new VolumeRecord("vol-1", "d1", 100, "t1")));

        Map<String, InstanceResourceDto> result = underTest.getAndParseSaltInfo(stackDto, fqdnInstanceIdMap, cloudMetadata, "AWS");

        assertNotNull(result);
        assertTrue(result.containsKey("inst1"));
        assertEquals("fstab content", result.get("inst1").getFstab());
        verify(lsblkFetcher, never()).getAzureDataDiskLuns(any(), any());
    }

    @Test
    void testGetAndParseSaltInfoAzureScsiOnlyDoesNotFetchByLunMap() throws Exception {
        StackDto stackDto = stubSaltInfo("fqdn1", "fqdn2");
        MultiValuedMap<String, InstanceResourceDto.VolumeDto> lsblkLines = new ArrayListValuedHashMap<>();
        lsblkLines.put("fqdn1", new InstanceResourceDto.VolumeDto(null, "sdc", "/hadoopfs/fs1", 100, "disk", "uuid0", "serial0", "1:0:0:3", "xfs"));
        lsblkLines.put("fqdn2", new InstanceResourceDto.VolumeDto(null, "sdd", "/hadoopfs/fs1", 100, "disk", "uuid1", "serial1", "1:0:0:4", "xfs"));
        when(lsblkFetcher.getLsblkResults(anyList(), anySet())).thenReturn(lsblkLines);

        Map<String, InstanceResourceDto> result = underTest.getAndParseSaltInfo(stackDto, Map.of("fqdn1", "inst1", "fqdn2", "inst2"),
                Map.of("inst1", List.of(new VolumeRecord("vol0", "/dev/disk/azure/scsi[1-9]/lun3", 100, "t1")),
                        "inst2", List.of(new VolumeRecord("vol1", "/dev/disk/azure/scsi[1-9]/lun4", 100, "t1"))), "AZURE");

        verify(lsblkFetcher, never()).getAzureDataDiskLuns(any(), any());
        assertEquals("vol0", result.get("inst1").getVolumes().get(0).volumeId());
        assertEquals("vol1", result.get("inst2").getVolumes().get(0).volumeId());
    }

    @Test
    void testGetAndParseSaltInfoAzureFetchesByLunMapOnlyForNvmeHosts() throws Exception {
        StackDto stackDto = stubSaltInfo("fqdn1", "fqdn2");
        MultiValuedMap<String, InstanceResourceDto.VolumeDto> lsblkLines = new ArrayListValuedHashMap<>();
        lsblkLines.put("fqdn1", new InstanceResourceDto.VolumeDto(null, "sdc", "/hadoopfs/fs1", 100, "disk", "uuid0", "serial0", "1:0:0:3", "xfs"));
        lsblkLines.put("fqdn2", new InstanceResourceDto.VolumeDto(null, "nvme1n1", "/hadoopfs/fs1", 100, "disk", "uuid1", null, null, "xfs"));
        when(lsblkFetcher.getLsblkResults(anyList(), anySet())).thenReturn(lsblkLines);
        when(lsblkFetcher.getAzureDataDiskLuns(anyList(), eq(Set.of("fqdn2")))).thenReturn(Map.of("fqdn2", Map.of("nvme1n1", "0")));

        Map<String, InstanceResourceDto> result = underTest.getAndParseSaltInfo(stackDto, Map.of("fqdn1", "inst1", "fqdn2", "inst2"),
                Map.of("inst1", List.of(new VolumeRecord("vol0", "/dev/disk/azure/scsi[1-9]/lun3", 100, "t1")),
                        "inst2", List.of(new VolumeRecord("vol1", "/dev/disk/azure/data/by-lun/0", 100, "t1"))), "AZURE");

        verify(lsblkFetcher).getAzureDataDiskLuns(anyList(), eq(Set.of("fqdn2")));
        assertEquals("vol0", result.get("inst1").getVolumes().get(0).volumeId());
        assertEquals("vol1", result.get("inst2").getVolumes().get(0).volumeId());
    }

    @Test
    void testGetAndParseSaltInfoAzureWhenByLunFetchFailsThenSyncSucceedsWithoutNvmeDisks() throws Exception {
        StackDto stackDto = stubSaltInfo("fqdn1", "fqdn2");
        MultiValuedMap<String, InstanceResourceDto.VolumeDto> lsblkLines = new ArrayListValuedHashMap<>();
        lsblkLines.put("fqdn1", new InstanceResourceDto.VolumeDto(null, "sdc", "/hadoopfs/fs1", 100, "disk", "uuid0", "serial0", "1:0:0:3", "xfs"));
        lsblkLines.put("fqdn2", new InstanceResourceDto.VolumeDto(null, "nvme1n1", "/hadoopfs/fs1", 100, "disk", "uuid1", null, null, "xfs"));
        when(lsblkFetcher.getLsblkResults(anyList(), anySet())).thenReturn(lsblkLines);
        when(lsblkFetcher.getAzureDataDiskLuns(anyList(), anySet())).thenThrow(new CloudbreakOrchestratorFailedException("salt failed"));

        Map<String, InstanceResourceDto> result = underTest.getAndParseSaltInfo(stackDto, Map.of("fqdn1", "inst1", "fqdn2", "inst2"),
                Map.of("inst1", List.of(new VolumeRecord("vol0", "/dev/disk/azure/scsi[1-9]/lun3", 100, "t1")),
                        "inst2", List.of(new VolumeRecord("vol1", "/dev/disk/azure/data/by-lun/0", 100, "t1"))), "AZURE");

        assertEquals(1, result.get("inst1").getVolumes().size());
        assertTrue(result.get("inst2").getVolumes().isEmpty());
    }

    private StackDto stubSaltInfo(String... fqdns) throws CloudbreakOrchestratorFailedException {
        StackDto stackDto = mock(StackDto.class);
        when(stackDto.getId()).thenReturn(1L);
        when(resourceSyncUtil.getFstabInformation(1L)).thenReturn(Stream.of(fqdns).collect(Collectors.toMap(fqdn -> fqdn, fqdn -> "fstab content")));
        when(gatewayConfigService.getAllGatewayConfigs(stackDto)).thenReturn(List.of(mock(GatewayConfig.class)));
        Set<Node> nodes = Stream.of(fqdns).map(fqdn -> {
            Node node = mock(Node.class);
            when(node.getHostname()).thenReturn(fqdn);
            return node;
        }).collect(Collectors.toSet());
        when(stackUtil.collectNodes(stackDto)).thenReturn(nodes);
        return stackDto;
    }
}
