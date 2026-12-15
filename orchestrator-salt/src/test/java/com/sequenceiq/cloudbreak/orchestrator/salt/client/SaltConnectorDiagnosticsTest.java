package com.sequenceiq.cloudbreak.orchestrator.salt.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import javax.net.ssl.SSLContext;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.orchestrator.model.OrchestratorDiagnosticsResult;
import com.sequenceiq.cloudbreak.orchestrator.salt.SaltErrorResolver;
import com.sequenceiq.cloudbreak.orchestrator.salt.domain.DiagnosticsCheck;
import com.sequenceiq.cloudbreak.orchestrator.salt.domain.DiagnosticsResponse;

class SaltConnectorDiagnosticsTest {

    private static final String PASSWORD = "secret";

    private final SaltConnectorExecutor executor = mock(SaltConnectorExecutor.class);

    private SaltConnector saltConnector;

    @BeforeEach
    void setUp() throws Exception {
        saltConnector = connector();
    }

    @AfterEach
    void tearDown() {
        saltConnector.close();
    }

    @Test
    void mapsChecks() {
        Set<String> targets = Set.of("10.0.0.1");
        DiagnosticsResponse response = new DiagnosticsResponse(
                List.of(check("salt-version", "ok", "all same", List.of()), check("saltuser-password", "fail", "mismatch", List.of("10.0.0.1"))), null, 0);
        when(executor.diagnostics(eq(saltConnector), eq(targets), eq(10), eq(Set.of("nginx")), eq(PASSWORD))).thenReturn(response);

        List<OrchestratorDiagnosticsResult> results = saltConnector.collectDiagnosticsResults(targets);

        assertEquals(2, results.size());
        assertEquals(new OrchestratorDiagnosticsResult("salt-version", "ok", "all same", List.of()), results.get(0));
        assertFalse(results.get(0).isProblem());
        assertEquals(new OrchestratorDiagnosticsResult("saltuser-password", "fail", "mismatch", List.of("10.0.0.1")), results.get(1));
        assertTrue(results.get(1).isProblem());
        verify(executor).diagnostics(saltConnector, targets, 10, Set.of("nginx"), PASSWORD);
    }

    @Test
    void unsupportedDiagnosticsArePropagatedAndNotConvertedToAnErrorResult() {
        when(executor.diagnostics(any(), any(), anyInt(), any(), anyString())).thenThrow(new SaltBootstrapDiagnosticsUnsupportedException("no endpoint"));

        assertThrows(SaltBootstrapDiagnosticsUnsupportedException.class, () -> saltConnector.collectDiagnosticsResults(Set.of("10.0.0.1")));
    }

    @Test
    void emptyTargetsDoNotCallSaltBootstrap() {
        assertTrue(saltConnector.collectDiagnosticsResults(Set.of()).isEmpty());
        assertTrue(saltConnector.collectDiagnosticsResults(null).isEmpty());

        verify(executor, never()).diagnostics(any(), any(), anyInt(), any(), anyString());
    }

    @Test
    void executorFailureIsPropagatedAndNotConvertedToAnErrorResult() {
        IllegalStateException failure = new IllegalStateException("connection refused");
        when(executor.diagnostics(any(), any(), anyInt(), any(), anyString())).thenThrow(failure);

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> saltConnector.collectDiagnosticsResults(Set.of("10.0.0.1")));

        assertSame(failure, thrown);
    }

    @Test
    void errorTextAddsErrorResult() {
        DiagnosticsResponse response = new DiagnosticsResponse(List.of(check("salt-version", "ok", null, null)), "something went wrong", 0);
        when(executor.diagnostics(any(), any(), anyInt(), any(), anyString())).thenReturn(response);

        List<OrchestratorDiagnosticsResult> results = saltConnector.collectDiagnosticsResults(Set.of("10.0.0.1"));

        assertEquals(2, results.size());
        OrchestratorDiagnosticsResult error = results.get(1);
        assertEquals(SaltConnector.DIAGNOSTICS_ERROR_ID, error.id());
        assertEquals(OrchestratorDiagnosticsResult.STATUS_ERROR, error.status());
        assertTrue(error.message().contains("something went wrong"));
    }

    @Test
    void badStatusCodeAddsErrorResult() {
        DiagnosticsResponse response = new DiagnosticsResponse(null, null, 400);
        when(executor.diagnostics(any(), any(), anyInt(), any(), anyString())).thenReturn(response);

        List<OrchestratorDiagnosticsResult> results = saltConnector.collectDiagnosticsResults(Set.of("10.0.0.1"));

        assertEquals(1, results.size());
        assertEquals(OrchestratorDiagnosticsResult.STATUS_ERROR, results.get(0).status());
        assertTrue(results.get(0).message().contains("400"));
    }

    @Test
    void okStatusCodeWithChecksHasNoError() {
        DiagnosticsResponse response = new DiagnosticsResponse(List.of(check("salt-version", "ok", null, null)), null, 200);
        when(executor.diagnostics(any(), any(), anyInt(), any(), anyString())).thenReturn(response);

        assertEquals(1, saltConnector.collectDiagnosticsResults(Set.of("10.0.0.1")).size());
    }

    @Test
    void noChecksAddsErrorResult() {
        when(executor.diagnostics(any(), any(), anyInt(), any(), anyString())).thenReturn(new DiagnosticsResponse(null, null, 0));

        List<OrchestratorDiagnosticsResult> results = saltConnector.collectDiagnosticsResults(Set.of("10.0.0.1"));

        assertEquals(1, results.size());
        assertEquals(OrchestratorDiagnosticsResult.STATUS_ERROR, results.get(0).status());
    }

    private SaltConnector connector() throws Exception {
        GatewayConfig gatewayConfig = GatewayConfig.builder()
                .withConnectionAddress("localhost")
                .withGatewayPort(9443)
                .withProtocol("http")
                .withHostname("localhost")
                .withSaltPassword(PASSWORD)
                .build();
        return new SaltConnector(gatewayConfig, SSLContext.getDefault(), mock(SaltErrorResolver.class), false, false, false,
                SaltConnectorTimeouts.defaults(), executor);
    }

    private DiagnosticsCheck check(String id, String status, String message, List<String> nodes) {
        return new DiagnosticsCheck(id, status, message, nodes);
    }
}
