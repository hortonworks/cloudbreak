package com.sequenceiq.freeipa.flow.stack.termination.action;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.DetailedStackStatus;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.flow.stack.StackFailureEvent;
import com.sequenceiq.freeipa.flow.stack.termination.StackTerminationContext;
import com.sequenceiq.freeipa.maintenancewindow.FreeIpaMaintenanceWindowScheduleService;
import com.sequenceiq.freeipa.service.stack.StackUpdater;

@ExtendWith(MockitoExtension.class)
class StackTerminationServiceTest {

    private static final Long STACK_ID = 1L;

    private static final String RESOURCE_CRN = "crn:cdp:freeipa:us-west-1:acc:freeipa:fi-1";

    @Mock
    private TerminationService terminationService;

    @Mock
    private StackUpdater stackUpdater;

    @Mock
    private FreeIpaMaintenanceWindowScheduleService scheduleServiceBean;

    @InjectMocks
    private StackTerminationService underTest;

    @Mock
    private StackTerminationContext context;

    @Mock
    private Stack stack;

    @BeforeEach
    void injectScheduleService() {
        ReflectionTestUtils.setField(underTest, "freeIpaMaintenanceWindowScheduleService", Optional.of(scheduleServiceBean));
    }

    @Test
    void finishStackTerminationFinalizesAndClearsSchedule() {
        when(stack.getId()).thenReturn(STACK_ID);
        when(stack.getResourceCrn()).thenReturn(RESOURCE_CRN);
        when(context.getStack()).thenReturn(stack);

        underTest.finishStackTermination(context, null);

        // The maintenance DELETE must run before finalizeTermination: once the stack is marked terminated, the
        // FREEIPA-scope authorization lookup returns empty and the delete is rejected with 403.
        InOrder inOrder = inOrder(scheduleServiceBean, terminationService);
        inOrder.verify(scheduleServiceBean).clearScheduleQuietly(RESOURCE_CRN);
        inOrder.verify(terminationService).finalizeTermination(STACK_ID);
    }

    @Test
    void forcedTerminationErrorFinalizesAndClearsSchedule() {
        when(stack.getId()).thenReturn(STACK_ID);
        when(stack.getResourceCrn()).thenReturn(RESOURCE_CRN);

        underTest.handleStackTerminationError(stack, null, true);

        InOrder inOrder = inOrder(scheduleServiceBean, terminationService);
        inOrder.verify(scheduleServiceBean).clearScheduleQuietly(RESOURCE_CRN);
        inOrder.verify(terminationService).finalizeTermination(STACK_ID);
    }

    @Test
    void nonForcedTerminationErrorMarksFailedAndDoesNotClearSchedule() {
        StackFailureEvent payload = new StackFailureEvent(STACK_ID, new RuntimeException("boom"), null);

        underTest.handleStackTerminationError(stack, payload, false);

        verify(stackUpdater).updateStackStatus(eq(stack), eq(DetailedStackStatus.DELETE_FAILED), any());
        verify(terminationService, never()).finalizeTermination(any());
        verifyNoInteractions(scheduleServiceBean);
    }

    @Test
    void finishStackTerminationIsNoOpOnScheduleWhenServiceUnavailable() {
        ReflectionTestUtils.setField(underTest, "freeIpaMaintenanceWindowScheduleService", Optional.empty());
        when(stack.getId()).thenReturn(STACK_ID);
        when(context.getStack()).thenReturn(stack);

        assertThatCode(() -> underTest.finishStackTermination(context, null)).doesNotThrowAnyException();

        verify(terminationService).finalizeTermination(STACK_ID);
        verifyNoInteractions(scheduleServiceBean);
    }
}
