package com.sequenceiq.cloudbreak.orchestrator.salt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.google.common.collect.ArrayListMultimap;
import com.sequenceiq.cloudbreak.common.exception.CloudbreakServiceException;
import com.sequenceiq.cloudbreak.common.orchestration.Node;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorException;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorFailedException;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorInProgressException;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorMinionRestartRequiredException;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorTimeoutException;
import com.sequenceiq.cloudbreak.orchestrator.exception.OrchestratorDiagnosticsReportException;
import com.sequenceiq.cloudbreak.orchestrator.host.OrchestratorDiagnosticsContext;
import com.sequenceiq.cloudbreak.orchestrator.host.OrchestratorGrainRunnerParams;
import com.sequenceiq.cloudbreak.orchestrator.host.OrchestratorRunParams;
import com.sequenceiq.cloudbreak.orchestrator.host.OrchestratorStateParams;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.orchestrator.model.OrchestratorDiagnosticsResult;

@ExtendWith(MockitoExtension.class)
class SaltOrchestratorDiagnosticsAspectTest {

    private static final List<OrchestratorDiagnosticsResult> RESULTS = List.of(
            new OrchestratorDiagnosticsResult("check", OrchestratorDiagnosticsResult.STATUS_FAIL, "broken", List.of("10.0.0.1")));

    @Mock
    private SaltDiagnosticsService saltDiagnosticsService;

    @Mock
    private ProceedingJoinPoint joinPoint;

    @Mock
    private MethodSignature signature;

    @Mock
    private GatewayConfig gatewayConfig;

    @Mock
    private GatewayConfig otherGatewayConfig;

    @InjectMocks
    private SaltOrchestratorDiagnosticsAspect underTest;

    @BeforeEach
    void setUp() {
        lenient().when(joinPoint.getSignature()).thenReturn(signature);
        lenient().doReturn(SaltOrchestrator.class).when(signature).getDeclaringType();
        lenient().when(signature.getName()).thenReturn("operation");
    }

    @Test
    void successDoesNotDiagnose() throws Throwable {
        when(joinPoint.proceed()).thenReturn("result");

        assertEquals("result", underTest.diagnoseOnFailure(joinPoint));

        verifyNoInteractions(saltDiagnosticsService);
    }

    @Test
    void failureWithoutResultsIsRethrownAsTheSameInstance() throws Throwable {
        method("declaresOrchestratorException");
        CloudbreakOrchestratorFailedException failure = new CloudbreakOrchestratorFailedException("failed");
        when(joinPoint.proceed()).thenThrow(failure);
        when(joinPoint.getArgs()).thenReturn(new Object[]{List.of(gatewayConfig), Set.of()});
        when(saltDiagnosticsService.diagnose(any(), anyList(), anyCollection(), any())).thenReturn(List.of());

        Exception thrown = assertThrows(CloudbreakOrchestratorFailedException.class, () -> underTest.diagnoseOnFailure(joinPoint));

        assertSame(failure, thrown);
    }

    @Test
    void timeoutGetsTheReportAsSuppressedAndTheSameInstanceIsRethrown() throws Throwable {
        method("declaresOrchestratorException");
        CloudbreakOrchestratorTimeoutException original = new CloudbreakOrchestratorTimeoutException("timed out", 30L);
        IllegalArgumentException suppressed = new IllegalArgumentException("suppressed");
        original.addSuppressed(suppressed);
        when(joinPoint.proceed()).thenThrow(original);
        when(joinPoint.getArgs()).thenReturn(new Object[]{gatewayConfig, Set.of()});
        when(saltDiagnosticsService.diagnose(any(), anyList(), anyCollection(), any())).thenReturn(RESULTS);

        CloudbreakOrchestratorTimeoutException thrown = assertThrows(CloudbreakOrchestratorTimeoutException.class,
                () -> underTest.diagnoseOnFailure(joinPoint));

        assertSame(original, thrown);
        assertEquals(2, thrown.getSuppressed().length);
        assertSame(suppressed, thrown.getSuppressed()[0]);
        assertInstanceOf(OrchestratorDiagnosticsReportException.class, thrown.getSuppressed()[1]);
    }

    @Test
    void failedExceptionGetsTheReportAsSuppressedAndTheSameInstanceIsRethrown() throws Throwable {
        method("declaresOrchestratorException");
        CloudbreakOrchestratorFailedException original = new CloudbreakOrchestratorFailedException("failed");
        when(joinPoint.proceed()).thenThrow(original);
        when(joinPoint.getArgs()).thenReturn(new Object[]{gatewayConfig, Set.of()});
        when(saltDiagnosticsService.diagnose(any(), anyList(), anyCollection(), any())).thenReturn(RESULTS);

        CloudbreakOrchestratorFailedException thrown = assertThrows(CloudbreakOrchestratorFailedException.class,
                () -> underTest.diagnoseOnFailure(joinPoint));

        assertSame(original, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertInstanceOf(OrchestratorDiagnosticsReportException.class, thrown.getSuppressed()[0]);
        assertTrue(thrown.getSuppressed()[0].getMessage().contains("check [fail] broken nodes=[10.0.0.1]"));
    }

    @Test
    void runtimeExceptionGetsTheReportEvenWhenTheMethodDeclaresNoCompatibleType() throws Throwable {
        method("declaresTimeoutOnly");
        CloudbreakServiceException original = new CloudbreakServiceException("boom");
        when(joinPoint.proceed()).thenThrow(original);
        when(joinPoint.getArgs()).thenReturn(new Object[]{gatewayConfig, Set.of()});
        when(saltDiagnosticsService.diagnose(any(), anyList(), anyCollection(), any())).thenReturn(RESULTS);

        CloudbreakServiceException thrown = assertThrows(CloudbreakServiceException.class, () -> underTest.diagnoseOnFailure(joinPoint));

        assertSame(original, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertInstanceOf(OrchestratorDiagnosticsReportException.class, thrown.getSuppressed()[0]);
    }

    @Test
    void otherOrchestratorExceptionsKeepTheirTypeAndGetTheReport() throws Throwable {
        method("declaresOrchestratorException");
        for (CloudbreakOrchestratorException original : List.of(
                new CloudbreakOrchestratorMinionRestartRequiredException("restart", Set.of("host1")),
                new CloudbreakOrchestratorInProgressException("in progress", ArrayListMultimap.create()))) {
            doThrow(original).when(joinPoint).proceed();
            when(joinPoint.getArgs()).thenReturn(new Object[]{gatewayConfig, Set.of()});
            when(saltDiagnosticsService.diagnose(any(), anyList(), anyCollection(), any())).thenReturn(RESULTS);

            CloudbreakOrchestratorException thrown = assertThrows(CloudbreakOrchestratorException.class, () -> underTest.diagnoseOnFailure(joinPoint));

            assertSame(original, thrown);
            assertEquals(1, thrown.getSuppressed().length);
            assertInstanceOf(OrchestratorDiagnosticsReportException.class, thrown.getSuppressed()[0]);
        }
    }

    @Test
    void anExceptionWithSuppressionDisabledIsRethrownUnchanged() throws Throwable {
        method("declaresOrchestratorException");
        RuntimeException original = new RuntimeException("boom", null, false, false) {
        };
        when(joinPoint.proceed()).thenThrow(original);
        when(joinPoint.getArgs()).thenReturn(new Object[]{gatewayConfig, Set.of()});
        when(saltDiagnosticsService.diagnose(any(), anyList(), anyCollection(), any())).thenReturn(RESULTS);

        RuntimeException thrown = assertThrows(RuntimeException.class, () -> underTest.diagnoseOnFailure(joinPoint));

        assertSame(original, thrown);
        assertEquals(0, thrown.getSuppressed().length);
    }

    @Test
    void gatewaysAndNodesAreFoundInMixedArguments() throws Throwable {
        method("mixedArguments");
        Node node1 = node("10.0.0.1");
        Node node2 = node("10.0.0.2");
        CloudbreakOrchestratorFailedException original = new CloudbreakOrchestratorFailedException("failed");
        when(joinPoint.proceed()).thenThrow(original);
        when(joinPoint.getArgs()).thenReturn(new Object[]{otherGatewayConfig, List.of(gatewayConfig, otherGatewayConfig), Set.of(node1), "text",
                List.of(node2), null});
        when(saltDiagnosticsService.diagnose(any(), anyList(), anyCollection(), any())).thenReturn(List.of());

        assertThrows(CloudbreakOrchestratorFailedException.class, () -> underTest.diagnoseOnFailure(joinPoint));

        ArgumentCaptor<List<GatewayConfig>> gateways = ArgumentCaptor.captor();
        ArgumentCaptor<Collection<Node>> nodes = ArgumentCaptor.captor();
        verify(saltDiagnosticsService).diagnose(eq("SaltOrchestrator.operation"), gateways.capture(), nodes.capture(), eq(original));
        // no de-duplication in the aspect, the service does it
        assertEquals(List.of(otherGatewayConfig, gatewayConfig, otherGatewayConfig), gateways.getValue());
        assertEquals(Set.of(node1, node2), Set.copyOf(nodes.getValue()));
    }

    @Test
    void paramsArgumentsContributeGatewaysAndNodes() throws Throwable {
        method("grainRunnerAndRunParams");
        Node grainNode = node("10.0.0.1");
        Node runNode = node("10.0.0.2");
        OrchestratorGrainRunnerParams grainRunnerParams = new OrchestratorGrainRunnerParams();
        grainRunnerParams.setPrimaryGatewayConfig(gatewayConfig);
        grainRunnerParams.setAllNodes(Set.of(grainNode));
        OrchestratorRunParams runParams = new OrchestratorRunParams(Set.of(runNode), List.of(otherGatewayConfig), "command", "error");
        CloudbreakOrchestratorFailedException original = new CloudbreakOrchestratorFailedException("failed");
        when(joinPoint.proceed()).thenThrow(original);
        when(joinPoint.getArgs()).thenReturn(new Object[]{grainRunnerParams, runParams});
        when(saltDiagnosticsService.diagnose(any(), anyList(), anyCollection(), any())).thenReturn(List.of());

        assertThrows(CloudbreakOrchestratorFailedException.class, () -> underTest.diagnoseOnFailure(joinPoint));

        ArgumentCaptor<List<GatewayConfig>> gateways = ArgumentCaptor.captor();
        ArgumentCaptor<Collection<Node>> nodes = ArgumentCaptor.captor();
        verify(saltDiagnosticsService).diagnose(eq("SaltOrchestrator.operation"), gateways.capture(), nodes.capture(), eq(original));
        assertEquals(List.of(gatewayConfig, otherGatewayConfig), gateways.getValue());
        assertEquals(Set.of(grainNode, runNode), Set.copyOf(nodes.getValue()));
    }

    @Test
    void stateParamsAreDiagnosedByTheirHostnames() throws Throwable {
        method("stateParams");
        OrchestratorStateParams stateParams = new OrchestratorStateParams();
        stateParams.setPrimaryGatewayConfig(gatewayConfig);
        stateParams.setTargetHostNames(Set.of("host1.example.com"));
        CloudbreakOrchestratorFailedException original = new CloudbreakOrchestratorFailedException("failed");
        when(joinPoint.proceed()).thenThrow(original);
        when(joinPoint.getArgs()).thenReturn(new Object[]{stateParams});
        when(saltDiagnosticsService.diagnoseByHostnames(any(), anyList(), any())).thenReturn(RESULTS);

        CloudbreakOrchestratorFailedException thrown = assertThrows(CloudbreakOrchestratorFailedException.class,
                () -> underTest.diagnoseOnFailure(joinPoint));

        assertSame(original, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        verify(saltDiagnosticsService).diagnoseByHostnames("SaltOrchestrator.operation", List.of(gatewayConfig), original);
        verify(saltDiagnosticsService, never()).diagnose(any(), anyList(), anyCollection(), any());
    }

    @Test
    void disabledStateParamsAreNotDiagnosed() throws Throwable {
        method("stateParams");
        OrchestratorStateParams stateParams = new OrchestratorStateParams();
        stateParams.setPrimaryGatewayConfig(gatewayConfig);
        stateParams.setTargetHostNames(Set.of("host1.example.com"));
        stateParams.setDiagnosticsDisabled(true);
        CloudbreakOrchestratorFailedException original = new CloudbreakOrchestratorFailedException("failed");
        when(joinPoint.proceed()).thenThrow(original);
        when(joinPoint.getArgs()).thenReturn(new Object[]{stateParams});

        Exception thrown = assertThrows(CloudbreakOrchestratorFailedException.class, () -> underTest.diagnoseOnFailure(joinPoint));

        assertSame(original, thrown);
        verifyNoInteractions(saltDiagnosticsService);
    }

    @Test
    void annotatedTargetsParameterIsDiagnosedByHostnames() throws Throwable {
        method("annotatedTargets");
        CloudbreakOrchestratorFailedException original = new CloudbreakOrchestratorFailedException("failed");
        when(joinPoint.proceed()).thenThrow(original);
        when(joinPoint.getArgs()).thenReturn(new Object[]{gatewayConfig, Set.of("other"), Set.of("host1.example.com")});
        when(saltDiagnosticsService.diagnoseByHostnames(any(), anyList(), any())).thenReturn(List.of());

        assertThrows(CloudbreakOrchestratorFailedException.class, () -> underTest.diagnoseOnFailure(joinPoint));

        verify(saltDiagnosticsService).diagnoseByHostnames("SaltOrchestrator.operation", List.of(gatewayConfig), original);
        verify(saltDiagnosticsService, never()).diagnose(any(), anyList(), anyCollection(), any());
    }

    @Test
    void onlyTheOutermostCallDiagnoses() throws Throwable {
        method("declaresOrchestratorException");
        ProceedingJoinPoint innerJoinPoint = mock(ProceedingJoinPoint.class);
        CloudbreakOrchestratorFailedException original = new CloudbreakOrchestratorFailedException("failed");
        when(innerJoinPoint.proceed()).thenThrow(original);
        when(joinPoint.proceed()).thenAnswer(invocation -> underTest.diagnoseOnFailure(innerJoinPoint));
        when(joinPoint.getArgs()).thenReturn(new Object[]{gatewayConfig, Set.of()});
        when(saltDiagnosticsService.diagnose(any(), anyList(), anyCollection(), any())).thenReturn(RESULTS);

        CloudbreakOrchestratorFailedException thrown = assertThrows(CloudbreakOrchestratorFailedException.class,
                () -> underTest.diagnoseOnFailure(joinPoint));

        verify(saltDiagnosticsService).diagnose(any(), anyList(), anyCollection(), eq(original));
    }

    @Test
    void theDepthGuardIsResetAfterTheCall() throws Throwable {
        method("declaresOrchestratorException");
        when(joinPoint.proceed()).thenThrow(new CloudbreakOrchestratorFailedException("failed"));
        when(joinPoint.getArgs()).thenReturn(new Object[]{gatewayConfig, Set.of()});
        when(saltDiagnosticsService.diagnose(any(), anyList(), anyCollection(), any())).thenReturn(List.of());

        assertThrows(CloudbreakOrchestratorFailedException.class, () -> underTest.diagnoseOnFailure(joinPoint));
        assertThrows(CloudbreakOrchestratorFailedException.class, () -> underTest.diagnoseOnFailure(joinPoint));

        verify(saltDiagnosticsService, times(2)).diagnose(any(), anyList(), anyCollection(), any());
    }

    @Test
    void aFailingDiagnosisRethrowsTheOriginal() throws Throwable {
        method("declaresOrchestratorException");
        CloudbreakOrchestratorFailedException original = new CloudbreakOrchestratorFailedException("failed");
        when(joinPoint.proceed()).thenThrow(original);
        when(joinPoint.getArgs()).thenReturn(new Object[]{gatewayConfig, Set.of()});
        when(saltDiagnosticsService.diagnose(any(), anyList(), anyCollection(), any()))
                .thenThrow(new IllegalStateException("diagnosis failed"));

        Exception thrown = assertThrows(CloudbreakOrchestratorFailedException.class, () -> underTest.diagnoseOnFailure(joinPoint));

        assertSame(original, thrown);
    }

    @Test
    void flaggedMethodWithAnUnresponsiveMinionIsDiagnosedAndTheResultIsReturnedUnchanged() throws Throwable {
        method("flaggedCommand");
        Node node = node("10.0.0.1");
        Map<String, String> hostOutputs = hostOutputs(new LinkedHashMap<>(Map.of("host1.example.com", "ok")), "host2.example.com", unresponsive());
        when(joinPoint.proceed()).thenReturn(hostOutputs);
        when(joinPoint.getArgs()).thenReturn(new Object[]{gatewayConfig, Set.of(node)});
        when(saltDiagnosticsService.diagnose(any(), anyList(), anyCollection(), any())).thenReturn(RESULTS);

        Object result = underTest.diagnoseOnFailure(joinPoint);

        assertSame(hostOutputs, result);
        ArgumentCaptor<Exception> failure = ArgumentCaptor.captor();
        verify(saltDiagnosticsService, times(1)).diagnose(eq("SaltOrchestrator.operation"), eq(List.of(gatewayConfig)), eq(List.of(node)),
                failure.capture());
        assertInstanceOf(CloudbreakOrchestratorFailedException.class, failure.getValue());
        assertEquals(Set.of("host2.example.com"), ((CloudbreakOrchestratorException) failure.getValue()).getNodesWithErrors().keySet());
        assertEquals(List.of(SaltOrchestrator.UNRESPONSIVE_MINION_MSG),
                List.copyOf(((CloudbreakOrchestratorException) failure.getValue()).getNodesWithErrors().get("host2.example.com")));
        verify(saltDiagnosticsService, never()).diagnoseByHostnames(any(), anyList(), any());
    }

    @Test
    void unflaggedMethodWithAnUnresponsiveMinionIsNotDiagnosed() throws Throwable {
        method("unflaggedCommand");
        Map<String, String> hostOutputs = Map.of("host1.example.com", unresponsive());
        when(joinPoint.proceed()).thenReturn(hostOutputs);

        assertSame(hostOutputs, underTest.diagnoseOnFailure(joinPoint));

        verifyNoInteractions(saltDiagnosticsService);
    }

    @Test
    void flaggedMethodWithACleanResultIsNotDiagnosed() throws Throwable {
        method("flaggedCommand");
        Map<String, String> hostOutputs = Map.of("host1.example.com", "ok", "host2.example.com", "done");
        when(joinPoint.proceed()).thenReturn(hostOutputs);

        assertSame(hostOutputs, underTest.diagnoseOnFailure(joinPoint));

        verifyNoInteractions(saltDiagnosticsService);
    }

    @Test
    void aFailingDiagnosisOfTheResultStillReturnsTheResult() throws Throwable {
        method("flaggedCommand");
        Map<String, String> hostOutputs = Map.of("host1.example.com", unresponsive());
        when(joinPoint.proceed()).thenReturn(hostOutputs);
        Node node = node("10.0.0.1");
        when(joinPoint.getArgs()).thenReturn(new Object[]{gatewayConfig, Set.of(node)});
        when(saltDiagnosticsService.diagnose(any(), anyList(), anyCollection(), any())).thenThrow(new IllegalStateException("diagnosis failed"));

        assertSame(hostOutputs, underTest.diagnoseOnFailure(joinPoint));

        verify(saltDiagnosticsService).diagnose(any(), anyList(), anyCollection(), any());
    }

    @Test
    void onlyTheOutermostFlaggedCallChecksTheResult() throws Throwable {
        method("flaggedCommand");
        ProceedingJoinPoint innerJoinPoint = mock(ProceedingJoinPoint.class);
        Map<String, String> hostOutputs = Map.of("host1.example.com", unresponsive());
        when(innerJoinPoint.proceed()).thenReturn(hostOutputs);
        when(joinPoint.proceed()).thenAnswer(invocation -> underTest.diagnoseOnFailure(innerJoinPoint));
        Node node = node("10.0.0.1");
        when(joinPoint.getArgs()).thenReturn(new Object[]{gatewayConfig, Set.of(node)});
        when(saltDiagnosticsService.diagnose(any(), anyList(), anyCollection(), any())).thenReturn(RESULTS);

        assertSame(hostOutputs, underTest.diagnoseOnFailure(joinPoint));

        verify(saltDiagnosticsService, times(1)).diagnose(any(), anyList(), anyCollection(), any());
    }

    @Test
    void textualJsonNodeValuesAreChecked() throws Throwable {
        method("flaggedJsonCommand");
        Map<String, JsonNode> hostOutputs = new LinkedHashMap<>();
        hostOutputs.put("host1.example.com", TextNode.valueOf("ok"));
        hostOutputs.put("host2.example.com", TextNode.valueOf(unresponsive()));
        hostOutputs.put("host3.example.com", null);
        when(joinPoint.proceed()).thenReturn(hostOutputs);
        Node node = node("10.0.0.1");
        when(joinPoint.getArgs()).thenReturn(new Object[]{gatewayConfig, Set.of(node)});
        when(saltDiagnosticsService.diagnose(any(), anyList(), anyCollection(), any())).thenReturn(List.of());

        assertSame(hostOutputs, underTest.diagnoseOnFailure(joinPoint));

        ArgumentCaptor<CloudbreakOrchestratorException> failure = ArgumentCaptor.captor();
        verify(saltDiagnosticsService).diagnose(any(), anyList(), anyCollection(), failure.capture());
        assertEquals(Set.of("host2.example.com"), failure.getValue().getNodesWithErrors().keySet());
    }

    @Test
    void withoutKnownNodesTheUnresponsiveMinionsAreDiagnosedByHostnames() throws Throwable {
        method("flaggedCommandWithoutNodes");
        Map<String, String> hostOutputs = Map.of("host1.example.com", unresponsive());
        when(joinPoint.proceed()).thenReturn(hostOutputs);
        when(joinPoint.getArgs()).thenReturn(new Object[]{gatewayConfig, "command"});
        when(saltDiagnosticsService.diagnoseByHostnames(any(), anyList(), any())).thenReturn(RESULTS);

        assertSame(hostOutputs, underTest.diagnoseOnFailure(joinPoint));

        ArgumentCaptor<CloudbreakOrchestratorException> failure = ArgumentCaptor.captor();
        verify(saltDiagnosticsService).diagnoseByHostnames(eq("SaltOrchestrator.operation"), eq(List.of(gatewayConfig)), failure.capture());
        assertEquals(Set.of("host1.example.com"), failure.getValue().getNodesWithErrors().keySet());
        verify(saltDiagnosticsService, never()).diagnose(any(), anyList(), anyCollection(), any());
    }

    @Test
    void disabledStateParamsAreNotDiagnosedWhenTheResultHasAnUnresponsiveMinion() throws Throwable {
        method("flaggedStateParams");
        OrchestratorStateParams stateParams = new OrchestratorStateParams();
        stateParams.setPrimaryGatewayConfig(gatewayConfig);
        stateParams.setDiagnosticsDisabled(true);
        Map<String, String> hostOutputs = Map.of("host1.example.com", unresponsive());
        when(joinPoint.proceed()).thenReturn(hostOutputs);
        when(joinPoint.getArgs()).thenReturn(new Object[]{stateParams});

        assertSame(hostOutputs, underTest.diagnoseOnFailure(joinPoint));

        verifyNoInteractions(saltDiagnosticsService);
    }

    @Test
    void failureInADisabledScopeIsNotDiagnosedAndRethrownUnchanged() throws Throwable {
        CloudbreakOrchestratorFailedException original = new CloudbreakOrchestratorFailedException("failed");
        when(joinPoint.proceed()).thenThrow(original);

        CloudbreakOrchestratorFailedException thrown = assertThrows(CloudbreakOrchestratorFailedException.class,
                () -> diagnoseInADisabledScope());

        assertSame(original, thrown);
        assertEquals(0, thrown.getSuppressed().length);
        verifyNoInteractions(saltDiagnosticsService);
    }

    @Test
    void unresponsiveMinionInADisabledScopeIsNotDiagnosedAndTheResultIsUnchanged() throws Throwable {
        Map<String, String> hostOutputs = Map.of("host1.example.com", unresponsive());
        when(joinPoint.proceed()).thenReturn(hostOutputs);

        Object result = diagnoseInADisabledScope();

        assertSame(hostOutputs, result);
        verifyNoInteractions(saltDiagnosticsService);
    }

    @Test
    void failureAfterADisabledScopeIsDiagnosedAgain() throws Throwable {
        method("declaresOrchestratorException");
        OrchestratorDiagnosticsContext.withoutDiagnostics(() -> "done");
        when(joinPoint.proceed()).thenThrow(new CloudbreakOrchestratorFailedException("failed"));
        when(joinPoint.getArgs()).thenReturn(new Object[]{gatewayConfig, Set.of()});
        when(saltDiagnosticsService.diagnose(any(), anyList(), anyCollection(), any())).thenReturn(List.of());

        assertThrows(CloudbreakOrchestratorFailedException.class, () -> underTest.diagnoseOnFailure(joinPoint));

        verify(saltDiagnosticsService).diagnose(any(), anyList(), anyCollection(), any());
    }

    private Object diagnoseInADisabledScope() throws Exception {
        return OrchestratorDiagnosticsContext.withoutDiagnostics(() -> {
            try {
                return underTest.diagnoseOnFailure(joinPoint);
            } catch (Exception e) {
                throw e;
            } catch (Throwable t) {
                throw new AssertionError(t);
            }
        });
    }

    private String unresponsive() {
        return SaltOrchestrator.UNRESPONSIVE_MINION_MSG + ". [No response]\nThe minions may not have all finished running";
    }

    private Map<String, String> hostOutputs(Map<String, String> outputs, String host, String output) {
        outputs.put(host, output);
        return outputs;
    }

    private void method(String name) {
        Method method = null;
        for (Method candidate : AnnotatedMethods.class.getDeclaredMethods()) {
            if (candidate.getName().equals(name)) {
                method = candidate;
            }
        }
        when(signature.getMethod()).thenReturn(method);
    }

    private Node node(String privateIp) {
        Node node = mock(Node.class);
        lenient().when(node.getPrivateIp()).thenReturn(privateIp);
        return node;
    }

    @SuppressWarnings("unused")
    static class AnnotatedMethods {

        @SaltDiagnostics
        public void declaresOrchestratorException(List<GatewayConfig> gateways, Set<Node> nodes) throws CloudbreakOrchestratorException {
        }

        @SaltDiagnostics
        public void declaresException(List<GatewayConfig> gateways, Set<Node> nodes) throws Exception {
        }

        @SaltDiagnostics
        public void declaresTimeoutOnly(List<GatewayConfig> gateways, Set<Node> nodes) throws CloudbreakOrchestratorTimeoutException {
        }

        @SaltDiagnostics
        public void mixedArguments(GatewayConfig gateway, List<GatewayConfig> gateways, Set<Node> nodes, String text, List<Node> moreNodes, Object other)
                throws CloudbreakOrchestratorException {
        }

        @SaltDiagnostics
        public void grainRunnerAndRunParams(OrchestratorGrainRunnerParams grainRunnerParams, OrchestratorRunParams runParams)
                throws CloudbreakOrchestratorException {
        }

        @SaltDiagnostics
        public void stateParams(OrchestratorStateParams stateParams) throws CloudbreakOrchestratorException {
        }

        @SaltDiagnostics(checkResultForUnresponsiveMinions = true)
        public Map<String, String> flaggedCommand(GatewayConfig gateway, Set<Node> nodes) throws CloudbreakOrchestratorException {
            return Map.of();
        }

        @SaltDiagnostics(checkResultForUnresponsiveMinions = true)
        public Map<String, String> flaggedCommandWithoutNodes(GatewayConfig gateway, String command) throws CloudbreakOrchestratorException {
            return Map.of();
        }

        @SaltDiagnostics(checkResultForUnresponsiveMinions = true)
        public Map<String, JsonNode> flaggedJsonCommand(GatewayConfig gateway, Set<Node> nodes) throws CloudbreakOrchestratorException {
            return Map.of();
        }

        @SaltDiagnostics(checkResultForUnresponsiveMinions = true)
        public Map<String, String> flaggedStateParams(OrchestratorStateParams stateParams) throws CloudbreakOrchestratorException {
            return Map.of();
        }

        @SaltDiagnostics
        public Map<String, String> unflaggedCommand(GatewayConfig gateway, Set<Node> nodes) throws CloudbreakOrchestratorException {
            return Map.of();
        }

        @SaltDiagnostics
        public void annotatedTargets(GatewayConfig gateway, Set<String> notTargets, @DiagnosticsTargets Set<String> targets)
                throws CloudbreakOrchestratorException {
        }
    }
}
