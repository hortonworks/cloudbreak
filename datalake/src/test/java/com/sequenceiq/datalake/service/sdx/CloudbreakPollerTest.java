package com.sequenceiq.datalake.service.sdx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.stubbing.OngoingStubbing;

import com.dyngr.exception.PollerStoppedException;
import com.dyngr.exception.UserBreakException;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.StackV4Endpoint;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.StackStatusV4Response;
import com.sequenceiq.cloudbreak.cloud.scheduler.PollGroup;
import com.sequenceiq.datalake.entity.SdxCluster;
import com.sequenceiq.datalake.flow.statestore.DatalakeInMemoryStateStore;
import com.sequenceiq.datalake.service.sdx.flowcheck.CloudbreakFlowService;
import com.sequenceiq.datalake.service.sdx.flowcheck.FlowCheckResponseToFlowStateConverter;
import com.sequenceiq.datalake.service.sdx.flowcheck.FlowCheckResult;
import com.sequenceiq.datalake.service.sdx.flowcheck.FlowState;
import com.sequenceiq.datalake.service.sdx.status.SdxStatusService;
import com.sequenceiq.flow.api.FlowEndpoint;
import com.sequenceiq.flow.api.model.FlowCheckResponse;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.flow.api.model.FlowType;
import com.sequenceiq.flow.service.FlowFailureReasonBuilder;
import com.sequenceiq.flow.service.FlowNameFormatService;

@ExtendWith(MockitoExtension.class)
class CloudbreakPollerTest {
    private static final Long ID = 1L;

    private SdxCluster sdxCluster;

    @Mock
    private CloudbreakFlowService cloudbreakFlowService;

    @Mock
    private StackV4Endpoint stackV4Endpoint;

    @Mock
    private SdxStatusService sdxStatusService;

    @Mock
    private DatalakePollingCancellationService datalakePollingCancellationService;

    @Mock
    private FlowEndpoint flowEndpoint;

    @Mock
    private UnhealthyInstancesMessageBuilder unhealthyInstancesMessageBuilder;

    @Spy
    private FlowCheckResponseToFlowStateConverter flowCheckResponseToFlowStateConverter;

    @Spy
    private FlowFailureReasonBuilder flowFailureReasonBuilder = new FlowFailureReasonBuilder(new FlowNameFormatService());

    @InjectMocks
    private CloudbreakPoller underTest;

    private PollingConfig pollingConfig;

    @BeforeEach
    public void init() {
        sdxCluster = new SdxCluster();
        sdxCluster.setId(ID);
        sdxCluster.setAccountId("accountid");
        sdxCluster.setClusterName("clusterName");
        DatalakeInMemoryStateStore.put(ID, PollGroup.POLLABLE);
        pollingConfig = new PollingConfig(100, TimeUnit.MILLISECONDS, 2, TimeUnit.SECONDS);
    }

    @AfterEach
    public void destroy() {
        DatalakeInMemoryStateStore.delete(ID);
    }

    @Test
    void testPollerTimeout() {
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.RUNNING));

        assertThrows(PollerStoppedException.class,
                () -> underTest.pollStartUntilAvailable(sdxCluster, pollingConfig));
    }

    @Test
    void testCancelledFlow() {
        when(datalakePollingCancellationService.isCancelled(ID)).thenReturn(true);
        when(datalakePollingCancellationService.cancelledMessage("Start", sdxCluster)).thenReturn("Start polling cancelled: mocked reason");

        UserBreakException exception = assertThrows(UserBreakException.class,
                () -> underTest.pollStartUntilAvailable(sdxCluster, pollingConfig));

        assertEquals("Start polling cancelled: mocked reason", exception.getMessage());
        verifyNoInteractions(cloudbreakFlowService, stackV4Endpoint, sdxStatusService);
    }

    @Test
    void testAvailableClusterWhenFlowStateIsUnknown() {
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.UNKNOWN));
        whenCheckStackStatus().thenReturn(statusResponse(Status.AVAILABLE, Status.AVAILABLE));
        underTest.pollStartUntilAvailable(sdxCluster, pollingConfig);
        verify(cloudbreakFlowService, atLeastOnce()).getLastKnownFlowCheckResult(sdxCluster);
        verify(unhealthyInstancesMessageBuilder, never()).describe(any());
    }

    @Test
    void testWhenClusterEventuallyReachesAvailable() {
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.UNKNOWN));
        whenCheckStackStatus()
                .thenReturn(statusResponse(Status.UPDATE_IN_PROGRESS, Status.UPDATE_IN_PROGRESS))
                .thenReturn(statusResponse(Status.UPDATE_IN_PROGRESS, Status.UPDATE_IN_PROGRESS))
                .thenReturn(statusResponse(Status.AVAILABLE, Status.AVAILABLE));
        underTest.pollStartUntilAvailable(sdxCluster, pollingConfig);
        verify(cloudbreakFlowService, atLeastOnce()).getLastKnownFlowCheckResult(sdxCluster);
    }

    @Test
    void testStartFailedStack() {
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.UNKNOWN));
        whenCheckStackStatus().thenReturn(statusResponse(Status.START_FAILED, "Stack start failed"));
        UserBreakException exception = assertThrows(UserBreakException.class,
                () -> underTest.pollStartUntilAvailable(sdxCluster, pollingConfig));

        assertEquals("Start failed on 'clusterName' cluster. Reason: Stack start failed", exception.getMessage());
        verify(unhealthyInstancesMessageBuilder, never()).describe(any());
    }

    @Test
    void testStartFailedCluster() {
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.UNKNOWN));
        whenCheckStackStatus().thenReturn(statusResponse(Status.AVAILABLE, Status.START_FAILED, "Cluster start failed"));
        UserBreakException exception = assertThrows(UserBreakException.class,
                () -> underTest.pollStartUntilAvailable(sdxCluster, pollingConfig));

        assertEquals("Start failed on 'clusterName' cluster. Reason: Cluster start failed", exception.getMessage());
    }

    @Test
    void testFlowFinishedClusterNotFailedNotAvailable() {
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.FINISHED));
        whenCheckStackStatus().thenReturn(statusResponse(Status.UPDATE_IN_PROGRESS, Status.UPDATE_IN_PROGRESS));
        when(sdxStatusService.getShortStatusMessage(any(StackStatusV4Response.class))).thenReturn("testMessage");
        UserBreakException exception = assertThrows(UserBreakException.class,
                () -> underTest.pollStartUntilAvailable(sdxCluster, pollingConfig));

        assertEquals("Start failed on 'clusterName' cluster. Reason: testMessage", exception.getMessage());
        verify(unhealthyInstancesMessageBuilder, never()).describe(any());
    }

    @Test
    void pollCertificateRotationUntilAvailable() {
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.UNKNOWN));
        whenCheckStackStatus()
                .thenReturn(statusResponse(Status.UPDATE_IN_PROGRESS, Status.UPDATE_IN_PROGRESS))
                .thenReturn(statusResponse(Status.AVAILABLE, Status.AVAILABLE));
        underTest.pollCertificateRotationUntilAvailable(sdxCluster, pollingConfig);
        verify(cloudbreakFlowService, atLeastOnce()).getLastKnownFlowCheckResult(sdxCluster);

    }

    @Test
    void testCcmUpgradeFinished() {
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.UNKNOWN));
        whenCheckStackStatus()
                .thenReturn(statusResponse(Status.UPGRADE_CCM_IN_PROGRESS, Status.UPGRADE_CCM_IN_PROGRESS))
                .thenReturn(statusResponse(Status.AVAILABLE, Status.AVAILABLE));
        underTest.pollCcmUpgradeUntilAvailable(sdxCluster, pollingConfig);
        verify(cloudbreakFlowService, atLeastOnce()).getLastKnownFlowCheckResult(sdxCluster);
    }

    @Test
    void testCcmUpgradeFailedStack() {
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.UNKNOWN));
        whenCheckStackStatus()
                .thenReturn(statusResponse(Status.UPGRADE_CCM_IN_PROGRESS, Status.UPGRADE_CCM_IN_PROGRESS))
                .thenReturn(statusResponse(Status.UPGRADE_CCM_FAILED, "stack error"));
        assertThatThrownBy(() -> underTest.pollCcmUpgradeUntilAvailable(sdxCluster, pollingConfig))
                .hasMessage("CCM upgrade failed on 'clusterName' cluster. Reason: stack error")
                .isInstanceOf(UserBreakException.class);
    }

    @Test
    void testCcmUpgradeFailedCluster() {
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.UNKNOWN));
        whenCheckStackStatus()
                .thenReturn(statusResponse(Status.UPGRADE_CCM_IN_PROGRESS, Status.UPGRADE_CCM_IN_PROGRESS))
                .thenReturn(statusResponse(Status.AVAILABLE, Status.UPGRADE_CCM_FAILED, "cluster error"));
        assertThatThrownBy(() -> underTest.pollCcmUpgradeUntilAvailable(sdxCluster, pollingConfig))
                .hasMessage("CCM upgrade failed on 'clusterName' cluster. Reason: cluster error")
                .isInstanceOf(UserBreakException.class);
    }

    @Test
    void testServiceRestartFinished() {
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.UNKNOWN));
        whenCheckStackStatus()
                .thenReturn(statusResponse(Status.UPDATE_IN_PROGRESS, Status.UPDATE_IN_PROGRESS))
                .thenReturn(statusResponse(Status.AVAILABLE, Status.AVAILABLE));
        underTest.pollServiceRestartUntilAvailable(sdxCluster, pollingConfig);
        verify(cloudbreakFlowService, atLeastOnce()).getLastKnownFlowCheckResult(sdxCluster);
    }

    @Test
    void testServiceRestartFailedStack() {
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.UNKNOWN));
        whenCheckStackStatus()
                .thenReturn(statusResponse(Status.UPDATE_IN_PROGRESS, Status.UPDATE_IN_PROGRESS))
                .thenReturn(statusResponse(Status.UPDATE_FAILED, "stack error"));
        assertThatThrownBy(() -> underTest.pollServiceRestartUntilAvailable(sdxCluster, pollingConfig))
                .hasMessage("Cluster service restart failed on 'clusterName' cluster. Reason: stack error")
                .isInstanceOf(UserBreakException.class);
    }

    @Test
    void testServiceRestartFailedCluster() {
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.UNKNOWN));
        whenCheckStackStatus()
                .thenReturn(statusResponse(Status.UPDATE_IN_PROGRESS, Status.UPDATE_IN_PROGRESS))
                .thenReturn(statusResponse(Status.AVAILABLE, Status.UPDATE_FAILED, "cluster error"));
        assertThatThrownBy(() -> underTest.pollServiceRestartUntilAvailable(sdxCluster, pollingConfig))
                .hasMessage("Cluster service restart failed on 'clusterName' cluster. Reason: cluster error")
                .isInstanceOf(UserBreakException.class);
    }

    @Test
    void pollUpdateUntilAvailableRecoversFromTransientNodeFailureWithGrace() {
        PollingConfig gracePollingConfig = new PollingConfig(100, TimeUnit.MILLISECONDS, 2, TimeUnit.SECONDS)
                .withNodeFailureGraceSec(5);
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.FINISHED));
        whenCheckStackStatus()
                .thenReturn(statusResponse(Status.NODE_FAILURE, Status.NODE_FAILURE))
                .thenReturn(statusResponse(Status.NODE_FAILURE, Status.NODE_FAILURE))
                .thenReturn(statusResponse(Status.AVAILABLE, Status.AVAILABLE));
        underTest.pollUpdateUntilAvailable("Datahub Refresh", sdxCluster, gracePollingConfig);
        verify(cloudbreakFlowService, atLeastOnce()).getLastKnownFlowCheckResult(sdxCluster);
        verify(unhealthyInstancesMessageBuilder, never()).describe(any());
    }

    @Test
    void pollUpdateUntilAvailableFailsImmediatelyOnNodeFailureWithoutGrace() {
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.FINISHED));
        whenCheckStackStatus().thenReturn(statusResponse(Status.NODE_FAILURE, Status.NODE_FAILURE));
        when(sdxStatusService.getShortStatusMessage(any(StackStatusV4Response.class)))
                .thenReturn("Stack status: NODE_FAILURE, cluster status: NODE_FAILURE");
        when(unhealthyInstancesMessageBuilder.describe(sdxCluster)).thenReturn(Optional.empty());
        UserBreakException exception = assertThrows(UserBreakException.class,
                () -> underTest.pollUpdateUntilAvailable("Datahub Refresh", sdxCluster, pollingConfig));
        assertEquals("Datahub Refresh failed on 'clusterName' cluster. Reason: Stack status: NODE_FAILURE, cluster status: NODE_FAILURE",
                exception.getMessage());
    }

    @Test
    void pollUpdateUntilAvailableFailsAfterNodeFailureGraceExpires() {
        PollingConfig gracePollingConfig = new PollingConfig(50, TimeUnit.MILLISECONDS, 2, TimeUnit.SECONDS)
                .withNodeFailureGraceSec(1);
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.FINISHED));
        whenCheckStackStatus().thenReturn(statusResponse(Status.NODE_FAILURE, Status.NODE_FAILURE));
        when(sdxStatusService.getShortStatusMessage(any(StackStatusV4Response.class)))
                .thenReturn("Stack status: NODE_FAILURE, cluster status: NODE_FAILURE");
        when(unhealthyInstancesMessageBuilder.describe(sdxCluster)).thenReturn(Optional.empty());
        UserBreakException exception = assertThrows(UserBreakException.class,
                () -> underTest.pollUpdateUntilAvailable("Datahub Refresh", sdxCluster, gracePollingConfig));
        assertEquals("Datahub Refresh failed on 'clusterName' cluster. Reason: Stack status: NODE_FAILURE, cluster status: NODE_FAILURE",
                exception.getMessage());
    }

    @Test
    void pollUpdateUntilAvailableAppendsTheUnhealthyInstancesOnNodeFailureWithoutGrace() {
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.FINISHED));
        whenCheckStackStatus().thenReturn(statusResponse(Status.NODE_FAILURE, Status.NODE_FAILURE));
        when(sdxStatusService.getShortStatusMessage(any(StackStatusV4Response.class)))
                .thenReturn("Stack status: NODE_FAILURE, cluster status: NODE_FAILURE");
        when(unhealthyInstancesMessageBuilder.describe(sdxCluster))
                .thenReturn(Optional.of("Unhealthy instances (1): dl-master0: SERVICES_UNHEALTHY (bad host)"));

        UserBreakException exception = assertThrows(UserBreakException.class,
                () -> underTest.pollUpdateUntilAvailable("Datahub Refresh", sdxCluster, pollingConfig));

        assertEquals("Datahub Refresh failed on 'clusterName' cluster. Reason: Stack status: NODE_FAILURE, cluster status: NODE_FAILURE. "
                + "Unhealthy instances (1): dl-master0: SERVICES_UNHEALTHY (bad host)", exception.getMessage());
    }

    @Test
    void pollUpdateUntilAvailableAppendsTheUnhealthyInstancesWithoutSeparatorWhenTheStatusReasonIsEmpty() {
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.FINISHED));
        whenCheckStackStatus().thenReturn(statusResponse(Status.NODE_FAILURE, Status.NODE_FAILURE));
        when(sdxStatusService.getShortStatusMessage(any(StackStatusV4Response.class)))
                .thenReturn("Stack status: NODE_FAILURE, cluster status: NODE_FAILURE, reason: ");
        when(unhealthyInstancesMessageBuilder.describe(sdxCluster))
                .thenReturn(Optional.of("Unhealthy instances (1): dl-idbroker0: STOPPED"));

        UserBreakException exception = assertThrows(UserBreakException.class,
                () -> underTest.pollUpdateUntilAvailable("Datahub Refresh", sdxCluster, pollingConfig));

        assertEquals("Datahub Refresh failed on 'clusterName' cluster. Reason: Stack status: NODE_FAILURE, cluster status: NODE_FAILURE, reason: "
                + "Unhealthy instances (1): dl-idbroker0: STOPPED", exception.getMessage());
    }

    @Test
    void pollUpdateUntilAvailableAppendsTheUnhealthyInstancesAfterNodeFailureGraceExpires() {
        PollingConfig gracePollingConfig = new PollingConfig(50, TimeUnit.MILLISECONDS, 2, TimeUnit.SECONDS)
                .withNodeFailureGraceSec(1);
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.FINISHED));
        whenCheckStackStatus().thenReturn(statusResponse(Status.AVAILABLE, Status.NODE_FAILURE));
        when(sdxStatusService.getShortStatusMessage(any(StackStatusV4Response.class)))
                .thenReturn("Stack status: AVAILABLE, cluster status: NODE_FAILURE");
        when(unhealthyInstancesMessageBuilder.describe(sdxCluster))
                .thenReturn(Optional.of("Unhealthy instances (1): dl-idbroker0: STOPPED"));

        UserBreakException exception = assertThrows(UserBreakException.class,
                () -> underTest.pollUpdateUntilAvailable("Datahub Refresh", sdxCluster, gracePollingConfig));

        assertEquals("Datahub Refresh failed on 'clusterName' cluster. Reason: Stack status: AVAILABLE, cluster status: NODE_FAILURE. "
                + "Unhealthy instances (1): dl-idbroker0: STOPPED", exception.getMessage());
        verify(unhealthyInstancesMessageBuilder, times(1)).describe(sdxCluster);
    }

    @Test
    void pollUpdateUntilAvailableFailsImmediatelyOnUpdateFailedWithGrace() {
        PollingConfig gracePollingConfig = new PollingConfig(100, TimeUnit.MILLISECONDS, 2, TimeUnit.SECONDS)
                .withNodeFailureGraceSec(5);
        whenCheckFlowState().thenReturn(flowCheckResult(FlowState.UNKNOWN));
        whenCheckStackStatus().thenReturn(statusResponse(Status.UPDATE_FAILED, "stack error"));
        assertThatThrownBy(() -> underTest.pollUpdateUntilAvailable("Datahub Refresh", sdxCluster, gracePollingConfig))
                .hasMessage("Datahub Refresh failed on 'clusterName' cluster. Reason: stack error")
                .isInstanceOf(UserBreakException.class);
    }

    @Test
    void pollUpdateReportsFailedFlowReasonInsteadOfLeftoverStatusReason() {
        FlowCheckResponse response = failedFlowCheckResponse("com.sequenceiq.cloudbreak.core.flow2.cluster.sync.ClusterSyncFlowConfig",
                "CLUSTER_SYNC_STATE", "java.net.SocketTimeoutException: Read timed out");
        whenCheckFlowState().thenReturn(new FlowCheckResult(FlowState.FAILED, response));
        whenCheckStackStatus().thenReturn(statusResponse(Status.AVAILABLE, Status.AVAILABLE));

        UserBreakException exception = assertThrows(UserBreakException.class,
                () -> underTest.pollUpdateUntilAvailable("Datahub Refresh", sdxCluster, pollingConfig));

        assertEquals("Datahub Refresh failed on 'clusterName' cluster. Reason: Flow 'cluster sync' failed in state "
                + "CLUSTER_SYNC_STATE: java.net.SocketTimeoutException: Read timed out", exception.getMessage());
        verify(sdxStatusService, never()).getShortStatusMessage(any(StackStatusV4Response.class));
        verify(unhealthyInstancesMessageBuilder, never()).describe(any());
    }

    @Test
    void pollUpdateDoesNotReportLeftoverStatusReasonWhenFlowHasNoReason() {
        FlowCheckResponse response = failedFlowCheckResponse("com.sequenceiq.cloudbreak.core.flow2.cluster.sync.ClusterSyncFlowConfig",
                "CLUSTER_SYNC_STATE", null);
        response.setFlowChainId("chain-1");
        whenCheckFlowState().thenReturn(new FlowCheckResult(FlowState.FAILED, response));
        whenCheckStackStatus().thenReturn(statusResponse(Status.AVAILABLE, "Salt update finished."));

        UserBreakException exception = assertThrows(UserBreakException.class,
                () -> underTest.pollUpdateUntilAvailable("Datahub Refresh", sdxCluster, pollingConfig));

        assertEquals("Datahub Refresh failed on 'clusterName' cluster. Reason: Flow 'cluster sync' failed in state "
                + "CLUSTER_SYNC_STATE: no failure reason was recorded (flow chain id: chain-1)", exception.getMessage());
        assertThat(exception.getMessage()).doesNotContain("Salt update finished.");
    }

    @Test
    void pollUpdateUntilAvailableUsesTheStackStatusReasonWhenTheFailedFlowRecordedNoReasonAndTheStackIsInFailedStatus() {
        FlowCheckResponse response = failedFlowCheckResponse("com.sequenceiq.cloudbreak.core.flow2.cluster.sync.ClusterSyncFlowConfig",
                "CLUSTER_SYNC_STATE", null);
        whenCheckFlowState().thenReturn(new FlowCheckResult(FlowState.FAILED, response));
        whenCheckStackStatus().thenReturn(statusResponse(Status.UPDATE_FAILED, "stack error"));

        UserBreakException exception = assertThrows(UserBreakException.class,
                () -> underTest.pollUpdateUntilAvailable("Datahub Refresh", sdxCluster, pollingConfig));

        assertEquals("Datahub Refresh failed on 'clusterName' cluster. Reason: Flow 'cluster sync' failed in state "
                + "CLUSTER_SYNC_STATE: stack error", exception.getMessage());
    }

    @Test
    void pollUpdateUntilAvailablePrefersTheStackStatusReasonOverTheReasonOfAnEarlierAttemptOfARetriedFlow() {
        FlowCheckResponse response = failedFlowCheckResponse("com.sequenceiq.cloudbreak.core.flow2.cluster.sync.ClusterSyncFlowConfig",
                "CLUSTER_SYNC_STATE", null);
        response.setEarlierAttemptReason("older reason");
        whenCheckFlowState().thenReturn(new FlowCheckResult(FlowState.FAILED, response));
        whenCheckStackStatus().thenReturn(statusResponse(Status.UPDATE_FAILED, "stack error"));

        UserBreakException exception = assertThrows(UserBreakException.class,
                () -> underTest.pollUpdateUntilAvailable("Datahub Refresh", sdxCluster, pollingConfig));

        assertEquals("Datahub Refresh failed on 'clusterName' cluster. Reason: Flow 'cluster sync' failed in state "
                + "CLUSTER_SYNC_STATE: stack error", exception.getMessage());
    }

    @Test
    void pollUpdateUntilAvailableUsesTheClusterStatusReasonWhenTheFailedFlowRecordedNoReasonAndTheClusterIsInFailedStatus() {
        FlowCheckResponse response = failedFlowCheckResponse("com.sequenceiq.cloudbreak.core.flow2.cluster.sync.ClusterSyncFlowConfig",
                "CLUSTER_SYNC_STATE", null);
        whenCheckFlowState().thenReturn(new FlowCheckResult(FlowState.FAILED, response));
        whenCheckStackStatus().thenReturn(statusResponse(Status.AVAILABLE, Status.UPDATE_FAILED, "cluster error"));

        UserBreakException exception = assertThrows(UserBreakException.class,
                () -> underTest.pollUpdateUntilAvailable("Datahub Refresh", sdxCluster, pollingConfig));

        assertEquals("Datahub Refresh failed on 'clusterName' cluster. Reason: Flow 'cluster sync' failed in state "
                + "CLUSTER_SYNC_STATE: cluster error", exception.getMessage());
    }

    @Test
    void pollUpdateUntilAvailableOmitsTheFailedStateWhenCoreIsOlder() {
        FlowCheckResponse response = failedFlowCheckResponse("com.sequenceiq.cloudbreak.core.flow2.cluster.sync.ClusterSyncFlowConfig",
                null, "java.net.SocketTimeoutException: Read timed out");
        whenCheckFlowState().thenReturn(new FlowCheckResult(FlowState.FAILED, response));
        whenCheckStackStatus().thenReturn(statusResponse(Status.AVAILABLE, Status.AVAILABLE));

        UserBreakException exception = assertThrows(UserBreakException.class,
                () -> underTest.pollUpdateUntilAvailable("Datahub Refresh", sdxCluster, pollingConfig));

        assertEquals("Datahub Refresh failed on 'clusterName' cluster. Reason: Flow 'cluster sync' failed: "
                + "java.net.SocketTimeoutException: Read timed out", exception.getMessage());
    }

    private OngoingStubbing<FlowCheckResult> whenCheckFlowState() {
        return when(cloudbreakFlowService.getLastKnownFlowCheckResult(sdxCluster));
    }

    private FlowCheckResult flowCheckResult(FlowState flowState) {
        return new FlowCheckResult(flowState, null);
    }

    @Test
    void pollFlowStateByFlowIdentifierUntilCompleteBreaksWithTheFailureReasonOfTheFlow() {
        FlowCheckResponse response = failedFlowCheckResponse("com.sequenceiq.cloudbreak.core.flow2.cluster.sync.ClusterSyncFlowConfig",
                "CLUSTER_SYNC_STATE", "java.net.SocketTimeoutException: Read timed out");
        when(flowEndpoint.hasFlowRunningByFlowId("flow-1")).thenReturn(response);

        UserBreakException exception = assertThrows(UserBreakException.class, () -> underTest.pollFlowStateByFlowIdentifierUntilComplete(
                "Secret rotation", new FlowIdentifier(FlowType.FLOW, "flow-1"), ID, pollingConfig));

        assertEquals("Secret rotation failed: Flow 'cluster sync' failed in state CLUSTER_SYNC_STATE: java.net.SocketTimeoutException: Read timed out",
                exception.getMessage());
    }

    @Test
    void pollFlowStateByFlowIdentifierUntilCompleteUsesTheReasonOfAnEarlierAttemptOfARetriedFlow() {
        FlowCheckResponse response = failedFlowCheckResponse("com.sequenceiq.cloudbreak.core.flow2.cluster.sync.ClusterSyncFlowConfig",
                "CLUSTER_SYNC_STATE", null);
        response.setEarlierAttemptReason("older reason");
        when(flowEndpoint.hasFlowRunningByChainId("chain-1")).thenReturn(response);

        UserBreakException exception = assertThrows(UserBreakException.class, () -> underTest.pollFlowStateByFlowIdentifierUntilComplete(
                "Secret rotation", new FlowIdentifier(FlowType.FLOW_CHAIN, "chain-1"), ID, pollingConfig));

        assertEquals("Secret rotation failed: Flow 'cluster sync' failed in state CLUSTER_SYNC_STATE: "
                + "no failure reason was recorded for this attempt; an earlier attempt failed with: older reason", exception.getMessage());
    }

    private FlowCheckResponse failedFlowCheckResponse(String flowType, String failedState, String reason) {
        FlowCheckResponse response = new FlowCheckResponse();
        response.setHasActiveFlow(false);
        response.setLatestFlowFinalizedAndFailed(true);
        response.setFlowType(flowType);
        response.setFailedState(failedState);
        response.setReason(reason);
        return response;
    }

    private OngoingStubbing<StackStatusV4Response> whenCheckStackStatus() {
        return when(stackV4Endpoint.getStatusByName(0L, sdxCluster.getClusterName(), sdxCluster.getAccountId()));
    }

    private StackStatusV4Response statusResponse(Status stackStatus, Status clusterStatus) {
        StackStatusV4Response statusV4Response = new StackStatusV4Response();
        statusV4Response.setStatus(stackStatus);
        statusV4Response.setClusterStatus(clusterStatus);
        return statusV4Response;
    }

    private StackStatusV4Response statusResponse(Status stackStatus, String stackStatusReason) {
        StackStatusV4Response statusV4Response = new StackStatusV4Response();
        statusV4Response.setStatus(stackStatus);
        statusV4Response.setStatusReason(stackStatusReason);
        return statusV4Response;
    }

    private StackStatusV4Response statusResponse(Status stackStatus, Status clusterStatus, String clusterStatusReason) {
        StackStatusV4Response statusV4Response = new StackStatusV4Response();
        statusV4Response.setStatus(stackStatus);
        statusV4Response.setClusterStatus(clusterStatus);
        statusV4Response.setClusterStatusReason(clusterStatusReason);
        return statusV4Response;
    }
}
