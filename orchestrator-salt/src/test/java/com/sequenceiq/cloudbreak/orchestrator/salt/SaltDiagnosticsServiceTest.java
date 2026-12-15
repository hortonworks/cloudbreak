package com.sequenceiq.cloudbreak.orchestrator.salt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;

import jakarta.ws.rs.ProcessingException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import com.google.common.collect.ArrayListMultimap;
import com.google.common.collect.Multimap;
import com.sequenceiq.cloudbreak.common.orchestration.Node;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorCancelledException;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorFailedException;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.orchestrator.model.OrchestratorDiagnosticsResult;
import com.sequenceiq.cloudbreak.orchestrator.salt.client.SaltBootstrapDiagnosticsUnsupportedException;
import com.sequenceiq.cloudbreak.orchestrator.salt.client.SaltConnector;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

@ExtendWith(MockitoExtension.class)
class SaltDiagnosticsServiceTest {

    private static final int CONNECT_TIMEOUT_MS = 10_000;

    private static final int READ_TIMEOUT_MS = 30_000;

    private static final OrchestratorDiagnosticsResult PROBLEM =
            new OrchestratorDiagnosticsResult("check", OrchestratorDiagnosticsResult.STATUS_FAIL, "broken", List.of("10.0.0.1"));

    private static final OrchestratorDiagnosticsResult OK =
            new OrchestratorDiagnosticsResult("fine", OrchestratorDiagnosticsResult.STATUS_OK, "all good", List.of());

    @Mock
    private SaltService saltService;

    @Mock
    private SaltConnector saltConnector;

    @InjectMocks
    private SaltDiagnosticsService underTest;

    private GatewayConfig gateway;

    private ListAppender<ILoggingEvent> logAppender;

    @BeforeEach
    void setUp() {
        logAppender = new ListAppender<>();
        logAppender.start();
        ((Logger) LoggerFactory.getLogger(SaltDiagnosticsService.class)).setLevel(Level.DEBUG);
        ((Logger) LoggerFactory.getLogger(SaltDiagnosticsService.class)).addAppender(logAppender);
        gateway = gateway("10.0.0.100", "gateway1.example.com");
        lenient().when(saltService.createSaltConnector(gateway, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)).thenReturn(saltConnector);
    }

    @AfterEach
    void tearDown() {
        Thread.interrupted();
        ((Logger) LoggerFactory.getLogger(SaltDiagnosticsService.class)).detachAppender(logAppender);
    }

    @Test
    void failedNodeFqdnsAreMappedToIpsCaseInsensitivelyThroughHostnameAndDomain() {
        Multimap<String, String> nodesWithErrors = ArrayListMultimap.create();
        nodesWithErrors.put("HOST1.example.com", "error1");
        nodesWithErrors.put("host2.example.com", "error2");
        Exception failure = new CloudbreakOrchestratorFailedException("failed", nodesWithErrors);
        when(saltConnector.collectDiagnosticsResults(Set.of("10.0.0.1", "10.0.0.2", "10.0.0.100"))).thenReturn(List.of(PROBLEM));

        underTest.diagnose("op", List.of(gateway), List.of(node("10.0.0.1", "host1", "example.com"), node("10.0.0.2", "host2", "example.com"),
                node("10.0.0.3", "host3", "example.com")), failure);

        verify(saltConnector).collectDiagnosticsResults(Set.of("10.0.0.1", "10.0.0.2", "10.0.0.100"));
    }

    @Test
    void failedNodeShortHostnameAndIpKeysAreMapped() {
        Multimap<String, String> nodesWithErrors = ArrayListMultimap.create();
        nodesWithErrors.put("host1", "error1");
        nodesWithErrors.put("10.0.0.2", "error2");
        Exception failure = new CloudbreakOrchestratorFailedException("failed", nodesWithErrors);
        when(saltConnector.collectDiagnosticsResults(Set.of("10.0.0.1", "10.0.0.2", "10.0.0.100"))).thenReturn(List.of(PROBLEM));

        underTest.diagnose("op", List.of(gateway), List.of(node("10.0.0.1", "host1", null), node("10.0.0.2", "host2", null),
                node("10.0.0.3", "host3", null)), failure);

        verify(saltConnector).collectDiagnosticsResults(Set.of("10.0.0.1", "10.0.0.2", "10.0.0.100"));
    }

    @Test
    void failedGatewayHostnameIsMappedToThePrivateAddressOfTheGateway() {
        Multimap<String, String> nodesWithErrors = ArrayListMultimap.create();
        nodesWithErrors.put("gateway1.example.com", "error1");
        nodesWithErrors.put("host1", "error2");
        Exception failure = new CloudbreakOrchestratorFailedException("failed", nodesWithErrors);
        when(saltConnector.collectDiagnosticsResults(Set.of("10.0.0.1", "10.0.0.100"))).thenReturn(List.of(PROBLEM));

        underTest.diagnose("op", List.of(gateway), List.of(node("10.0.0.1", "host1", null)), failure);

        verify(saltConnector).collectDiagnosticsResults(Set.of("10.0.0.1", "10.0.0.100"));
    }

    @Test
    void unmatchedNonIpKeysAreDroppedAndUnmatchedIpKeysAreKept() {
        Multimap<String, String> nodesWithErrors = ArrayListMultimap.create();
        nodesWithErrors.put("unknown-host.example.com", "error1");
        nodesWithErrors.put("10.0.0.9", "error2");
        nodesWithErrors.put(" ", "blank");
        nodesWithErrors.put(null, "null");
        Exception failure = new CloudbreakOrchestratorFailedException("failed", nodesWithErrors);
        when(saltConnector.collectDiagnosticsResults(Set.of("10.0.0.9", "10.0.0.100"))).thenReturn(List.of(PROBLEM));

        underTest.diagnose("op", List.of(gateway), List.of(node("10.0.0.1", "host1", null)), failure);

        verify(saltConnector).collectDiagnosticsResults(Set.of("10.0.0.9", "10.0.0.100"));
    }

    @Test
    void unmappedFailedNodesDoNotFallBackToEveryKnownNode() {
        Multimap<String, String> nodesWithErrors = ArrayListMultimap.create();
        nodesWithErrors.put("unknown-host.example.com", "Salt minion is not responding.");
        Exception failure = new CloudbreakOrchestratorFailedException("failed", nodesWithErrors);
        when(saltConnector.collectDiagnosticsResults(Set.of("10.0.0.100"))).thenReturn(List.of(PROBLEM));

        underTest.diagnose("op", List.of(gateway), List.of(node("10.0.0.1", "host1", null), node("10.0.0.2", "host2", null)), failure);

        verify(saltConnector).collectDiagnosticsResults(Set.of("10.0.0.100"));
    }

    @Test
    void hostnameVariantSendsUnmappedFailedFqdnsAndMapsTheGateway() {
        Multimap<String, String> nodesWithErrors = ArrayListMultimap.create();
        nodesWithErrors.put("worker1.example.com", "Salt minion is not responding.");
        nodesWithErrors.put(gateway.getHostname(), "state failed");
        Exception failure = new CloudbreakOrchestratorFailedException("failed", nodesWithErrors);
        when(saltConnector.collectDiagnosticsResults(Set.of("worker1.example.com", "10.0.0.100"))).thenReturn(List.of(PROBLEM));

        underTest.diagnoseByHostnames("op", List.of(gateway), failure);

        verify(saltConnector).collectDiagnosticsResults(Set.of("worker1.example.com", "10.0.0.100"));
    }

    @Test
    void hostnameVariantDiagnosesOnlyTheGatewaysWhenNoNodeFailed() {
        Exception failure = new CloudbreakOrchestratorFailedException("failed");
        when(saltConnector.collectDiagnosticsResults(Set.of("10.0.0.100"))).thenReturn(List.of(PROBLEM));

        underTest.diagnoseByHostnames("op", List.of(gateway), failure);

        verify(saltConnector).collectDiagnosticsResults(Set.of("10.0.0.100"));
    }

    @Test
    void failedNodesOfAWrappedCauseTakePriorityOverKnownNodes() {
        Multimap<String, String> nodesWithErrors = ArrayListMultimap.create();
        nodesWithErrors.put("host2", "error");
        Exception inner = new CloudbreakOrchestratorFailedException("inner", nodesWithErrors);
        Exception failure = new CloudbreakOrchestratorFailedException("outer", new ExecutionException(inner));
        when(saltConnector.collectDiagnosticsResults(Set.of("10.0.0.2", "10.0.0.100"))).thenReturn(List.of(PROBLEM));

        underTest.diagnose("op", List.of(gateway), List.of(node("10.0.0.1", "host1", null), node("10.0.0.2", "host2", null)), failure);

        verify(saltConnector).collectDiagnosticsResults(Set.of("10.0.0.2", "10.0.0.100"));
    }

    @Test
    void onlyTheGatewaysAreDiagnosedWhenNoNodeFailed() {
        when(saltConnector.collectDiagnosticsResults(Set.of("10.0.0.100"))).thenReturn(List.of(PROBLEM));

        underTest.diagnose("op", List.of(gateway), List.of(node("10.0.0.1", "host1", null), node("10.0.0.2", "host2", null)),
                new CloudbreakOrchestratorFailedException("failed"));

        verify(saltConnector).collectDiagnosticsResults(Set.of("10.0.0.100"));
    }

    @Test
    void gatewaysAreAlwaysTargetedAndTheyAreTheLastOnes() {
        GatewayConfig second = gateway("10.0.0.101", "gateway2.example.com");
        lenient().when(saltService.createSaltConnector(second, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)).thenReturn(saltConnector);
        Multimap<String, String> nodesWithErrors = ArrayListMultimap.create();
        nodesWithErrors.put("10.0.0.100", "error");
        nodesWithErrors.put("10.0.0.1", "error");
        when(saltConnector.collectDiagnosticsResults(any())).thenReturn(List.of(PROBLEM));

        underTest.diagnose("op", List.of(gateway, second), List.of(), new CloudbreakOrchestratorFailedException("failed", nodesWithErrors));

        ArgumentCaptor<Collection<String>> captor = ArgumentCaptor.forClass(Collection.class);
        verify(saltConnector).collectDiagnosticsResults(captor.capture());
        assertEquals(List.of("10.0.0.1", "10.0.0.100", "10.0.0.101"), List.copyOf(captor.getValue()));
    }

    @Test
    void primaryGatewayIsTriedFirstAndAFailingGatewayFailsOver() throws Exception {
        GatewayConfig first = gateway("10.0.0.1", "g1");
        GatewayConfig second = gateway("10.0.0.2", "g2");
        SaltConnector firstConnector = connectorFor(first);
        SaltConnector secondConnector = connectorFor(second);
        when(saltService.getPrimaryGatewayConfig(List.of(first, second))).thenReturn(second);
        when(secondConnector.collectDiagnosticsResults(any()))
                .thenReturn(List.of(OrchestratorDiagnosticsResult.error(SaltConnector.DIAGNOSTICS_ERROR_ID, "unreachable")));
        when(firstConnector.collectDiagnosticsResults(any())).thenReturn(List.of(PROBLEM));

        List<OrchestratorDiagnosticsResult> results = underTest.diagnose("op", List.of(first, second), List.of(),
                new CloudbreakOrchestratorFailedException("failed"));

        InOrder inOrder = inOrder(saltService);
        inOrder.verify(saltService).createSaltConnector(second, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        inOrder.verify(saltService).createSaltConnector(first, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        assertEquals(List.of(PROBLEM), results);
    }

    @Test
    void gatewayWithoutConnectorFailsOverAndTheSameGatewayIsTriedOnce() throws Exception {
        GatewayConfig first = gateway("10.0.0.1", "g1");
        GatewayConfig duplicate = gateway("10.0.0.1", "g1");
        GatewayConfig second = gateway("10.0.0.2", "g2");
        SaltConnector secondConnector = connectorFor(second);
        when(saltService.getPrimaryGatewayConfig(any())).thenReturn(first);
        when(saltService.createSaltConnector(first, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)).thenThrow(new IllegalStateException("cannot connect"));
        when(secondConnector.collectDiagnosticsResults(any())).thenReturn(List.of(PROBLEM));

        underTest.diagnose("op", List.of(first, duplicate, second), List.of(), new CloudbreakOrchestratorFailedException("failed"));

        verify(saltService).createSaltConnector(first, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        verify(saltService, never()).createSaltConnector(duplicate, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        verify(secondConnector).collectDiagnosticsResults(Set.of("10.0.0.1", "10.0.0.2"));
    }

    @Test
    void oneMergedErrorIsReturnedWhenAllGatewaysFail() throws Exception {
        GatewayConfig first = gateway("10.0.0.1", "g1");
        GatewayConfig second = gateway("10.0.0.2", "g2");
        GatewayConfig third = gateway("10.0.0.3", "g3");
        SaltConnector firstConnector = connectorFor(first);
        SaltConnector thirdConnector = connectorFor(third);
        when(saltService.getPrimaryGatewayConfig(List.of(first, second, third))).thenReturn(first);
        when(firstConnector.collectDiagnosticsResults(any()))
                .thenReturn(List.of(OrchestratorDiagnosticsResult.error(SaltConnector.DIAGNOSTICS_ERROR_ID, "first failed")));
        when(saltService.createSaltConnector(second, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)).thenThrow(new IllegalStateException("second cannot connect"));
        when(thirdConnector.collectDiagnosticsResults(any())).thenReturn(List.of());

        List<OrchestratorDiagnosticsResult> results = underTest.diagnose("op", List.of(first, second, third), List.of(),
                new CloudbreakOrchestratorFailedException("failed"));

        assertEquals(1, results.size());
        OrchestratorDiagnosticsResult merged = results.get(0);
        assertEquals(SaltConnector.DIAGNOSTICS_ERROR_ID, merged.id());
        assertEquals(OrchestratorDiagnosticsResult.STATUS_ERROR, merged.status());
        assertEquals(List.of("10.0.0.1", "10.0.0.2", "10.0.0.3"), merged.nodes());
        assertEquals("salt-bootstrap diagnostics failed through every gateway: 10.0.0.1: failed to collect diagnostics: first failed; "
                + "10.0.0.2: failed to collect diagnostics: second cannot connect; "
                + "10.0.0.3: failed to collect diagnostics: salt-bootstrap returned no diagnostics results",
                merged.message());
        assertEquals(1, warnMessages().size());
    }

    @Test
    void connectErrorStopsTheFailoverAndTheMergedErrorNamesTheGatewaysTried() throws Exception {
        GatewayConfig first = gateway("10.0.0.1", "g1");
        GatewayConfig second = gateway("10.0.0.2", "g2");
        SaltConnector firstConnector = connectorFor(first);
        when(saltService.getPrimaryGatewayConfig(any())).thenReturn(first);
        when(firstConnector.collectDiagnosticsResults(any())).thenThrow(new ProcessingException("refused", new ConnectException("Connection refused")));

        List<OrchestratorDiagnosticsResult> results = underTest.diagnose("op", List.of(first, second), List.of(),
                new CloudbreakOrchestratorFailedException("failed"));

        verify(saltService, never()).createSaltConnector(second, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        assertEquals(1, results.size());
        assertEquals(List.of("10.0.0.1"), results.get(0).nodes());
        assertEquals("salt-bootstrap diagnostics failed through every gateway: 10.0.0.1: failed to collect diagnostics: refused", results.get(0).message());
        assertEquals(1, logAppender.list.stream().filter(event -> event.getFormattedMessage().contains("the remaining gateways are skipped")).count());
    }

    @Test
    void timeoutsStopTheFailover() throws Exception {
        for (Throwable timeout : List.of(new SocketTimeoutException("Read timed out"), new HttpTimeoutException("request timed out"))) {
            GatewayConfig first = gateway("10.0.0.1", "g1");
            GatewayConfig second = gateway("10.0.0.2", "g2");
            SaltConnector firstConnector = connectorFor(first);
            when(saltService.getPrimaryGatewayConfig(any())).thenReturn(first);
            when(firstConnector.collectDiagnosticsResults(any())).thenThrow(new ProcessingException(timeout));

            List<OrchestratorDiagnosticsResult> results = underTest.diagnose("op", List.of(first, second), List.of(),
                    new CloudbreakOrchestratorFailedException("failed"));

            verify(saltService, never()).createSaltConnector(second, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
            assertEquals(List.of("10.0.0.1"), results.get(0).nodes());
        }
    }

    @Test
    void timeoutAfterAFailedGatewayReportsBothGatewaysAndSkipsTheRest() throws Exception {
        GatewayConfig first = gateway("10.0.0.1", "g1");
        GatewayConfig second = gateway("10.0.0.2", "g2");
        GatewayConfig third = gateway("10.0.0.3", "g3");
        SaltConnector firstConnector = connectorFor(first);
        SaltConnector secondConnector = connectorFor(second);
        when(saltService.getPrimaryGatewayConfig(any())).thenReturn(first);
        when(firstConnector.collectDiagnosticsResults(any())).thenThrow(new IllegalStateException("HTTP 500"));
        when(secondConnector.collectDiagnosticsResults(any())).thenThrow(new ProcessingException(new SocketTimeoutException("Read timed out")));

        List<OrchestratorDiagnosticsResult> results = underTest.diagnose("op", List.of(first, second, third), List.of(),
                new CloudbreakOrchestratorFailedException("failed"));

        verify(saltService, never()).createSaltConnector(third, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        assertEquals(List.of("10.0.0.1", "10.0.0.2"), results.get(0).nodes());
    }

    @Test
    void otherFailuresFailOverToTheNextGateway() throws Exception {
        GatewayConfig first = gateway("10.0.0.1", "g1");
        GatewayConfig second = gateway("10.0.0.2", "g2");
        SaltConnector firstConnector = connectorFor(first);
        SaltConnector secondConnector = connectorFor(second);
        when(saltService.getPrimaryGatewayConfig(any())).thenReturn(first);
        when(firstConnector.collectDiagnosticsResults(any())).thenThrow(new ProcessingException("unauthorized"));
        when(secondConnector.collectDiagnosticsResults(any())).thenReturn(List.of(PROBLEM));

        assertEquals(List.of(PROBLEM), underTest.diagnose("op", List.of(first, second), List.of(), new CloudbreakOrchestratorFailedException("failed")));
    }

    @Test
    void anEmptyResponseIsAFailedAttempt() throws Exception {
        when(saltConnector.collectDiagnosticsResults(any())).thenReturn(List.of());

        List<OrchestratorDiagnosticsResult> results = underTest.diagnose("op", List.of(gateway), List.of(), new CloudbreakOrchestratorFailedException("failed"));

        assertEquals(1, results.size());
        assertEquals(SaltConnector.DIAGNOSTICS_ERROR_ID, results.get(0).id());
        assertTrue(results.get(0).message().contains("salt-bootstrap returned no diagnostics results"));
    }

    @Test
    void theConnectorIsCreatedWithExplicitTimeouts() {
        when(saltConnector.collectDiagnosticsResults(any())).thenReturn(List.of(PROBLEM));

        underTest.diagnose("op", List.of(gateway), List.of(), new CloudbreakOrchestratorFailedException("failed"));

        verify(saltService).createSaltConnector(gateway, 10_000, 30_000);
    }

    @Test
    void theOrderOfTheArgumentIsKeptWhenThePrimaryGatewayCannotBeResolved() throws Exception {
        for (Exception primaryFailure : List.of(new CloudbreakOrchestratorFailedException("No primary gateway specified"), new NullPointerException())) {
            GatewayConfig first = gateway("10.0.0.1", "g1");
            GatewayConfig second = gateway("10.0.0.2", "g2");
            SaltConnector firstConnector = connectorFor(first);
            when(saltService.getPrimaryGatewayConfig(List.of(first, second))).thenThrow(primaryFailure);
            when(firstConnector.collectDiagnosticsResults(any())).thenReturn(List.of(PROBLEM));

            assertEquals(List.of(PROBLEM), underTest.diagnose("op", List.of(first, second), List.of(), new CloudbreakOrchestratorFailedException("failed")));

            verify(saltService, never()).createSaltConnector(second, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        }
    }

    @Test
    void gatewaysAreDeduplicatedByPrivatePublicOrConnectionAddress() throws Exception {
        GatewayConfig publicOne = addressedGateway(null, "1.1.1.1", null);
        GatewayConfig publicTwo = addressedGateway(null, "1.1.1.1", null);
        GatewayConfig connectionOne = addressedGateway(null, null, "conn");
        GatewayConfig connectionTwo = addressedGateway(null, null, "conn");
        GatewayConfig noAddress = addressedGateway(null, null, null);
        GatewayConfig otherNoAddress = addressedGateway(null, null, null);
        SaltConnector connector = mock(SaltConnector.class);
        lenient().when(saltService.createSaltConnector(any(GatewayConfig.class), anyInt(), anyInt())).thenReturn(connector);
        when(connector.collectDiagnosticsResults(any())).thenThrow(new IllegalStateException("failed"));

        Multimap<String, String> nodesWithErrors = ArrayListMultimap.create();
        nodesWithErrors.put("10.0.0.9", "error");

        underTest.diagnose("op", List.of(publicOne, publicTwo, connectionOne, connectionTwo, noAddress, otherNoAddress), List.of(),
                new CloudbreakOrchestratorFailedException("failed", nodesWithErrors));

        verify(saltService).createSaltConnector(publicOne, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        verify(saltService).createSaltConnector(connectionOne, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        verify(saltService).createSaltConnector(noAddress, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        verify(saltService).createSaltConnector(otherNoAddress, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        verify(saltService, never()).createSaltConnector(publicTwo, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        verify(saltService, never()).createSaltConnector(connectionTwo, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
    }

    private GatewayConfig addressedGateway(String privateAddress, String publicAddress, String connectionAddress) {
        GatewayConfig gatewayConfig = mock(GatewayConfig.class);
        lenient().when(gatewayConfig.getPrivateAddress()).thenReturn(privateAddress);
        lenient().when(gatewayConfig.getPublicAddress()).thenReturn(publicAddress);
        lenient().when(gatewayConfig.getConnectionAddress()).thenReturn(connectionAddress);
        return gatewayConfig;
    }

    @Test
    void unsupportedGatewayStopsAtOnceAndReturnsNothing() throws Exception {
        GatewayConfig first = gateway("10.0.0.1", "g1");
        GatewayConfig second = gateway("10.0.0.2", "g2");
        SaltConnector firstConnector = connectorFor(first);
        when(saltService.getPrimaryGatewayConfig(any())).thenReturn(first);
        when(firstConnector.collectDiagnosticsResults(any())).thenThrow(new SaltBootstrapDiagnosticsUnsupportedException("404"));

        List<OrchestratorDiagnosticsResult> results = underTest.diagnose("op", List.of(first, second), List.of(),
                new CloudbreakOrchestratorFailedException("failed"));

        verify(saltService, never()).createSaltConnector(second, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        assertTrue(results.isEmpty());
        assertTrue(warnMessages().isEmpty());
        assertEquals(1, logAppender.list.stream().filter(event -> event.getFormattedMessage().contains("does not support diagnostics")).count());
    }

    @Test
    void cancelledOperationIsNotDiagnosed() {
        Exception failure = new CloudbreakOrchestratorFailedException("failed", new CloudbreakOrchestratorCancelledException("cancelled"));

        assertTrue(underTest.diagnose("op", List.of(gateway), List.of(), failure).isEmpty());

        verifyNoInteractions(saltService, saltConnector);
    }

    @Test
    void interruptedOperationIsNotDiagnosed() {
        Exception failure = new CloudbreakOrchestratorFailedException("failed", new InterruptedException("interrupted"));

        assertTrue(underTest.diagnose("op", List.of(gateway), List.of(), failure).isEmpty());

        verifyNoInteractions(saltService, saltConnector);
    }

    @Test
    void interruptFlagStopsBeforeTheNextGatewayAndStaysSet() throws Exception {
        GatewayConfig first = gateway("10.0.0.1", "g1");
        GatewayConfig second = gateway("10.0.0.2", "g2");
        SaltConnector firstConnector = connectorFor(first);
        when(saltService.getPrimaryGatewayConfig(any())).thenReturn(first);
        when(firstConnector.collectDiagnosticsResults(any())).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            return List.of(OrchestratorDiagnosticsResult.error(SaltConnector.DIAGNOSTICS_ERROR_ID, "failed"));
        });

        List<OrchestratorDiagnosticsResult> results = underTest.diagnose("op", List.of(first, second), List.of(),
                new CloudbreakOrchestratorFailedException("failed"));

        assertTrue(Thread.currentThread().isInterrupted());
        verify(saltService, never()).createSaltConnector(second, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        assertTrue(results.isEmpty());
    }

    @Test
    void alreadyInterruptedThreadIsNotDiagnosedAndStaysInterrupted() {
        Thread.currentThread().interrupt();

        assertTrue(underTest.diagnose("op", List.of(gateway), List.of(), new CloudbreakOrchestratorFailedException("failed")).isEmpty());

        assertTrue(Thread.currentThread().isInterrupted());
        verify(saltService, never()).createSaltConnector(any(GatewayConfig.class), anyInt(), anyInt());
    }

    @Test
    void noGatewayMeansNoDiagnostics() {
        assertTrue(underTest.diagnose("op", List.of(), List.of(), new CloudbreakOrchestratorFailedException("failed")).isEmpty());
        assertTrue(underTest.diagnose("op", null, null, new CloudbreakOrchestratorFailedException("failed")).isEmpty());

        verifyNoInteractions(saltConnector);
    }

    @Test
    void diagnoseNeverThrows() {
        when(saltConnector.collectDiagnosticsResults(any())).thenReturn(List.of(PROBLEM));
        CloudbreakOrchestratorFailedException failure = new CloudbreakOrchestratorFailedException("failed");

        assertFalse(underTest.diagnose("op", Arrays.asList(gateway, null), List.of(), failure).isEmpty());
        assertFalse(underTest.diagnose("op", List.of(gateway), List.of(), null).isEmpty());
        assertFalse(underTest.diagnose("op", List.of(gateway), List.of(), failure).isEmpty());
    }

    @Test
    void resultsAreReturnedAndTheFailureIsNotChanged() {
        CloudbreakOrchestratorFailedException inner = new CloudbreakOrchestratorFailedException("inner");
        CloudbreakOrchestratorFailedException outer = new CloudbreakOrchestratorFailedException("outer", inner);
        when(saltConnector.collectDiagnosticsResults(any())).thenReturn(List.of(OK, PROBLEM));

        List<OrchestratorDiagnosticsResult> results = underTest.diagnose("op", List.of(gateway), List.of(), new RuntimeException(outer));

        assertEquals(List.of(OK, PROBLEM), results);
        assertEquals(0, outer.getSuppressed().length);
        assertEquals(0, inner.getSuppressed().length);
        assertEquals("outer", outer.getMessage());
    }

    @Test
    void resultsAreReturnedForNonOrchestratorFailures() {
        IllegalStateException failure = new IllegalStateException("failed");
        when(saltConnector.collectDiagnosticsResults(any())).thenReturn(List.of(PROBLEM));

        List<OrchestratorDiagnosticsResult> results = underTest.diagnose("op", List.of(gateway), List.of(), failure);

        assertEquals(List.of(PROBLEM), results);
        assertEquals(0, failure.getSuppressed().length);
    }

    @Test
    void problemsAreLoggedOnceAtWarnAndNoProblemsAtInfo() {
        when(saltConnector.collectDiagnosticsResults(any())).thenReturn(List.of(OK, PROBLEM));
        underTest.diagnose("op", List.of(gateway), List.of(), new CloudbreakOrchestratorFailedException("failed"));

        assertEquals(1, warnMessages().size());
        assertTrue(warnMessages().get(0).startsWith("Salt operation op failed, diagnostics found problems: "), warnMessages().get(0));

        when(saltConnector.collectDiagnosticsResults(any())).thenReturn(List.of(OK));
        underTest.diagnose("op", List.of(gateway), List.of(), new CloudbreakOrchestratorFailedException("failed"));

        assertEquals(1, warnMessages().size());
        assertEquals(1, logAppender.list.stream().filter(event -> event.getLevel() == Level.INFO
                && event.getFormattedMessage().equals("Salt operation op failed, diagnostics found no problems, number of results: 1")).count());
    }

    private List<String> warnMessages() {
        return logAppender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .filter(message -> message.contains("diagnostics found problems: "))
                .toList();
    }

    private GatewayConfig gateway(String privateAddress, String hostname) {
        GatewayConfig gatewayConfig = mock(GatewayConfig.class);
        lenient().when(gatewayConfig.getPrivateAddress()).thenReturn(privateAddress);
        lenient().when(gatewayConfig.getHostname()).thenReturn(hostname);
        lenient().when(gatewayConfig.isIdentifiedBy(anyString())).thenAnswer(invocation -> ((String) invocation.getArgument(0)).equalsIgnoreCase(hostname));
        return gatewayConfig;
    }

    private SaltConnector connectorFor(GatewayConfig gatewayConfig) {
        SaltConnector connector = mock(SaltConnector.class);
        lenient().when(saltService.createSaltConnector(gatewayConfig, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)).thenReturn(connector);
        return connector;
    }

    private Node node(String privateIp, String hostname, String domain) {
        return new Node(privateIp, null, "i-" + privateIp, "t", hostname, domain, "group");
    }
}
