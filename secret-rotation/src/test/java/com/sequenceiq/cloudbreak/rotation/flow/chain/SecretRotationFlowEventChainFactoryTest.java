package com.sequenceiq.cloudbreak.rotation.flow.chain;

import static com.sequenceiq.cloudbreak.rotation.RotationFlowExecutionType.ROTATE;
import static com.sequenceiq.cloudbreak.rotation.common.TestSecretType.TEST;
import static com.sequenceiq.cloudbreak.rotation.common.TestSecretType.TEST_3;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.common.event.Payload;
import com.sequenceiq.cloudbreak.common.event.Selectable;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.config.SecretRotationFlowConfig;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.config.SecretRotationStateSelectors;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.event.SecretRotationTriggerEvent;
import com.sequenceiq.cloudbreak.rotation.flow.subrotation.event.SecretSubRotationTriggerEvent;
import com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowRotationOutcomeNotifier;
import com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowSecretRotationSupport;
import com.sequenceiq.flow.core.FlowEventContext;
import com.sequenceiq.flow.core.FlowLogService;
import com.sequenceiq.flow.core.chain.FlowChains;
import com.sequenceiq.flow.domain.ClassValue;
import com.sequenceiq.flow.domain.FlowLogWithoutPayload;

@ExtendWith(MockitoExtension.class)
public class SecretRotationFlowEventChainFactoryTest {

    private static final String RESOURCE_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1";

    private static final String FLOW_CHAIN_ID = "chain-1";

    private static final String FLOW_ID = "flow-1";

    private static final Map<String, String> MAINTENANCE_RUN_PROPERTIES =
            MaintenanceWindowSecretRotationSupport.maintenanceWindowAdditionalProperties(11L, 22L, 1);

    @Mock
    private SecretRotationFlowEventProvider secretRotationFlowEventProvider;

    @Mock
    private MaintenanceWindowRotationOutcomeNotifier maintenanceWindowRotationOutcomeNotifier;

    @Mock
    private FlowLogService flowLogService;

    @Mock
    private FlowChains flowChains;

    @InjectMocks
    private SecretRotationFlowEventChainFactory underTest;

    @BeforeEach
    void setup() throws IllegalAccessException {
        FieldUtils.writeDeclaredField(underTest, "secretRotationFlowEventProviderOptional", Optional.of(secretRotationFlowEventProvider), true);
        lenient().when(secretRotationFlowEventProvider.getSaltUpdateTriggerEvent(any())).thenReturn(sampleEvent("salt"));
        // keep default provider behavior in other tests; explicitly override in jitter-specific tests
        lenient().when(secretRotationFlowEventProvider.saltUpdateNeeded(any())).thenCallRealMethod();
    }

    @Test
    void testFlowChainCounts() {
        when(secretRotationFlowEventProvider.getPostFlowEvent(any())).thenReturn(Set.of());
        // no salt update, no post flow
        assertEquals(1, underTest.createFlowTriggerEventQueue(
                new SecretRotationFlowChainTriggerEvent(null, 1L, null, List.of(TEST), null, null)).getQueue().size());
        // salt update, no post flow
        assertEquals(2, underTest.createFlowTriggerEventQueue(
                new SecretRotationFlowChainTriggerEvent(null, 1L, null, List.of(TEST_3), null, null)).getQueue().size());

        when(secretRotationFlowEventProvider.getPostFlowEvent(any())).thenReturn(Set.of(sampleEvent("post1")));
        // salt update, post flow
        assertEquals(3, underTest.createFlowTriggerEventQueue(
                new SecretRotationFlowChainTriggerEvent(null, 1L, null, List.of(TEST_3), null, null)).getQueue().size());
    }

    @Test
    void testFlowChainShouldContainsRotationFlowIfExecutionTypeIsNull() {
        when(secretRotationFlowEventProvider.getPostFlowEvent(any())).thenReturn(Set.of());
        Queue<Selectable> flowTriggerEventQueue = underTest.createFlowTriggerEventQueue(
                new SecretRotationFlowChainTriggerEvent(null, 1L, null, List.of(TEST), null, null)).getQueue();
        assertEquals(1, flowTriggerEventQueue.size());
        assertThat(flowTriggerEventQueue.poll()).isInstanceOf(SecretRotationTriggerEvent.class);
    }

    @Test
    void testFlowChainShouldContainsSubRotationFlowIfExecutionTypeIsNotNull() {
        when(secretRotationFlowEventProvider.getPostFlowEvent(any())).thenReturn(Set.of());
        Queue<Selectable> flowTriggerEventQueue = underTest.createFlowTriggerEventQueue(
                new SecretRotationFlowChainTriggerEvent(null, 1L, null, List.of(TEST), ROTATE, null)).getQueue();
        assertEquals(1, flowTriggerEventQueue.size());
        assertThat(flowTriggerEventQueue.poll()).isInstanceOf(SecretSubRotationTriggerEvent.class);
    }

    @Test
    void chainSuccessReportsCompletedWhenTheRotationFinalized() {
        FlowLogWithoutPayload flowLog1 = flowLog(SecretRotationStateSelectors.ROTATION_FINISHED_EVENT.event(), SecretRotationFlowConfig.class);
        when(flowLogService.getFlowLogsWithoutPayloadByFlowChainIdsCreatedDesc(Set.of(FLOW_CHAIN_ID))).thenReturn(List.of(flowLog1));

        underTest.onFlowChainSuccess(FLOW_CHAIN_ID, maintenanceWindowChainTrigger());

        verify(maintenanceWindowRotationOutcomeNotifier).rotationCompleted(RESOURCE_CRN, MAINTENANCE_RUN_PROPERTIES);
    }

    @Test
    void chainSuccessDoesNotReportWhenTheRotationDidNotFinalize() {
        FlowLogWithoutPayload flowLog2 = flowLog(SecretRotationStateSelectors.ROTATION_FAILURE_HANDLED_EVENT.event(), SecretRotationFlowConfig.class);
        when(flowLogService.getFlowLogsWithoutPayloadByFlowChainIdsCreatedDesc(Set.of(FLOW_CHAIN_ID))).thenReturn(List.of(flowLog2));

        underTest.onFlowChainSuccess(FLOW_CHAIN_ID, maintenanceWindowChainTrigger());

        verifyNoInteractions(maintenanceWindowRotationOutcomeNotifier);
    }

    @Test
    void chainSuccessIgnoresRotationsNotStartedByAMaintenanceWindow() {
        underTest.onFlowChainSuccess(FLOW_CHAIN_ID, new SecretRotationFlowChainTriggerEvent(null, 1L, RESOURCE_CRN, List.of(TEST), null, Map.of()));
        underTest.onFlowChainSuccess(FLOW_CHAIN_ID,
                new SecretRotationFlowChainTriggerEvent(null, 1L, RESOURCE_CRN, List.of(TEST), ROTATE, MAINTENANCE_RUN_PROPERTIES));
        underTest.onFlowChainSuccess(FLOW_CHAIN_ID, () -> 1L);

        verifyNoInteractions(maintenanceWindowRotationOutcomeNotifier, flowLogService);
    }

    @Test
    void chainFailureBeforeTheRotationIsReportedAsFailed() {
        when(flowChains.getRootTriggerEvent(FLOW_CHAIN_ID)).thenReturn(Optional.of(Pair.of(FLOW_CHAIN_ID, maintenanceWindowChainTrigger())));
        FlowLogWithoutPayload flowLog3 = flowLog("SALT_UPDATE_FAILED_EVENT", SaltUpdateFlowConfig.class);
        when(flowLogService.findAllWithoutPayloadByFlowIdOrderByCreatedDesc(FLOW_ID)).thenReturn(List.of(flowLog3));
        when(flowLogService.getFlowLogsWithoutPayloadByFlowChainIdsCreatedDesc(Set.of(FLOW_CHAIN_ID))).thenReturn(List.of());

        underTest.onFlowChainFailure(failureContext(new IllegalStateException("salt master unreachable")));

        verify(maintenanceWindowRotationOutcomeNotifier).rotationFailed(RESOURCE_CRN, MAINTENANCE_RUN_PROPERTIES,
                "Secret rotation flow chain failed in SaltUpdateFlowConfig before the secret was rotated: salt master unreachable");
    }

    @Test
    void chainFailureAfterTheRotationIsReportedAsFailed() {
        when(flowChains.getRootTriggerEvent(FLOW_CHAIN_ID)).thenReturn(Optional.of(Pair.of(FLOW_CHAIN_ID, maintenanceWindowChainTrigger())));
        FlowLogWithoutPayload flowLog4 = flowLog("POST_FLOW_FAILED_EVENT", SaltUpdateFlowConfig.class);
        when(flowLogService.findAllWithoutPayloadByFlowIdOrderByCreatedDesc(FLOW_ID)).thenReturn(List.of(flowLog4));
        FlowLogWithoutPayload flowLog5 = flowLog(SecretRotationStateSelectors.ROTATION_FINISHED_EVENT.event(), SecretRotationFlowConfig.class);
        when(flowLogService.getFlowLogsWithoutPayloadByFlowChainIdsCreatedDesc(Set.of(FLOW_CHAIN_ID))).thenReturn(List.of(flowLog5));

        underTest.onFlowChainFailure(failureContext(null));

        verify(maintenanceWindowRotationOutcomeNotifier).rotationFailed(RESOURCE_CRN, MAINTENANCE_RUN_PROPERTIES,
                "Secret rotation flow chain failed in SaltUpdateFlowConfig after the secret was rotated");
    }

    @Test
    void chainFailureOfTheRotationFlowIsLeftToTheRotationFlow() {
        when(flowChains.getRootTriggerEvent(FLOW_CHAIN_ID)).thenReturn(Optional.of(Pair.of(FLOW_CHAIN_ID, maintenanceWindowChainTrigger())));
        FlowLogWithoutPayload flowLog6 = flowLog(SecretRotationStateSelectors.ROTATION_FAILURE_HANDLED_EVENT.event(), SecretRotationFlowConfig.class);
        when(flowLogService.findAllWithoutPayloadByFlowIdOrderByCreatedDesc(FLOW_ID)).thenReturn(List.of(flowLog6));

        underTest.onFlowChainFailure(failureContext(new IllegalStateException("rotation failed")));

        verifyNoInteractions(maintenanceWindowRotationOutcomeNotifier);
    }

    @Test
    void chainFailureIgnoresRotationsNotStartedByAMaintenanceWindow() {
        when(flowChains.getRootTriggerEvent(FLOW_CHAIN_ID)).thenReturn(Optional.of(Pair.of(FLOW_CHAIN_ID,
                new SecretRotationFlowChainTriggerEvent(null, 1L, RESOURCE_CRN, List.of(TEST), null, null))));

        underTest.onFlowChainFailure(failureContext(new IllegalStateException("anything")));

        verifyNoInteractions(maintenanceWindowRotationOutcomeNotifier, flowLogService);
    }

    @Test
    void chainFailureWithoutTriggerEventIsNotReported() {
        when(flowChains.getRootTriggerEvent(FLOW_CHAIN_ID)).thenReturn(Optional.empty());

        underTest.onFlowChainFailure(failureContext(null));

        verifyNoInteractions(maintenanceWindowRotationOutcomeNotifier, flowLogService);
    }

    private static SecretRotationFlowChainTriggerEvent maintenanceWindowChainTrigger() {
        return new SecretRotationFlowChainTriggerEvent(null, 1L, RESOURCE_CRN, List.of(TEST), null, MAINTENANCE_RUN_PROPERTIES);
    }

    private static FlowEventContext failureContext(Exception exception) {
        Payload payload = new Payload() {
            @Override
            public Long getResourceId() {
                return 1L;
            }

            @Override
            public Exception getException() {
                return exception;
            }
        };
        return new FlowEventContext(FLOW_ID, null, null, FLOW_CHAIN_ID, null, "SecretRotationFlowEventChainFactory", payload);
    }

    private static FlowLogWithoutPayload flowLog(String nextEvent, Class<?> flowType) {
        FlowLogWithoutPayload flowLog = mock(FlowLogWithoutPayload.class);
        lenient().when(flowLog.getNextEvent()).thenReturn(nextEvent);
        lenient().when(flowLog.getFlowType()).thenReturn(ClassValue.of(flowType));
        return flowLog;
    }

    // Jitter/delay behavior is removed; no additional tests needed for DelayEvent wrapping.
    private static Selectable sampleEvent(String selector) {
        return new Selectable() {
            @Override
            public String selector() {
                return selector;
            }

            @Override
            public Long getResourceId() {
                return 1L;
            }
        };
    }

    /** Stands in for a service's Salt update flow configuration; only its simple name is reported. */
    private static final class SaltUpdateFlowConfig {
    }
}
