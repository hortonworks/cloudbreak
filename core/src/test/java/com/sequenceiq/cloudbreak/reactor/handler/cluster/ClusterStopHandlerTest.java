package com.sequenceiq.cloudbreak.reactor.handler.cluster;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.cluster.api.ClusterApi;
import com.sequenceiq.cloudbreak.cluster.api.ClusterStatusService;
import com.sequenceiq.cloudbreak.common.exception.CloudbreakServiceException;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.cloudbreak.eventbus.EventBus;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.ClusterStopRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.ClusterStopResult;
import com.sequenceiq.cloudbreak.service.cluster.ClusterApiConnectors;
import com.sequenceiq.cloudbreak.service.stack.StackService;
import com.sequenceiq.flow.event.EventSelectorUtil;

@ExtendWith(MockitoExtension.class)
class ClusterStopHandlerTest {

    private static final long STACK_ID = 1L;

    @Mock
    private StackService stackService;

    @Mock
    private EventBus eventBus;

    @Mock
    private ClusterApiConnectors apiConnectors;

    @Mock
    private ClusterApi clusterApi;

    @Mock
    private ClusterStatusService clusterStatusService;

    @InjectMocks
    private ClusterStopHandler underTest;

    private final Stack stack = new Stack();

    @BeforeEach
    void setUp() {
        when(stackService.getByIdWithListsInTransaction(STACK_ID)).thenReturn(stack);
        when(apiConnectors.getConnector(stack)).thenReturn(clusterApi);
        when(clusterApi.clusterStatusService()).thenReturn(clusterStatusService);
    }

    @Test
    void testAcceptStopsTheClusterIfClusterManagerIsRunningOrBusy() throws Exception {
        ClusterStopRequest request = new ClusterStopRequest(STACK_ID);
        when(clusterStatusService.isClusterManagerRunningOrBusy()).thenReturn(true);

        underTest.accept(Event.wrap(request));

        verify(clusterApi).stopCluster(true);
        ClusterStopResult result = captureResult();
        assertSame(request, result.getRequest());
        assertNull(result.getRequest().getException());
    }

    @Test
    void testAcceptDoesNotStopTheClusterIfClusterManagerIsNotRunningNorBusy() throws Exception {
        ClusterStopRequest request = new ClusterStopRequest(STACK_ID);
        when(clusterStatusService.isClusterManagerRunningOrBusy()).thenReturn(false);

        underTest.accept(Event.wrap(request));

        verify(clusterApi, never()).stopCluster(true);
        ClusterStopResult result = captureResult();
        assertSame(request, result.getRequest());
        assertNull(result.getRequest().getException());
    }

    @Test
    void testAcceptNotifiesWithFailureIfStopFails() throws Exception {
        ClusterStopRequest request = new ClusterStopRequest(STACK_ID);
        when(clusterStatusService.isClusterManagerRunningOrBusy()).thenReturn(true);
        CloudbreakServiceException exception = new CloudbreakServiceException("stop failed");
        doThrow(exception).when(clusterApi).stopCluster(true);

        underTest.accept(Event.wrap(request));

        ClusterStopResult result = captureResult(EventSelectorUtil.failureSelector(ClusterStopResult.class));
        assertEquals("stop failed", result.getStatusReason());
        assertSame(exception, result.getErrorDetails());
    }

    private ClusterStopResult captureResult() {
        return captureResult(EventSelectorUtil.selector(ClusterStopResult.class));
    }

    private ClusterStopResult captureResult(String selector) {
        ArgumentCaptor<Event<ClusterStopResult>> captor = ArgumentCaptor.forClass(Event.class);
        verify(eventBus).notify(eq(selector), captor.capture());
        return captor.getValue().getData();
    }
}
