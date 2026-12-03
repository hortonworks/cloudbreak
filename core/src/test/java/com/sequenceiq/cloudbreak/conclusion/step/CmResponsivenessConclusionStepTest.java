package com.sequenceiq.cloudbreak.conclusion.step;

import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_SERVER_NOT_RUNNING;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_SERVER_RUNNING_UNRESPONSIVE;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_SERVER_UNREACHABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.cluster.api.ClusterApi;
import com.sequenceiq.cloudbreak.cluster.api.ClusterStatusService;
import com.sequenceiq.cloudbreak.cluster.status.ClusterManagerQuickCheckResult;
import com.sequenceiq.cloudbreak.cluster.status.ClusterManagerServerProcessState;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceMetaData;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.message.CloudbreakMessagesService;
import com.sequenceiq.cloudbreak.service.cluster.ClusterApiConnectors;
import com.sequenceiq.cloudbreak.service.stack.StackDtoService;
import com.sequenceiq.cloudbreak.view.StackView;

@ExtendWith(MockitoExtension.class)
class CmResponsivenessConclusionStepTest {

    private static final long STACK_ID = 1L;

    private static final String CM_FQDN = "master0.example.com";

    @Mock
    private StackDtoService stackDtoService;

    @Mock
    private ClusterApiConnectors clusterApiConnectors;

    @Mock
    private CloudbreakMessagesService cloudbreakMessagesService;

    @InjectMocks
    private CmResponsivenessConclusionStep underTest;

    private final ClusterApi connector = mock(ClusterApi.class);

    private final ClusterStatusService clusterStatusService = mock(ClusterStatusService.class);

    private StackDto stackDto;

    private StackView stackView;

    @BeforeEach
    void setUp() {
        stackDto = mock(StackDto.class);
        stackView = mock(StackView.class);
        lenient().when(stackDto.getStack()).thenReturn(stackView);
        when(stackDtoService.getById(STACK_ID)).thenReturn(stackDto);
    }

    private void setUpConnector() {
        when(clusterApiConnectors.getConnector(stackDto)).thenReturn(connector);
        when(connector.clusterStatusService()).thenReturn(clusterStatusService);
    }

    private void setUpPrimaryGateway() {
        InstanceMetaData gateway = new InstanceMetaData();
        gateway.setDiscoveryFQDN(CM_FQDN);
        when(stackDto.getPrimaryGatewayInstance()).thenReturn(gateway);
    }

    @Test
    void testSucceededWhenCmResponds() {
        setUpConnector();
        when(clusterStatusService.clusterManagerQuickCheck()).thenReturn(ClusterManagerQuickCheckResult.success());

        Conclusion result = underTest.check(STACK_ID);

        assertFalse(result.isFailureFound());
        verify(clusterStatusService, never()).getClusterManagerServerProcessState();
    }

    @Test
    void testFailedWhenCmProcessRunningButUnresponsive() {
        setUpConnector();
        setUpPrimaryGateway();
        when(clusterStatusService.clusterManagerQuickCheck()).thenReturn(ClusterManagerQuickCheckResult.failure(504));
        when(clusterStatusService.getClusterManagerServerProcessState()).thenReturn(Optional.of(new ClusterManagerServerProcessState("active", "1234")));
        when(cloudbreakMessagesService.getMessageWithArgs(CM_SERVER_RUNNING_UNRESPONSIVE, CM_FQDN, "1234")).thenReturn("unresponsive");

        Conclusion result = underTest.check(STACK_ID);

        assertTrue(result.isFailureFound());
        assertEquals("unresponsive", result.getConclusion());
        assertEquals("unresponsive", result.getDetails());
    }

    @Test
    void testFailedWhenCmProcessNotRunning() {
        setUpConnector();
        setUpPrimaryGateway();
        when(clusterStatusService.clusterManagerQuickCheck()).thenReturn(ClusterManagerQuickCheckResult.failure(504));
        when(clusterStatusService.getClusterManagerServerProcessState()).thenReturn(Optional.of(new ClusterManagerServerProcessState("failed", "0")));
        when(cloudbreakMessagesService.getMessageWithArgs(CM_SERVER_NOT_RUNNING, CM_FQDN, "failed")).thenReturn("not running");

        Conclusion result = underTest.check(STACK_ID);

        assertTrue(result.isFailureFound());
        assertEquals("not running", result.getConclusion());
    }

    @Test
    void testFailedWhenProcessStateUnknown() {
        setUpConnector();
        when(clusterStatusService.clusterManagerQuickCheck()).thenReturn(ClusterManagerQuickCheckResult.failure(504));
        when(clusterStatusService.getClusterManagerServerProcessState()).thenReturn(Optional.empty());
        when(cloudbreakMessagesService.getMessage(CM_SERVER_UNREACHABLE)).thenReturn("unreachable");

        Conclusion result = underTest.check(STACK_ID);

        assertTrue(result.isFailureFound());
        assertEquals("unreachable", result.getConclusion());
    }

    @Test
    void testFqdnFallsBackToClusterManagerIp() {
        setUpConnector();
        when(stackDto.getPrimaryGatewayInstance()).thenReturn(null);
        when(stackDto.getClusterManagerIp()).thenReturn("10.0.0.1");
        when(clusterStatusService.clusterManagerQuickCheck()).thenReturn(ClusterManagerQuickCheckResult.failure(504));
        when(clusterStatusService.getClusterManagerServerProcessState()).thenReturn(Optional.of(new ClusterManagerServerProcessState("active", "1234")));
        when(cloudbreakMessagesService.getMessageWithArgs(CM_SERVER_RUNNING_UNRESPONSIVE, "10.0.0.1", "1234")).thenReturn("unresponsive");

        Conclusion result = underTest.check(STACK_ID);

        assertTrue(result.isFailureFound());
    }

    @Test
    void testFailedWithGenericUnreachableWhenCmProcessRunningButUnauthorized() {
        setUpConnector();
        when(clusterStatusService.clusterManagerQuickCheck()).thenReturn(ClusterManagerQuickCheckResult.failure(401));
        when(clusterStatusService.getClusterManagerServerProcessState()).thenReturn(Optional.of(new ClusterManagerServerProcessState("active", "1234")));
        when(cloudbreakMessagesService.getMessage(CM_SERVER_UNREACHABLE)).thenReturn("unreachable");

        Conclusion result = underTest.check(STACK_ID);

        assertTrue(result.isFailureFound());
        assertEquals("unreachable", result.getConclusion());
    }

    @Test
    void testFailedWithUnresponsiveWhenSocketTimeout() {
        setUpConnector();
        setUpPrimaryGateway();
        when(clusterStatusService.clusterManagerQuickCheck()).thenReturn(ClusterManagerQuickCheckResult.failure(0));
        when(clusterStatusService.getClusterManagerServerProcessState()).thenReturn(Optional.of(new ClusterManagerServerProcessState("active", "1234")));
        when(cloudbreakMessagesService.getMessageWithArgs(CM_SERVER_RUNNING_UNRESPONSIVE, CM_FQDN, "1234")).thenReturn("unresponsive");

        Conclusion result = underTest.check(STACK_ID);

        assertEquals("unresponsive", result.getConclusion());
    }

    @Test
    void testFailedWithNotRunningWhenBadGateway() {
        setUpConnector();
        setUpPrimaryGateway();
        when(clusterStatusService.clusterManagerQuickCheck()).thenReturn(ClusterManagerQuickCheckResult.failure(502));
        when(clusterStatusService.getClusterManagerServerProcessState()).thenReturn(Optional.of(new ClusterManagerServerProcessState("failed", "0")));
        when(cloudbreakMessagesService.getMessageWithArgs(CM_SERVER_NOT_RUNNING, CM_FQDN, "failed")).thenReturn("not running");

        Conclusion result = underTest.check(STACK_ID);

        assertEquals("not running", result.getConclusion());
    }

    @Test
    void testFqdnFallsBackToGatewayIpWhenFqdnIsNull() {
        setUpConnector();
        InstanceMetaData gateway = new InstanceMetaData();
        gateway.setPrivateIp("10.0.0.2");
        when(stackDto.getPrimaryGatewayInstance()).thenReturn(gateway);
        when(clusterStatusService.clusterManagerQuickCheck()).thenReturn(ClusterManagerQuickCheckResult.failure(504));
        when(clusterStatusService.getClusterManagerServerProcessState()).thenReturn(Optional.of(new ClusterManagerServerProcessState("active", "1234")));
        when(cloudbreakMessagesService.getMessageWithArgs(CM_SERVER_RUNNING_UNRESPONSIVE, "10.0.0.2", "1234")).thenReturn("unresponsive");

        Conclusion result = underTest.check(STACK_ID);

        assertEquals("unresponsive", result.getConclusion());
    }

    @Test
    void testSucceededWithoutCmCallsWhenStackStopped() {
        when(stackView.isStopped()).thenReturn(true);

        Conclusion result = underTest.check(STACK_ID);

        assertFalse(result.isFailureFound());
        verifyNoInteractions(clusterApiConnectors);
    }

    @Test
    void testStopFailedStackIsChecked() {
        when(stackView.isStopped()).thenReturn(false);
        setUpConnector();
        when(clusterStatusService.clusterManagerQuickCheck()).thenReturn(ClusterManagerQuickCheckResult.success());

        underTest.check(STACK_ID);

        verify(clusterStatusService).clusterManagerQuickCheck();
    }

    @Test
    void testSucceededWhenCheckThrows() {
        setUpConnector();
        when(clusterStatusService.clusterManagerQuickCheck()).thenThrow(new RuntimeException("error"));

        Conclusion result = underTest.check(STACK_ID);

        assertFalse(result.isFailureFound());
    }
}
