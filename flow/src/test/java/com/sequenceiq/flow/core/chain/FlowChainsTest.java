package com.sequenceiq.flow.core.chain;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.common.event.Payload;
import com.sequenceiq.cloudbreak.common.event.Selectable;
import com.sequenceiq.cloudbreak.eventbus.ErrorHandlerAwareReactorEventFactory;
import com.sequenceiq.cloudbreak.eventbus.EventBus;
import com.sequenceiq.flow.core.FlowLogService;
import com.sequenceiq.flow.core.cache.FlowStatCache;
import com.sequenceiq.flow.core.chain.config.FlowTriggerEventQueue;
import com.sequenceiq.flow.service.flowlog.FlowChainLogService;

@ExtendWith(MockitoExtension.class)
class FlowChainsTest {

    private static final String PARENT_CHAIN_ID = "parent-chain";

    private static final String CHILD_CHAIN_ID = "child-chain";

    private static final String USER_CRN = "crn:cdp:iam:us-west-1:acc-1:user:user-1";

    @Mock
    private EventBus eventBus;

    @Mock
    private ErrorHandlerAwareReactorEventFactory eventFactory;

    @Mock
    private FlowLogService flowLogService;

    @Mock
    private FlowChainLogService flowChainLogService;

    @Mock
    private FlowStatCache flowStatCache;

    @Mock
    private FlowEventChainFactoryResolver flowEventChainFactoryResolver;

    @InjectMocks
    private FlowChains underTest;

    private final FlowEventChainFactory<?> parentFactory = mock(FlowEventChainFactory.class);

    private final FlowEventChainFactory<?> childFactory = mock(FlowEventChainFactory.class);

    private final Payload parentTrigger = () -> 1L;

    private final Payload childTrigger = () -> 2L;

    private final Runnable finalizer = mock(Runnable.class);

    @BeforeEach
    void setUp() {
        lenient().when(flowEventChainFactoryResolver.findByChainType("Parent")).thenReturn(Optional.of(parentFactory));
        lenient().when(flowEventChainFactoryResolver.findByChainType("Parent/Child")).thenReturn(Optional.of(childFactory));
    }

    @Test
    void finishedRootChainNotifiesItsFactoryAndRunsTheFinalizer() {
        underTest.putFlowChain(PARENT_CHAIN_ID, null, new FlowTriggerEventQueue("Parent", parentTrigger, new ConcurrentLinkedQueue<>()));

        triggerNextFlow(PARENT_CHAIN_ID);

        verify(parentFactory).onFlowChainSuccess(PARENT_CHAIN_ID, parentTrigger);
        verify(finalizer).run();
    }

    @Test
    void chainWithRemainingFlowsIsNotNotified() {
        underTest.putFlowChain(PARENT_CHAIN_ID, null, new FlowTriggerEventQueue("Parent", parentTrigger, queueOf(event("next"))));

        triggerNextFlow(PARENT_CHAIN_ID);

        verify(parentFactory, never()).onFlowChainSuccess(anyString(), any());
        verify(eventBus).notify(eq("next"), any());
        verify(finalizer, never()).run();
    }

    @Test
    void finishedNestedChainNotifiesItsOwnFactoryBeforeTheParentContinues() {
        underTest.putFlowChain(PARENT_CHAIN_ID, null, new FlowTriggerEventQueue("Parent", parentTrigger,
                queueOf(event("child-chain-trigger"), event("next"))));
        underTest.putFlowChain(CHILD_CHAIN_ID, PARENT_CHAIN_ID, new FlowTriggerEventQueue("Child", childTrigger, new ConcurrentLinkedQueue<>()));

        triggerNextFlow(CHILD_CHAIN_ID);

        verify(childFactory).onFlowChainSuccess(CHILD_CHAIN_ID, childTrigger);
        verify(parentFactory, never()).onFlowChainSuccess(anyString(), any());
        verify(eventBus).notify(eq("next"), any());
    }

    @Test
    void finishedNestedChainNotifiesBothFactoriesWhenTheParentIsFinishedToo() {
        underTest.putFlowChain(PARENT_CHAIN_ID, null, new FlowTriggerEventQueue("Parent", parentTrigger, queueOf(event("child-chain-trigger"))));
        underTest.putFlowChain(CHILD_CHAIN_ID, PARENT_CHAIN_ID, new FlowTriggerEventQueue("Child", childTrigger, new ConcurrentLinkedQueue<>()));

        triggerNextFlow(CHILD_CHAIN_ID);

        verify(childFactory).onFlowChainSuccess(CHILD_CHAIN_ID, childTrigger);
        verify(parentFactory).onFlowChainSuccess(PARENT_CHAIN_ID, parentTrigger);
        verify(finalizer).run();
    }

    @Test
    void failingSuccessCallbackDoesNotStopTheChain() {
        doThrow(new IllegalStateException("callback failed")).when(parentFactory).onFlowChainSuccess(anyString(), any());
        underTest.putFlowChain(PARENT_CHAIN_ID, null, new FlowTriggerEventQueue("Parent", parentTrigger, new ConcurrentLinkedQueue<>()));

        triggerNextFlow(PARENT_CHAIN_ID);

        verify(finalizer).run();
        verify(flowStatCache).removeByFlowChainId(PARENT_CHAIN_ID, true);
    }

    private void triggerNextFlow(String flowChainId) {
        underTest.triggerNextFlow(flowChainId, USER_CRN, Map.of(), null, Optional.of(finalizer));
    }

    private static Queue<Selectable> queueOf(Selectable... events) {
        Queue<Selectable> queue = new ConcurrentLinkedQueue<>();
        for (Selectable event : events) {
            queue.add(event);
        }
        return queue;
    }

    private static Selectable event(String selector) {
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
}
