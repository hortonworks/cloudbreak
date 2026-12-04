package com.sequenceiq.freeipa.flow.freeipa.downscale.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.common.event.Selectable;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.flow.event.EventSelectorUtil;
import com.sequenceiq.flow.reactor.api.handler.HandlerEvent;
import com.sequenceiq.freeipa.flow.freeipa.downscale.DownscaleFlowEvent;
import com.sequenceiq.freeipa.flow.freeipa.downscale.event.DownscaleFailureEvent;
import com.sequenceiq.freeipa.flow.freeipa.downscale.event.keepalive.RemoveKeepAliveEntriesRequest;
import com.sequenceiq.freeipa.flow.stack.StackEvent;
import com.sequenceiq.freeipa.service.freeipa.cleanup.KeepAliveCleanupPlan;
import com.sequenceiq.freeipa.service.freeipa.cleanup.KeepAliveEntryCleanupService;

@ExtendWith(MockitoExtension.class)
class RemoveKeepAliveEntriesHandlerTest {

    private static final Long STACK_ID = 1L;

    private static final KeepAliveCleanupPlan PLAN = new KeepAliveCleanupPlan(Set.of("removed.example.com"), "ipaserver1.example.com",
            Set.of("ipaserver1.example.com", "ipaserver2.example.com"), 1_700_000_090_000L);

    @Mock
    private KeepAliveEntryCleanupService keepAliveEntryCleanupService;

    @InjectMocks
    private RemoveKeepAliveEntriesHandler underTest;

    @Test
    void testDoAcceptRemovesKeepAliveEntriesAndReturnsFinished() {
        HandlerEvent<RemoveKeepAliveEntriesRequest> event = handlerEvent();

        Selectable result = underTest.doAccept(event);

        verify(keepAliveEntryCleanupService).removeKeepAliveEntries(eq(STACK_ID), eq(PLAN));
        assertInstanceOf(StackEvent.class, result);
        assertEquals(DownscaleFlowEvent.REMOVE_KEEPALIVE_ENTRIES_FINISHED_EVENT.event(), result.getSelector());
        assertEquals(STACK_ID, ((StackEvent) result).getResourceId());
    }

    @Test
    void testDoAcceptSwallowsServiceExceptionAndReturnsFinished() {
        HandlerEvent<RemoveKeepAliveEntriesRequest> event = handlerEvent();
        doThrow(new RuntimeException("boom")).when(keepAliveEntryCleanupService).removeKeepAliveEntries(eq(STACK_ID), eq(PLAN));

        Selectable result = underTest.doAccept(event);

        assertEquals(DownscaleFlowEvent.REMOVE_KEEPALIVE_ENTRIES_FINISHED_EVENT.event(), result.getSelector());
        assertEquals(STACK_ID, ((StackEvent) result).getResourceId());
    }

    @Test
    void testDoAcceptPassesTheExactPlanToTheService() {
        underTest.doAccept(handlerEvent());

        ArgumentCaptor<KeepAliveCleanupPlan> plan = ArgumentCaptor.forClass(KeepAliveCleanupPlan.class);
        verify(keepAliveEntryCleanupService).removeKeepAliveEntries(eq(STACK_ID), plan.capture());
        assertSame(PLAN, plan.getValue());
    }

    @Test
    void testDefaultFailureEvent() {
        Exception exception = new Exception("Failure");
        Event<RemoveKeepAliveEntriesRequest> event = mock(Event.class);

        Selectable result = underTest.defaultFailureEvent(STACK_ID, exception, event);

        assertInstanceOf(DownscaleFailureEvent.class, result);
        DownscaleFailureEvent failureEvent = (DownscaleFailureEvent) result;
        assertEquals(STACK_ID, failureEvent.getResourceId());
        assertEquals(exception, failureEvent.getException());
        assertEquals(DownscaleFlowEvent.FAILURE_EVENT.event(), failureEvent.selector());
    }

    @Test
    void testSelector() {
        assertEquals(EventSelectorUtil.selector(RemoveKeepAliveEntriesRequest.class), underTest.selector());
    }

    private HandlerEvent<RemoveKeepAliveEntriesRequest> handlerEvent() {
        HandlerEvent<RemoveKeepAliveEntriesRequest> event = mock(HandlerEvent.class);
        when(event.getData()).thenReturn(new RemoveKeepAliveEntriesRequest(STACK_ID, PLAN));
        return event;
    }
}
