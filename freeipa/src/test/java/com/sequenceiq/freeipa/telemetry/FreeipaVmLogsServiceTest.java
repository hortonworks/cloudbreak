package com.sequenceiq.freeipa.telemetry;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.telemetry.MinifiVmLogCompatibility;
import com.sequenceiq.cloudbreak.telemetry.VmLogsService;
import com.sequenceiq.common.api.telemetry.model.VmLog;

class FreeipaVmLogsServiceTest {
    private static VmLogsService underTest;

    @BeforeAll
    static void beforeAll() {
        underTest = new VmLogsService();
        underTest.init();
    }

    @Test
    void validateUniquePathEntriesInVmLogsJson() {
        List<VmLog> logList = underTest.getVmLogs();
        List<String> duplicatePathEntries = logList.stream()
                .collect(Collectors.groupingBy(o -> o.getPath(), Collectors.counting()))
                .entrySet()
                .stream()
                .filter(entry -> entry.getValue() > 1)
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());
        assertTrue(duplicatePathEntries.isEmpty(),
                "Non unique path entry in vm-logs.json found. Duplicate path entries are: %s".formatted(duplicatePathEntries));
    }

    @Test
    void validateUniqueLabelEntriesInVmLogsJson() {
        List<VmLog> logList = underTest.getVmLogs();
        List<String> duplicateLabelEntries = logList.stream()
                .collect(Collectors.groupingBy(o -> o.getLabel(), Collectors.counting()))
                .entrySet()
                .stream()
                .filter(entry -> entry.getValue() > 1)
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());
        assertTrue(duplicateLabelEntries.isEmpty(), "Found duplicate labels in vm-logs.json. Duplicate labels are: %s".formatted(duplicateLabelEntries));
    }

    @Test
    void validateVmLogsAreCompatibleWithMinifi() {
        List<String> incompatibleEntries = MinifiVmLogCompatibility.findIncompatibleEntries(underTest.getVmLogs());
        assertTrue(incompatibleEntries.isEmpty(), "vm-logs.json entries that MiNiFi cannot ship: %s".formatted(incompatibleEntries));
    }

    @Test
    void validateWildcardPathsGiveLiteralMiNiFiTailBaseDirectory() {
        List<String> offenders = underTest.getVmLogs().stream()
                .filter(vmLog -> vmLog.getPath().contains("*"))
                .filter(vmLog -> {
                    String baseDirectory = getMiNiFiTailBaseDirectory(vmLog.getPath());
                    return baseDirectory.contains("*") || baseDirectory.contains("?") || baseDirectory.contains("[");
                })
                .map(vmLog -> "label=%s, path=%s".formatted(vmLog.getLabel(), vmLog.getPath()))
                .collect(Collectors.toList());
        assertTrue(offenders.isEmpty(),
                "MiNiFi treats tail-base-directory literally (no glob), but the derived tail-base-directory contains a wildcard for: %s"
                        .formatted(offenders));
    }

    /**
     * Mirrors the tail-base-directory derivation of the MiNiFi salt template
     * (orchestrator-salt/src/main/resources/salt-common/salt/minifi/template/config.yml.j2), applied to paths containing '*'.
     * Update or drop together with the template when its base-dir derivation is fixed (CB-35957).
     */
    private static String getMiNiFiTailBaseDirectory(String path) {
        if (path.contains("/*")) {
            return path.split("/\\*", -1)[0];
        }
        return path.substring(0, path.lastIndexOf('/'));
    }
}
