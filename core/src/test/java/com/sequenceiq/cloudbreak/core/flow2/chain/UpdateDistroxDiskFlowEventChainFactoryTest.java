package com.sequenceiq.cloudbreak.core.flow2.chain;

import static com.cloudera.thunderhead.service.common.usage.UsageProto.CDPClusterStatus.Value.DISK_UPDATE_FAILED;
import static com.cloudera.thunderhead.service.common.usage.UsageProto.CDPClusterStatus.Value.DISK_UPDATE_FINISHED;
import static com.cloudera.thunderhead.service.common.usage.UsageProto.CDPClusterStatus.Value.DISK_UPDATE_STARTED;
import static com.cloudera.thunderhead.service.common.usage.UsageProto.CDPClusterStatus.Value.UNSET;
import static com.sequenceiq.cloudbreak.core.flow2.chain.FlowChainTriggers.DISTROX_DISK_UPDATE_CHAIN_TRIGGER_EVENT;
import static com.sequenceiq.cloudbreak.core.flow2.chain.FlowChainTriggers.FULL_START_TRIGGER_EVENT;
import static com.sequenceiq.cloudbreak.core.flow2.chain.FlowChainTriggers.FULL_STOP_TRIGGER_EVENT;
import static com.sequenceiq.cloudbreak.core.flow2.cluster.disk.resize.DiskResizeEvent.DISK_RESIZE_TRIGGER_EVENT;
import static com.sequenceiq.cloudbreak.core.flow2.cluster.verticalscale.diskupdate.DistroXDiskUpdateStateSelectors.DATAHUB_DISK_UPDATE_VALIDATION_EVENT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.MockitoAnnotations;

import com.cloudera.thunderhead.service.common.usage.UsageProto;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.DiskType;
import com.sequenceiq.cloudbreak.common.event.Selectable;
import com.sequenceiq.cloudbreak.common.mappable.CloudPlatform;
import com.sequenceiq.cloudbreak.core.flow2.cluster.disk.resize.DiskResizeState;
import com.sequenceiq.cloudbreak.core.flow2.cluster.disk.resize.request.DiskResizeRequest;
import com.sequenceiq.cloudbreak.core.flow2.cluster.salt.update.SaltUpdateEvent;
import com.sequenceiq.cloudbreak.core.flow2.cluster.salt.update.SaltUpdateState;
import com.sequenceiq.cloudbreak.core.flow2.cluster.start.ClusterStartState;
import com.sequenceiq.cloudbreak.core.flow2.cluster.stop.ClusterStopState;
import com.sequenceiq.cloudbreak.core.flow2.cluster.verticalscale.diskupdate.DistroXDiskUpdateState;
import com.sequenceiq.cloudbreak.core.flow2.cluster.verticalscale.diskupdate.event.DistroXDiskUpdateEvent;
import com.sequenceiq.cloudbreak.core.flow2.event.DistroXDiskUpdateTriggerEvent;
import com.sequenceiq.cloudbreak.core.flow2.stack.start.StackStartState;
import com.sequenceiq.cloudbreak.core.flow2.stack.stop.StackStopState;
import com.sequenceiq.cloudbreak.reactor.api.event.StackEvent;
import com.sequenceiq.flow.core.FlowState;
import com.sequenceiq.flow.core.chain.config.FlowTriggerEventQueue;
import com.sequenceiq.flow.core.chain.finalize.flowevents.FlowChainFinalizePayload;
import com.sequenceiq.flow.core.chain.init.flowevents.FlowChainInitPayload;

class UpdateDistroxDiskFlowEventChainFactoryTest {

    private static final Long STACK_ID = 1L;

    private static final String GROUP = "master";

    private static final String VOLUME_TYPE = "gp3";

    private static final int SIZE = 200;

    private static final String DISK_TYPE = DiskType.DATABASE_DISK.name();

    private static final String CLUSTER_NAME = "test-cluster";

    private static final String ACCOUNT_ID = "test-account";

    @InjectMocks
    private UpdateDistroxDiskFlowEventChainFactory underTest;

    @BeforeEach
    void setUp() {
        underTest = new UpdateDistroxDiskFlowEventChainFactory();
        MockitoAnnotations.openMocks(this);
    }

    @Test
    void testInitEvent() {
        assertEquals(DISTROX_DISK_UPDATE_CHAIN_TRIGGER_EVENT, underTest.initEvent());
    }

    @Test
    void testCreateFlowTriggerEventQueueForNonGcpDoesNotStopAndStartStack() {
        DistroXDiskUpdateTriggerEvent triggerEvent = triggerEvent(CloudPlatform.AWS.name(), true);

        FlowTriggerEventQueue flowTriggerEventQueue = underTest.createFlowTriggerEventQueue(triggerEvent);
        assertEquals(triggerEvent, flowTriggerEventQueue.getTriggerEvent());

        Queue<Selectable> queue = flowTriggerEventQueue.getQueue();
        assertEquals(5, queue.size());
        assertInstanceOf(FlowChainInitPayload.class, queue.remove());
        assertSaltUpdateEvent(queue.remove());
        assertDistroXDiskUpdateEvent(queue.remove());
        assertDiskResizeEvent(queue.remove());
        assertInstanceOf(FlowChainFinalizePayload.class, queue.remove());
    }

    @Test
    void testCreateFlowTriggerEventQueueForGcpDiskTypeChangeStopsAndStartsStack() {
        DistroXDiskUpdateTriggerEvent triggerEvent = triggerEvent(CloudPlatform.GCP.name(), true);

        FlowTriggerEventQueue flowTriggerEventQueue = underTest.createFlowTriggerEventQueue(triggerEvent);
        assertEquals(triggerEvent, flowTriggerEventQueue.getTriggerEvent());

        Queue<Selectable> queue = flowTriggerEventQueue.getQueue();
        assertEquals(7, queue.size());
        assertInstanceOf(FlowChainInitPayload.class, queue.remove());
        assertSaltUpdateEvent(queue.remove());
        assertStackEvent(queue.remove(), FULL_STOP_TRIGGER_EVENT);
        assertDistroXDiskUpdateEvent(queue.remove());
        assertStackEvent(queue.remove(), FULL_START_TRIGGER_EVENT);
        assertDiskResizeEvent(queue.remove());
        assertInstanceOf(FlowChainFinalizePayload.class, queue.remove());
    }

    @Test
    void testCreateFlowTriggerEventQueueForGcpSizeOnlyChangeDoesNotStopAndStartStack() {
        DistroXDiskUpdateTriggerEvent triggerEvent = triggerEvent(CloudPlatform.GCP.name(), false);

        FlowTriggerEventQueue flowTriggerEventQueue = underTest.createFlowTriggerEventQueue(triggerEvent);

        Queue<Selectable> queue = flowTriggerEventQueue.getQueue();
        assertEquals(5, queue.size());
        assertInstanceOf(FlowChainInitPayload.class, queue.remove());
        assertSaltUpdateEvent(queue.remove());
        assertDistroXDiskUpdateEvent(queue.remove());
        assertDiskResizeEvent(queue.remove());
        assertInstanceOf(FlowChainFinalizePayload.class, queue.remove());
    }

    @Test
    void testCreateFlowTriggerEventQueueWithoutCloudPlatformDoesNotStopAndStartStack() {
        DistroXDiskUpdateTriggerEvent triggerEvent = triggerEvent(null, true);

        Queue<Selectable> queue = underTest.createFlowTriggerEventQueue(triggerEvent).getQueue();

        assertEquals(5, queue.size());
        assertInstanceOf(FlowChainInitPayload.class, queue.remove());
        assertSaltUpdateEvent(queue.remove());
        assertDistroXDiskUpdateEvent(queue.remove());
        assertDiskResizeEvent(queue.remove());
        assertInstanceOf(FlowChainFinalizePayload.class, queue.remove());
    }

    @Test
    void testCreateFlowTriggerEventQueueMatchesGcpCaseInsensitively() {
        DistroXDiskUpdateTriggerEvent triggerEvent = triggerEvent("gcp", true);

        Queue<Selectable> queue = underTest.createFlowTriggerEventQueue(triggerEvent).getQueue();

        assertEquals(7, queue.size());
        assertInstanceOf(FlowChainInitPayload.class, queue.remove());
        assertSaltUpdateEvent(queue.remove());
        assertStackEvent(queue.remove(), FULL_STOP_TRIGGER_EVENT);
        assertDistroXDiskUpdateEvent(queue.remove());
        assertStackEvent(queue.remove(), FULL_START_TRIGGER_EVENT);
        assertDiskResizeEvent(queue.remove());
        assertInstanceOf(FlowChainFinalizePayload.class, queue.remove());
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("useCaseForFlowState")
    void testGetUseCaseForFlowState(Enum<? extends FlowState> flowState, UsageProto.CDPClusterStatus.Value expectedUseCase) {
        assertEquals(expectedUseCase, underTest.getUseCaseForFlowState(flowState));
    }

    private static Stream<Arguments> useCaseForFlowState() {
        return Stream.of(
                // the chain starts with the salt update flow, so its init state marks the start of the disk update
                Arguments.of(SaltUpdateState.INIT_STATE, DISK_UPDATE_STARTED),
                // the disk resize flow is the last flow of the chain (on every platform), so its finished state ends the use case
                Arguments.of(DiskResizeState.DISK_UPDATE_FINISHED_STATE, DISK_UPDATE_FINISHED),
                // a failure in any flow of the chain is a failed disk update
                Arguments.of(SaltUpdateState.SALT_UPDATE_FAILED_STATE, DISK_UPDATE_FAILED),
                Arguments.of(StackStopState.STOP_FAILED_STATE, DISK_UPDATE_FAILED),
                Arguments.of(ClusterStopState.CLUSTER_STOP_FAILED_STATE, DISK_UPDATE_FAILED),
                Arguments.of(DistroXDiskUpdateState.DATAHUB_DISK_UPDATE_FAILED_STATE, DISK_UPDATE_FAILED),
                Arguments.of(StackStartState.START_FAILED_STATE, DISK_UPDATE_FAILED),
                Arguments.of(ClusterStartState.CLUSTER_START_FAILED_STATE, DISK_UPDATE_FAILED),
                Arguments.of(DiskResizeState.DISK_UPDATE_FAILED_STATE, DISK_UPDATE_FAILED),
                // only the salt update INIT_STATE starts the use case, not the INIT_STATE of the later flows
                Arguments.of(DistroXDiskUpdateState.INIT_STATE, UNSET),
                Arguments.of(DiskResizeState.INIT_STATE, UNSET),
                Arguments.of(SaltUpdateState.SALT_UPDATE_FINISHED_STATE, UNSET),
                Arguments.of(DistroXDiskUpdateState.DATAHUB_DISK_UPDATE_STATE, UNSET),
                Arguments.of(DistroXDiskUpdateState.DATAHUB_DISK_UPDATE_FINISHED_STATE, UNSET),
                Arguments.of(StackStopState.STOP_FINISHED_STATE, UNSET),
                Arguments.of(StackStartState.START_FINISHED_STATE, UNSET)
        );
    }

    @Test
    void testOnlyTheLastFlowOfTheChainReportsFinishedAndOnlyTheFirstReportsStarted() {
        List<Enum<? extends FlowState>> finishedStates = chainFlowStates().stream()
                .filter(state -> DISK_UPDATE_FINISHED == underTest.getUseCaseForFlowState(state))
                .toList();
        List<Enum<? extends FlowState>> startedStates = chainFlowStates().stream()
                .filter(state -> DISK_UPDATE_STARTED == underTest.getUseCaseForFlowState(state))
                .toList();

        assertEquals(List.of(DiskResizeState.DISK_UPDATE_FINISHED_STATE), finishedStates);
        assertEquals(List.of(SaltUpdateState.INIT_STATE), startedStates);
    }

    private static List<Enum<? extends FlowState>> chainFlowStates() {
        List<Enum<? extends FlowState>> states = new ArrayList<>();
        states.addAll(Arrays.asList(SaltUpdateState.values()));
        states.addAll(Arrays.asList(StackStopState.values()));
        states.addAll(Arrays.asList(ClusterStopState.values()));
        states.addAll(Arrays.asList(DistroXDiskUpdateState.values()));
        states.addAll(Arrays.asList(StackStartState.values()));
        states.addAll(Arrays.asList(ClusterStartState.values()));
        states.addAll(Arrays.asList(DiskResizeState.values()));
        return states;
    }

    private DistroXDiskUpdateTriggerEvent triggerEvent(String cloudPlatform, boolean diskTypeChangeRequested) {
        return DistroXDiskUpdateTriggerEvent.builder()
                .withSelector(DISTROX_DISK_UPDATE_CHAIN_TRIGGER_EVENT)
                .withResourceId(STACK_ID)
                .withClusterName(CLUSTER_NAME)
                .withAccountId(ACCOUNT_ID)
                .withCloudPlatform(cloudPlatform)
                .withStackId(STACK_ID)
                .withVolumeType(VOLUME_TYPE)
                .withSize(SIZE)
                .withGroup(GROUP)
                .withDiskType(DISK_TYPE)
                .withDiskTypeChangeRequested(diskTypeChangeRequested)
                .build();
    }

    private void assertSaltUpdateEvent(Selectable event) {
        assertEquals(SaltUpdateEvent.SALT_UPDATE_EVENT.event(), event.selector());
        assertInstanceOf(StackEvent.class, event);
        assertEquals(STACK_ID, event.getResourceId());
    }

    private void assertStackEvent(Selectable event, String selector) {
        assertEquals(selector, event.selector());
        assertInstanceOf(StackEvent.class, event);
        assertEquals(STACK_ID, event.getResourceId());
    }

    private void assertDiskResizeEvent(Selectable event) {
        assertEquals(DISK_RESIZE_TRIGGER_EVENT.event(), event.selector());
        assertInstanceOf(DiskResizeRequest.class, event);
        DiskResizeRequest diskResizeRequest = (DiskResizeRequest) event;
        assertEquals(STACK_ID, diskResizeRequest.getResourceId());
        assertEquals(GROUP, diskResizeRequest.getInstanceGroup());
    }

    private void assertDistroXDiskUpdateEvent(Selectable event) {
        assertEquals(DATAHUB_DISK_UPDATE_VALIDATION_EVENT.selector(), event.selector());
        assertInstanceOf(DistroXDiskUpdateEvent.class, event);
        DistroXDiskUpdateEvent diskUpdateEvent = (DistroXDiskUpdateEvent) event;
        assertEquals(STACK_ID, diskUpdateEvent.getResourceId());
        assertEquals(STACK_ID, diskUpdateEvent.getStackId());
        assertEquals(GROUP, diskUpdateEvent.getGroup());
        assertEquals(VOLUME_TYPE, diskUpdateEvent.getVolumeType());
        assertEquals(SIZE, diskUpdateEvent.getSize());
        assertEquals(DISK_TYPE, diskUpdateEvent.getDiskType());
        assertEquals(CLUSTER_NAME, diskUpdateEvent.getClusterName());
        assertEquals(ACCOUNT_ID, diskUpdateEvent.getAccountId());
    }
}
