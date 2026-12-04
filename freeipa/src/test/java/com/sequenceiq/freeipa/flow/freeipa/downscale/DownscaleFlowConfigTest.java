package com.sequenceiq.freeipa.flow.freeipa.downscale;

import static com.sequenceiq.freeipa.flow.freeipa.downscale.DownscaleFlowEvent.FAILURE_EVENT;
import static com.sequenceiq.freeipa.flow.freeipa.downscale.DownscaleFlowEvent.PLAN_KEEPALIVE_CLEANUP_FINISHED_EVENT;
import static com.sequenceiq.freeipa.flow.freeipa.downscale.DownscaleFlowEvent.REMOVE_INSTANCES_FAILED_EVENT;
import static com.sequenceiq.freeipa.flow.freeipa.downscale.DownscaleFlowEvent.REMOVE_INSTANCES_FINISHED_EVENT;
import static com.sequenceiq.freeipa.flow.freeipa.downscale.DownscaleFlowEvent.REMOVE_KEEPALIVE_ENTRIES_FINISHED_EVENT;
import static com.sequenceiq.freeipa.flow.freeipa.downscale.DownscaleFlowEvent.STOP_FREEIPA_REPLICATION_FINISHED;
import static com.sequenceiq.freeipa.flow.freeipa.downscale.DownscaleState.DOWNSCALE_FAIL_STATE;
import static com.sequenceiq.freeipa.flow.freeipa.downscale.DownscaleState.DOWNSCALE_PLAN_KEEPALIVE_CLEANUP_STATE;
import static com.sequenceiq.freeipa.flow.freeipa.downscale.DownscaleState.DOWNSCALE_REMOVE_INSTANCES_STATE;
import static com.sequenceiq.freeipa.flow.freeipa.downscale.DownscaleState.DOWNSCALE_REMOVE_KEEPALIVE_ENTRIES_STATE;
import static com.sequenceiq.freeipa.flow.freeipa.downscale.DownscaleState.DOWNSCALE_REMOVE_SERVERS_STATE;
import static com.sequenceiq.freeipa.flow.freeipa.downscale.DownscaleState.DOWNSCALE_STOP_FREEIPA_REPLICATION_STATE;
import static com.sequenceiq.freeipa.flow.freeipa.downscale.DownscaleState.DOWNSCALE_STOP_TELEMETRY_STATE;
import static com.sequenceiq.freeipa.flow.freeipa.downscale.DownscaleState.FINAL_STATE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.sequenceiq.flow.core.config.AbstractFlowConfiguration.Transition;

class DownscaleFlowConfigTest {

    private final DownscaleFlowConfig underTest = new DownscaleFlowConfig();

    @Test
    void stopFreeIpaReplicationTransitionsIntoPlanKeepAliveCleanup() {
        Transition<DownscaleState, DownscaleFlowEvent> transition = findTransition(DOWNSCALE_STOP_FREEIPA_REPLICATION_STATE);

        assertEquals(DOWNSCALE_PLAN_KEEPALIVE_CLEANUP_STATE, transition.getTarget());
        assertEquals(STOP_FREEIPA_REPLICATION_FINISHED, transition.getEvent());
    }

    @Test
    void planKeepAliveCleanupTransitionsIntoRemoveKeepAliveEntries() {
        Transition<DownscaleState, DownscaleFlowEvent> transition = findTransition(DOWNSCALE_PLAN_KEEPALIVE_CLEANUP_STATE);

        assertEquals(DOWNSCALE_REMOVE_KEEPALIVE_ENTRIES_STATE, transition.getTarget());
        assertEquals(PLAN_KEEPALIVE_CLEANUP_FINISHED_EVENT, transition.getEvent());
    }

    @Test
    void planKeepAliveCleanupFailsWithTheDefaultFailureEvent() {
        Transition<DownscaleState, DownscaleFlowEvent> transition = findTransition(DOWNSCALE_PLAN_KEEPALIVE_CLEANUP_STATE);

        assertEquals(FAILURE_EVENT, transition.getFailureEvent());
    }

    @Test
    void planKeepAliveCleanupIsReachedOnlyThroughStopFreeIpaReplication() {
        List<Transition<DownscaleState, DownscaleFlowEvent>> transitionsIntoPlan = underTest.getTransitions().stream()
                .filter(transition -> transition.getTarget() == DOWNSCALE_PLAN_KEEPALIVE_CLEANUP_STATE)
                .toList();

        assertEquals(1, transitionsIntoPlan.size());
        assertEquals(DOWNSCALE_STOP_FREEIPA_REPLICATION_STATE, transitionsIntoPlan.get(0).getSource());
    }

    @Test
    void removeKeepAliveEntriesTransitionsIntoStopTelemetry() {
        Transition<DownscaleState, DownscaleFlowEvent> transition = findTransition(DOWNSCALE_REMOVE_KEEPALIVE_ENTRIES_STATE);

        assertEquals(DOWNSCALE_STOP_TELEMETRY_STATE, transition.getTarget());
        assertEquals(REMOVE_KEEPALIVE_ENTRIES_FINISHED_EVENT, transition.getEvent());
    }

    @Test
    void removeKeepAliveEntriesFailsWithTheDefaultFailureEvent() {
        Transition<DownscaleState, DownscaleFlowEvent> transition = findTransition(DOWNSCALE_REMOVE_KEEPALIVE_ENTRIES_STATE);

        assertEquals(FAILURE_EVENT, transition.getFailureEvent());
    }

    @Test
    void removeKeepAliveEntriesIsReachedOnlyThroughPlanKeepAliveCleanup() {
        List<Transition<DownscaleState, DownscaleFlowEvent>> transitionsIntoRemoveKeepAliveEntries = underTest.getTransitions().stream()
                .filter(transition -> transition.getTarget() == DOWNSCALE_REMOVE_KEEPALIVE_ENTRIES_STATE)
                .toList();

        assertEquals(1, transitionsIntoRemoveKeepAliveEntries.size());
        assertEquals(DOWNSCALE_PLAN_KEEPALIVE_CLEANUP_STATE, transitionsIntoRemoveKeepAliveEntries.get(0).getSource());
    }

    /**
     * The departing VMs must still be up: once they are terminated, the deleter's replication agreements to them hang and hold back the
     * replication of the delete to the other servers.
     */
    @Test
    void planAndRemoveKeepAliveEntriesRunInOrderBeforeTheInstancesAreRemoved() {
        List<DownscaleState> order = stateOrder();

        assertTrue(order.indexOf(DOWNSCALE_STOP_FREEIPA_REPLICATION_STATE) < order.indexOf(DOWNSCALE_PLAN_KEEPALIVE_CLEANUP_STATE));
        assertTrue(order.indexOf(DOWNSCALE_PLAN_KEEPALIVE_CLEANUP_STATE) < order.indexOf(DOWNSCALE_REMOVE_KEEPALIVE_ENTRIES_STATE));
        assertTrue(order.indexOf(DOWNSCALE_REMOVE_KEEPALIVE_ENTRIES_STATE) < order.indexOf(DOWNSCALE_REMOVE_INSTANCES_STATE));
        assertTrue(order.indexOf(DOWNSCALE_REMOVE_INSTANCES_STATE) < order.indexOf(DOWNSCALE_REMOVE_SERVERS_STATE));
    }

    @Test
    void removeInstancesStillTransitionsIntoRemoveServers() {
        Transition<DownscaleState, DownscaleFlowEvent> transition = findTransition(DOWNSCALE_REMOVE_INSTANCES_STATE);

        assertEquals(DOWNSCALE_REMOVE_SERVERS_STATE, transition.getTarget());
        assertEquals(REMOVE_INSTANCES_FINISHED_EVENT, transition.getEvent());
        assertEquals(REMOVE_INSTANCES_FAILED_EVENT, transition.getFailureEvent());
    }

    @Test
    void everyStateExceptTerminalOnesIsATransitionSource() {
        Set<DownscaleState> sourceStates = underTest.getTransitions().stream()
                .map(Transition::getSource)
                .collect(Collectors.toSet());

        Set<DownscaleState> expectedSources = Arrays.stream(DownscaleState.values())
                .filter(state -> state != FINAL_STATE && state != DOWNSCALE_FAIL_STATE)
                .collect(Collectors.toSet());

        assertEquals(expectedSources, sourceStates);
    }

    private List<DownscaleState> stateOrder() {
        List<DownscaleState> order = new ArrayList<>();
        DownscaleState state = DownscaleState.INIT_STATE;
        while (state != FINAL_STATE && !order.contains(state)) {
            order.add(state);
            state = findTransition(state).getTarget();
        }
        order.add(state);
        return order;
    }

    private Transition<DownscaleState, DownscaleFlowEvent> findTransition(DownscaleState source) {
        return underTest.getTransitions().stream()
                .filter(transition -> transition.getSource() == source)
                .findFirst()
                .orElseThrow(() -> new AssertionError("Transition from " + source + " is missing."));
    }
}
