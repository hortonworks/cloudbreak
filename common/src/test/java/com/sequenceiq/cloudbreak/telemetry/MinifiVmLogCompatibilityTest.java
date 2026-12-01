package com.sequenceiq.cloudbreak.telemetry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.sequenceiq.common.api.telemetry.model.VmLog;

class MinifiVmLogCompatibilityTest {

    @ParameterizedTest
    @ValueSource(strings = {"/var/log/messages", "/var/log/pip*.log", "/var/log/*/admin/ranger-admin-*-ranger.log", "/var/log/pki/pki-tomcat/**/**",
            "/var/log/*/impalad.*impala.log.INFO.*"})
    void supportedPathShouldBeCompatible(String path) {
        assertTrue(MinifiVmLogCompatibility.findIncompatibleEntries(List.of(vmLog("label", path))).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/var/log/app?.log", "/var/log/app[12].log", "/var/log/{app,web}.log"})
    void globWithoutWildcardShouldBeIncompatible(String path) {
        assertIncompatible(List.of(vmLog("label", path)), "a glob without '*' is tailed by MiNiFi as a literal single file");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/var/log/app+*.log", "/var/log/{app,web}*.log", "/var/log/app[12]*.log", "/var/log/app(1)*.log"})
    void wildcardFileNameWithUnescapedRegexCharacterShouldBeIncompatible(String path) {
        assertIncompatible(List.of(vmLog("label", path)), "the file name contains a character that MiNiFi's 'File to Tail' regex does not escape");
    }

    @Test
    void excludeExtendingTheFileNamePrefixShouldBeCompatible() {
        VmLog vmLog = vmLog("label", "/var/log/*/streams-messaging-manager*.log", "/var/log/*/streams-messaging-manager-ui*.log");

        assertTrue(MinifiVmLogCompatibility.findIncompatibleEntries(List.of(vmLog)).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/var/log/other/streams-messaging-manager-ui*.log", "/var/log/*/streams-messaging-manager-ui*.err",
            "/var/log/*/streams*.log", "/var/log/*/streams-messaging-manager-ui.log", "/var/log/*/streams-messaging-manager-u?*.log"})
    void excludeNotExtendingTheFileNamePrefixShouldBeIncompatible(String excludePath) {
        VmLog vmLog = vmLog("label", "/var/log/*/streams-messaging-manager*.log", excludePath);

        assertIncompatible(List.of(vmLog), "the exclude '%s' cannot be turned into MiNiFi's exclusion regex".formatted(excludePath));
    }

    @Test
    void cmCommandOutsideTheAgentProcessDirectoryShouldBeIncompatible() {
        VmLog vmLog = vmLog("CM_COMMAND.ERROR", "/var/log/cloudera-scm-agent/*/stderr.log");
        vmLog.setType("cm_command");

        assertIncompatible(List.of(vmLog), "MiNiFi derives the CM command file name prefix");
    }

    @Test
    void cmCommandInTheAgentProcessDirectoryShouldBeCompatible() {
        VmLog vmLog = vmLog("CM_COMMAND.ERROR", "/var/run/cloudera-scm-agent/process/*/logs/stderr.log");
        vmLog.setType("cm_command");

        assertTrue(MinifiVmLogCompatibility.findIncompatibleEntries(List.of(vmLog)).isEmpty());
    }

    @Test
    void labelsCollidingWithoutDotsShouldBeIncompatible() {
        List<VmLog> vmLogs = List.of(vmLog("APP.ERROR", "/var/log/app/error.log"), vmLog("APPERROR", "/var/log/app/app-error.log"));

        assertIncompatible(vmLogs, "labels=[APP.ERROR, APPERROR]: MiNiFi removes '.' from the labels");
    }

    private void assertIncompatible(List<VmLog> vmLogs, String expectedReason) {
        List<String> incompatibleEntries = MinifiVmLogCompatibility.findIncompatibleEntries(vmLogs);
        assertEquals(1, incompatibleEntries.size(), "Expected exactly one incompatibility, got: " + incompatibleEntries);
        assertTrue(incompatibleEntries.getFirst().contains(expectedReason), "Unexpected incompatibility: " + incompatibleEntries.getFirst());
    }

    private VmLog vmLog(String label, String path, String... excludes) {
        VmLog vmLog = new VmLog();
        vmLog.setLabel(label);
        vmLog.setPath(path);
        vmLog.setExcludes(List.of(excludes));
        return vmLog;
    }
}
