package com.sequenceiq.cloudbreak.orchestrator.salt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.util.CompressUtil;

/**
 * Runs the pillar filter used by {@link SaltOrchestrator#uploadStates} against the real salt content on the classpath. The set of pillar data files
 * dropped by the filter is pinned: a state redeploy does not deliver those files to existing clusters, so every pillar top entry that references one of
 * them must use include_if_exists. The test also verifies the entry-level decision of the filter and that the pillar top file guards the
 * cdpluksvolumebackup pillar with include_if_exists.
 */
class SaltStateUploadFilterTest {

    private static final String PILLAR_TOP = "/pillar/top.sls";

    private static final List<String> EXPECTED_DROPPED_PILLAR_ENTRIES = List.of(
            "/pillar/atlas/check_atlas_updated.sls",
            "/pillar/cdpluksvolumebackup/init.sls",
            "/pillar/databus/init.sls",
            "/pillar/docker/init.sls",
            "/pillar/filecollector/init.sls",
            "/pillar/fluent/init.sls",
            "/pillar/gateway/settings.sls",
            "/pillar/idbroker/init.sls",
            "/pillar/idbroker/settings.sls",
            "/pillar/monitoring/init.sls",
            "/pillar/postgresql/disaster_recovery.sls",
            "/pillar/proxy/proxy.sls",
            "/pillar/tags/init.sls",
            "/pillar/telemetry/init.sls");

    private final CompressUtil compressUtil = new CompressUtil();

    private final SaltStateUploadFilter underTest = new SaltStateUploadFilter();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(underTest, "compressUtil", compressUtil);
    }

    @Test
    void testClasspathStatesWithoutPillarDataFiles() throws IOException {
        byte[] stateConfigZip = compressUtil.generateCompressedOutputFromFolders("salt-common", "salt");

        byte[] filteredZip = underTest.withoutPillarData(stateConfigZip);

        Map<String, String> originalEntries = compressUtil.getZipEntries(stateConfigZip);
        Map<String, String> filteredEntries = compressUtil.getZipEntries(filteredZip);
        assertTrue(filteredEntries.containsKey(PILLAR_TOP), "pillar top.sls must be uploaded together with the states");
        assertTrue(filteredEntries.keySet().stream().anyMatch(name -> name.startsWith("/salt/")), "salt states must be uploaded");
        List<String> droppedEntries = originalEntries.keySet().stream()
                .filter(name -> !filteredEntries.containsKey(name))
                .sorted()
                .toList();
        assertEquals(EXPECTED_DROPPED_PILLAR_ENTRIES, droppedEntries,
                "A pillar file was added or removed. A state redeploy does not deliver it to existing clusters, so its entry in the pillar top.sls "
                        + "must use include_if_exists. Then update EXPECTED_DROPPED_PILLAR_ENTRIES.");
    }

    @Test
    void testOnlyPillarDataEntriesAreDropped() throws IOException {
        byte[] zip = zipWithEntries("/salt/", "/salt/cloudera/csd/init.sls", "/pillar/", "/pillar/top.sls", "/pillar/proxy/", "/pillar/proxy/proxy.sls",
                "/pillar/telemetry/init.sls");

        List<String> uploadedEntries = entryNames(underTest.withoutPillarData(zip));

        assertEquals(List.of("/salt/", "/salt/cloudera/csd/init.sls", "/pillar/", "/pillar/top.sls"), uploadedEntries);
    }

    private static byte[] zipWithEntries(String... entryNames) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos)) {
            for (String entryName : entryNames) {
                zos.putNextEntry(new ZipEntry(entryName));
                if (!entryName.endsWith("/")) {
                    zos.write(entryName.getBytes(StandardCharsets.UTF_8));
                }
                zos.closeEntry();
            }
        }
        return bos.toByteArray();
    }

    private static List<String> entryNames(byte[] zip) throws IOException {
        List<String> names = new ArrayList<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                names.add(entry.getName());
            }
        }
        return names;
    }

    @Test
    void testPillarTopIncludesCdpLuksVolumeBackupOnlyIfExists() throws IOException {
        byte[] stateConfigZip = compressUtil.generateCompressedOutputFromFolders("salt-common", "salt");

        String pillarTop = compressUtil.getZipEntries(stateConfigZip).get(PILLAR_TOP);

        assertTrue(pillarTop.contains("include_if_exists('cdpluksvolumebackup')"), "cdpluksvolumebackup must be included with include_if_exists");
        assertFalse(Pattern.compile("^\\s*- cdpluksvolumebackup\\s*$", Pattern.MULTILINE).matcher(pillarTop).find(),
                "cdpluksvolumebackup must not be an unconditional pillar top entry");
    }
}
