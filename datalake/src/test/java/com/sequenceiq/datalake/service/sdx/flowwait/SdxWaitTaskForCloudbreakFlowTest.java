package com.sequenceiq.datalake.service.sdx.flowwait;

import static com.sequenceiq.datalake.service.sdx.flowcheck.FlowState.FAILED;
import static com.sequenceiq.datalake.service.sdx.flowcheck.FlowState.FINISHED;
import static com.sequenceiq.datalake.service.sdx.flowcheck.FlowState.RUNNING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.dyngr.core.AttemptResult;
import com.dyngr.core.AttemptState;
import com.sequenceiq.datalake.entity.SdxCluster;
import com.sequenceiq.datalake.service.sdx.PollingConfig;
import com.sequenceiq.datalake.service.sdx.flowcheck.CloudbreakFlowService;
import com.sequenceiq.datalake.service.sdx.flowcheck.FlowCheckResult;
import com.sequenceiq.datalake.service.sdx.flowwait.exception.SdxWaitFlowFailedException;
import com.sequenceiq.datalake.service.sdx.flowwait.task.SdxWaitTaskForCloudbreakFlow;
import com.sequenceiq.flow.api.model.FlowCheckResponse;
import com.sequenceiq.flow.service.FlowFailureReasonBuilder;
import com.sequenceiq.flow.service.FlowNameFormatService;

@ExtendWith(MockitoExtension.class)
public class SdxWaitTaskForCloudbreakFlowTest {

    private static final String POLLING_MESSAGE = "My Data Lake task";

    @Mock
    private CloudbreakFlowService cloudbreakFlowService;

    @Mock
    private SdxCluster sdxCluster;

    @Mock
    private PollingConfig pollingConfig;

    private SdxWaitTaskForCloudbreakFlow underTest;

    @BeforeEach
    void setUp() {
        underTest = new SdxWaitTaskForCloudbreakFlow(cloudbreakFlowService, new FlowFailureReasonBuilder(new FlowNameFormatService()), sdxCluster, pollingConfig,
                POLLING_MESSAGE);
    }

    @Test
    void testFlowIsRunningThenContinue() throws Exception {
        when(cloudbreakFlowService.getLastKnownFlowCheckResult(sdxCluster)).thenReturn(new FlowCheckResult(RUNNING, new FlowCheckResponse()));

        AttemptResult<Boolean> attemptResult = underTest.process();

        assertEquals(AttemptState.CONTINUE, attemptResult.getState());
    }

    @Test
    void testFlowIsFinishedWithSuccessThenFinish() throws Exception {
        when(cloudbreakFlowService.getLastKnownFlowCheckResult(sdxCluster)).thenReturn(new FlowCheckResult(FINISHED, new FlowCheckResponse()));

        AttemptResult<Boolean> attemptResult = underTest.process();

        assertEquals(AttemptState.FINISH, attemptResult.getState());
        assertTrue(attemptResult.getResult());
    }

    @Test
    void testFlowIsFinishedWithFailedThenBreakWithTheFlowFailureReason() throws Exception {
        FlowCheckResponse response = new FlowCheckResponse();
        response.setFlowType("com.sequenceiq.cloudbreak.core.flow2.cluster.sync.ClusterSyncFlowConfig");
        response.setFailedState("CLUSTER_SYNC_STATE");
        response.setReason("java.net.SocketTimeoutException: Read timed out");
        when(cloudbreakFlowService.getLastKnownFlowCheckResult(sdxCluster)).thenReturn(new FlowCheckResult(FAILED, response));

        AttemptResult<Boolean> attemptResult = underTest.process();

        assertEquals(AttemptState.BREAK, attemptResult.getState());
        assertEquals("Flow 'cluster sync' failed in state CLUSTER_SYNC_STATE: java.net.SocketTimeoutException: Read timed out",
                attemptResult.getMessage());
        assertInstanceOf(SdxWaitFlowFailedException.class, attemptResult.getCause());
    }

    @Test
    void testFlowIsFinishedWithFailedWithoutResponseThenBreakWithNoReasonMessage() throws Exception {
        when(cloudbreakFlowService.getLastKnownFlowCheckResult(sdxCluster)).thenReturn(new FlowCheckResult(FAILED, null));

        AttemptResult<Boolean> attemptResult = underTest.process();

        assertEquals(AttemptState.BREAK, attemptResult.getState());
        assertEquals("Flow failed: no failure reason was recorded", attemptResult.getMessage());
        assertInstanceOf(SdxWaitFlowFailedException.class, attemptResult.getCause());
    }

    @Test
    void testFlowIsUnknownThenBreak() throws Exception {
        when(cloudbreakFlowService.getLastKnownFlowCheckResult(sdxCluster)).thenReturn(FlowCheckResult.unknown());

        AttemptResult<Boolean> attemptResult = underTest.process();

        assertEquals(AttemptState.BREAK, attemptResult.getState());
        assertEquals("Flow " + POLLING_MESSAGE + " was either not found or the cluster has no flows, or some error happened.",
                attemptResult.getMessage());
        assertNull(attemptResult.getCause());
    }

}
