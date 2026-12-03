package com.sequenceiq.cloudbreak.conclusion;

import static com.sequenceiq.cloudbreak.conclusion.ConclusionStepNode.stepNode;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.conclusion.step.CmResponsivenessConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.CmRoleFailureConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.CmStatusCheckerConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.Conclusion;
import com.sequenceiq.cloudbreak.conclusion.step.ConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.InfoCollectorConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.NetworkCheckerConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.NodeServicesCheckerConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.SaltCheckerConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.UnresponsiveGatewayConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.VmStatusCheckerConclusionStep;

class ConclusionCheckerTest {

    @Test
    public void doCheckShouldStopStepAfterFailedStep() {
        ConclusionStep firstStep = mock(SaltCheckerConclusionStep.class);
        when(firstStep.check(anyLong())).thenReturn(Conclusion.failed("failed", "details", ConclusionStep.class));
        ConclusionStep secondStep = mock(NodeServicesCheckerConclusionStep.class);
        ConclusionStepNode stepNode = stepNode(SaltCheckerConclusionStep.class)
                .withSuccessNode(stepNode(NodeServicesCheckerConclusionStep.class));
        ConclusionChecker conclusionChecker = new ConclusionChecker(stepNode,
                Map.of(SaltCheckerConclusionStep.class, firstStep, NodeServicesCheckerConclusionStep.class, secondStep));
        ConclusionResult conclusionResult = conclusionChecker.doCheck(1L);

        assertEquals(1, conclusionResult.getConclusions().size());
        assertEquals(1, conclusionResult.getFailedConclusionTexts().size());
        verify(firstStep, times(1)).check(eq(1L));
        verify(secondStep, never()).check(eq(1L));
    }

    @Test
    public void doCheckShouldStopAfterSuccessfulStep() {
        ConclusionStep firstStep = mock(SaltCheckerConclusionStep.class);
        when(firstStep.check(anyLong())).thenReturn(Conclusion.succeeded(ConclusionStep.class));
        ConclusionStep secondStep = mock(NodeServicesCheckerConclusionStep.class);
        ConclusionStepNode stepNode = stepNode(SaltCheckerConclusionStep.class)
                .withFailureNode(stepNode(VmStatusCheckerConclusionStep.class));
        ConclusionChecker conclusionChecker = new ConclusionChecker(stepNode,
                Map.of(SaltCheckerConclusionStep.class, firstStep, NodeServicesCheckerConclusionStep.class, secondStep));
        ConclusionResult conclusionResult = conclusionChecker.doCheck(1L);

        assertEquals(1, conclusionResult.getConclusions().size());
        assertTrue(conclusionResult.getFailedConclusionTexts().isEmpty());
        verify(firstStep, times(1)).check(eq(1L));
        verify(secondStep, never()).check(eq(1L));
    }

    @Test
    public void doCheckShouldCallNextAfterSuccessfulStep() {
        ConclusionStep firstStep = mock(SaltCheckerConclusionStep.class);
        when(firstStep.check(anyLong())).thenReturn(Conclusion.succeeded(ConclusionStep.class));
        ConclusionStep secondStep = mock(ConclusionStep.class);
        when(secondStep.check(anyLong())).thenReturn(Conclusion.succeeded(ConclusionStep.class));
        ConclusionStepNode stepNode = stepNode(SaltCheckerConclusionStep.class)
                .withSuccessNode(stepNode(NodeServicesCheckerConclusionStep.class));
        ConclusionChecker conclusionChecker = new ConclusionChecker(stepNode,
                Map.of(SaltCheckerConclusionStep.class, firstStep, NodeServicesCheckerConclusionStep.class, secondStep));
        ConclusionResult conclusionResult = conclusionChecker.doCheck(1L);

        assertEquals(2, conclusionResult.getConclusions().size());
        assertTrue(conclusionResult.getFailedConclusionTexts().isEmpty());
        verify(firstStep, times(1)).check(eq(1L));
        verify(secondStep, times(1)).check(eq(1L));
    }

    @Test
    public void doCheckShouldThrowExceptionIfStepThrowsException() {
        ConclusionStep firstStep = mock(SaltCheckerConclusionStep.class);
        when(firstStep.check(anyLong())).thenThrow(new RuntimeException("Something wrong happened!"));
        ConclusionStep secondStep = mock(NodeServicesCheckerConclusionStep.class);
        ConclusionStepNode stepNode = stepNode(SaltCheckerConclusionStep.class)
                .withSuccessNode(stepNode(NodeServicesCheckerConclusionStep.class));
        ConclusionChecker conclusionChecker = new ConclusionChecker(stepNode,
                Map.of(SaltCheckerConclusionStep.class, firstStep, NodeServicesCheckerConclusionStep.class, secondStep));

        RuntimeException runtimeException = assertThrows(RuntimeException.class, () -> conclusionChecker.doCheck(1L));

        verify(firstStep, times(1)).check(eq(1L));
        verify(secondStep, never()).check(eq(1L));
        assertEquals("Something wrong happened!", runtimeException.getMessage());
    }

    @Test
    public void doCheckShouldReportUnresponsiveCmWhenSaltIsHealthy() {
        ConclusionStep info = succeedingStep(InfoCollectorConclusionStep.class);
        ConclusionStep salt = succeedingStep(SaltCheckerConclusionStep.class);
        ConclusionStep cmResponsiveness = mock(CmResponsivenessConclusionStep.class);
        when(cmResponsiveness.check(anyLong())).thenReturn(Conclusion.failed("cm unresponsive", "cm unresponsive", ConclusionStep.class));
        ConclusionStep nodeServices = succeedingStep(NodeServicesCheckerConclusionStep.class);
        ConclusionStep network = succeedingStep(NetworkCheckerConclusionStep.class);
        ConclusionStep cmRoleFailure = mock(CmRoleFailureConclusionStep.class);
        ConclusionChecker conclusionChecker = new ConclusionChecker(ConclusionStepTreeFactory.getConclusionStepTree(ConclusionCheckerType.DEFAULT),
                Map.of(InfoCollectorConclusionStep.class, info, SaltCheckerConclusionStep.class, salt,
                        CmResponsivenessConclusionStep.class, cmResponsiveness, NodeServicesCheckerConclusionStep.class, nodeServices,
                        NetworkCheckerConclusionStep.class, network, CmRoleFailureConclusionStep.class, cmRoleFailure));

        ConclusionResult conclusionResult = conclusionChecker.doCheck(1L);

        assertEquals(List.of("cm unresponsive"), conclusionResult.getFailedConclusionTexts());
        verify(nodeServices, times(1)).check(eq(1L));
        verify(network, times(1)).check(eq(1L));
        verify(cmRoleFailure, never()).check(eq(1L));
    }

    @Test
    public void doCheckShouldReportUnresponsiveGatewayWhenSaltAndCmFailAndVmsRunning() {
        ConclusionStep info = succeedingStep(InfoCollectorConclusionStep.class);
        ConclusionStep salt = failingStep(SaltCheckerConclusionStep.class, "salt failed");
        ConclusionStep cmStatus = failingStep(CmStatusCheckerConclusionStep.class, "cm unreachable");
        ConclusionStep vmStatus = succeedingStep(VmStatusCheckerConclusionStep.class);
        ConclusionStep unresponsiveGateway = failingStep(UnresponsiveGatewayConclusionStep.class, "gateway unresponsive");
        ConclusionChecker conclusionChecker = new ConclusionChecker(ConclusionStepTreeFactory.getConclusionStepTree(ConclusionCheckerType.DEFAULT),
                Map.of(InfoCollectorConclusionStep.class, info, SaltCheckerConclusionStep.class, salt,
                        CmStatusCheckerConclusionStep.class, cmStatus, VmStatusCheckerConclusionStep.class, vmStatus,
                        UnresponsiveGatewayConclusionStep.class, unresponsiveGateway));

        ConclusionResult conclusionResult = conclusionChecker.doCheck(1L);

        assertEquals(List.of("salt failed", "cm unreachable", "gateway unresponsive"), conclusionResult.getFailedConclusionTexts());
        verify(unresponsiveGateway, times(1)).check(eq(1L));
    }

    private ConclusionStep succeedingStep(Class<? extends ConclusionStep> stepClass) {
        ConclusionStep step = mock(stepClass);
        when(step.check(anyLong())).thenReturn(Conclusion.succeeded(ConclusionStep.class));
        return step;
    }

    private ConclusionStep failingStep(Class<? extends ConclusionStep> stepClass, String text) {
        ConclusionStep step = mock(stepClass);
        when(step.check(anyLong())).thenReturn(Conclusion.failed(text, text, ConclusionStep.class));
        return step;
    }
}
