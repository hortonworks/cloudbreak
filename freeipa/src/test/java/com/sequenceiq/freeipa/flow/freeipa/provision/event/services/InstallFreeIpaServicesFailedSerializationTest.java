package com.sequenceiq.freeipa.flow.freeipa.provision.event.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.google.common.collect.ArrayListMultimap;
import com.google.common.collect.Multimap;
import com.sequenceiq.cloudbreak.common.event.Payload;
import com.sequenceiq.cloudbreak.common.json.JsonUtil;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorException;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorFailedException;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorTimeoutException;
import com.sequenceiq.cloudbreak.orchestrator.exception.OrchestratorDiagnosticsReportException;
import com.sequenceiq.cloudbreak.orchestrator.model.OrchestratorDiagnosticsResult;
import com.sequenceiq.cloudbreak.service.flowlog.FlowLogUtil;
import com.sequenceiq.flow.domain.ClassValue;
import com.sequenceiq.flow.domain.FlowLog;
import com.sequenceiq.freeipa.flow.freeipa.common.FailureType;

/**
 * The failure payload is stored in the flow log the way {@code FlowLogDBService} writes it and read back the way {@link FlowLogUtil} does, so an
 * orchestrator exception carrying diagnostics results must survive that round trip.
 */
class InstallFreeIpaServicesFailedSerializationTest {

    private static final long STACK_ID = 1L;

    private static final List<OrchestratorDiagnosticsResult> DIAGNOSTICS = List.of(
            new OrchestratorDiagnosticsResult("salt-units", OrchestratorDiagnosticsResult.STATUS_FAIL, "10.0.0.2: salt-minion is crash-looping",
                    List.of("10.0.0.2")),
            new OrchestratorDiagnosticsResult("salt-version", OrchestratorDiagnosticsResult.STATUS_OK, "salt versions are consistent", List.of()));

    @Test
    void failedExceptionWithDiagnosticsSurvivesTheFlowLogRoundTrip() {
        CloudbreakOrchestratorFailedException diagnosed = new CloudbreakOrchestratorFailedException("highstate failed", nodesWithErrors());
        diagnosed.addSuppressed(new OrchestratorDiagnosticsReportException(DIAGNOSTICS));

        assertRoundTrip(diagnosed, "highstate failed");
    }

    @Test
    void timeoutExceptionWithDiagnosticsSurvivesTheFlowLogRoundTrip() {
        CloudbreakOrchestratorTimeoutException diagnosed = new CloudbreakOrchestratorTimeoutException("highstate timed out", nodesWithErrors(), 30L);
        diagnosed.addSuppressed(new OrchestratorDiagnosticsReportException(DIAGNOSTICS));

        assertRoundTrip(diagnosed, "highstate timed out");
    }

    @Test
    void exceptionWithoutDiagnosticsStillSurvivesTheFlowLogRoundTrip() {
        CloudbreakOrchestratorException plain = new CloudbreakOrchestratorFailedException("highstate failed", nodesWithErrors());

        String payloadJson = JsonUtil.writeValueAsStringSilent(new InstallFreeIpaServicesFailed(STACK_ID, plain, FailureType.ERROR));

        assertThat(payloadJson).doesNotContain("Diagnostics found");
        InstallFreeIpaServicesFailed restored = readBack(payloadJson);
        assertEquals("highstate failed", restored.getException().getMessage());
    }

    private void assertRoundTrip(CloudbreakOrchestratorException diagnosed, String expectedMessage) {
        String payloadJson = JsonUtil.writeValueAsStringSilent(new InstallFreeIpaServicesFailed(STACK_ID, diagnosed, FailureType.ERROR));

        // the suppressed report, which the structured flow event prints, is part of the stored payload
        assertThat(payloadJson).contains("Diagnostics found problems:").contains("salt-units [fail] 10.0.0.2: salt-minion is crash-looping");

        InstallFreeIpaServicesFailed restored = readBack(payloadJson);
        assertEquals(STACK_ID, restored.getResourceId());
        assertEquals(FailureType.ERROR, restored.getFailureType());
        assertEquals(expectedMessage, restored.getException().getMessage());
    }

    private InstallFreeIpaServicesFailed readBack(String payloadJson) {
        FlowLog flowLog = new FlowLog(STACK_ID, "flowId", "chainId", "userCrn", "nextEvent", payloadJson,
                ClassValue.of(InstallFreeIpaServicesFailed.class), null, ClassValue.ofUnknown("unknown"), "currentState");
        Payload payload = FlowLogUtil.deserializePayload(flowLog);
        assertThat(payload).isInstanceOf(InstallFreeIpaServicesFailed.class);
        return (InstallFreeIpaServicesFailed) payload;
    }

    private Multimap<String, String> nodesWithErrors() {
        Multimap<String, String> nodesWithErrors = ArrayListMultimap.create();
        nodesWithErrors.put("worker1.example.com", "Salt minion is not responding.");
        return nodesWithErrors;
    }
}
