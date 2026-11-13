package com.sequenceiq.cloudbreak.core.flow2;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;
import jakarta.ws.rs.client.Client;

import org.mockito.ArgumentCaptor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.sequenceiq.authorization.service.OwnerAssignmentService;
import com.sequenceiq.cloudbreak.quartz.configuration.scheduler.TransactionalScheduler;
import com.sequenceiq.cloudbreak.service.cluster.ClusterService;
import com.sequenceiq.cloudbreak.service.secret.service.SecretService;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.flow.core.FlowRegister;
import com.sequenceiq.flow.core.stats.FlowOperationStatisticsService;
import com.sequenceiq.flow.domain.FlowLog;
import com.sequenceiq.flow.repository.FlowChainLogRepository;
import com.sequenceiq.flow.repository.FlowLogRepository;
import com.sequenceiq.flow.repository.FlowOperationStatsRepository;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.FreeIpaV1Endpoint;
import com.sequenceiq.notification.WebSocketNotificationService;

/**
 * Shared helpers for the core flow integration tests that boot a real state machine and drive a single flow.
 * Subclasses keep their own {@code @ActiveProfiles}, {@code @ExtendWith}, and nested {@code @TestConfiguration};
 * Spring autowires the inherited {@link #flowRegister} / {@link #flowLogRepository} fields.
 */
public abstract class AbstractFlowIntegrationTest {

    @Inject
    protected FlowRegister flowRegister;

    @MockitoBean
    protected FlowLogRepository flowLogRepository;

    @MockitoBean
    protected FlowChainLogRepository flowChainLogRepository;

    @MockitoBean
    protected FlowOperationStatsRepository flowOperationStatsRepository;

    @MockitoBean
    protected OwnerAssignmentService ownerAssignmentService;

    @MockitoBean
    protected WebSocketNotificationService webSocketNotificationService;

    @MockitoBean
    protected Client client;

    @MockitoBean
    protected SecretService secretService;

    @MockitoBean
    protected FreeIpaV1Endpoint freeIpaV1Endpoint;

    @MockitoBean
    protected TransactionalScheduler scheduler;

    @MockitoBean
    protected FlowOperationStatisticsService flowOperationStatisticsService;

    @MockitoBean
    protected ClusterService clusterService;

    @MockitoBean
    protected CloudbreakFlowInformation cloudbreakFlowInformation;

    @MockitoBean
    protected StackStatusFinalizer stackStatusFinalizer;

    /**
     * Blocks until the flow leaves the running register, failing loudly with a {@code ConditionTimeoutException}
     * if it does not finalize within the timeout (a deadlocked flow), rather than silently proceeding.
     */
    protected void letItFlow(FlowIdentifier flowIdentifier) {
        await().atMost(5, TimeUnit.SECONDS)
                .pollInterval(100, TimeUnit.MILLISECONDS)
                .until(() -> flowRegister.get(flowIdentifier.getPollableId()) == null);
    }

    protected void flowFinishedSuccessfully() {
        assertFlowFinalized();
    }

    /**
     * Asserts the flow finalized (reached a terminal state and left the register) without deadlocking. Named
     * neutrally for failure-path tests, which additionally verify the flow's own failure signal - its
     * failed-state action firing the FAILED event - to prove the failure path, not the happy path, was taken.
     */
    protected void flowFinalized() {
        assertFlowFinalized();
    }

    private void assertFlowFinalized() {
        ArgumentCaptor<FlowLog> flowLog = ArgumentCaptor.forClass(FlowLog.class);
        verify(flowLogRepository, atLeastOnce()).save(flowLog.capture());
        assertTrue(flowLog.getAllValues().stream().anyMatch(FlowLog::getFinalized), "flow has not finalized");
    }
}
