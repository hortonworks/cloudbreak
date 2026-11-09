package com.sequenceiq.freeipa.flow.freeipa.provision.handler;

import static com.sequenceiq.cloudbreak.event.ResourceEvent.FREEIPA_MAINTENANCE_SCHEDULE_CREATION_FAILED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.cloudbreak.eventbus.EventBus;
import com.sequenceiq.flow.event.EventSelectorUtil;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.create.FreeIpaMaintenanceWindowScheduleRequest;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.events.EventSenderService;
import com.sequenceiq.freeipa.flow.freeipa.provision.event.maintenancewindow.CreateMaintenanceScheduleRequest;
import com.sequenceiq.freeipa.flow.freeipa.provision.event.maintenancewindow.CreateMaintenanceScheduleSuccess;
import com.sequenceiq.freeipa.maintenancewindow.FreeIpaMaintenanceWindowScheduleService;
import com.sequenceiq.freeipa.service.stack.StackService;

@ExtendWith(MockitoExtension.class)
class CreateMaintenanceScheduleHandlerTest {

    private static final Long STACK_ID = 1L;

    private static final String RESOURCE_CRN = "crn:cdp:freeipa:us-west-1:acc-1:freeipa:fipa-1";

    private static final String USER_CRN = "crn:cdp:iam:us-west-1:acc-1:user:1";

    @Mock
    private EventBus eventBus;

    @Mock
    private StackService stackService;

    @Mock
    private EventSenderService eventSenderService;

    @Mock
    private FreeIpaMaintenanceWindowScheduleService scheduleService;

    private CreateMaintenanceScheduleHandler underTest;

    @BeforeEach
    void setUp() {
        underTest = new CreateMaintenanceScheduleHandler();
        ReflectionTestUtils.setField(underTest, "eventBus", eventBus);
        ReflectionTestUtils.setField(underTest, "stackService", stackService);
        ReflectionTestUtils.setField(underTest, "eventSenderService", eventSenderService);
        ReflectionTestUtils.setField(underTest, "maintenanceScheduleService", Optional.of(scheduleService));
    }

    @Test
    void createsScheduleWhenRequestCarriesSchedule() {
        when(stackService.getStackById(STACK_ID)).thenReturn(stack());

        underTest.accept(new Event<>(request(scheduleJson())));

        ArgumentCaptor<FreeIpaMaintenanceWindowScheduleRequest> captor =
                ArgumentCaptor.forClass(FreeIpaMaintenanceWindowScheduleRequest.class);
        verify(scheduleService).createScheduleIfPresent(eq(RESOURCE_CRN), captor.capture());
        FreeIpaMaintenanceWindowScheduleRequest passed = captor.getValue();
        assertThat(passed.getRecurrenceKind()).isEqualTo("WEEKLY");
        assertThat(passed.getDayOfWeek()).isEqualTo("SUNDAY");
        assertThat(passed.getStartLocalTime()).isEqualTo("02:00");
        assertThat(passed.getDurationMinutes()).isEqualTo(120);
        assertThat(passed.getTimezone()).isEqualTo("America/Los_Angeles");
        verifyNoInteractions(eventSenderService);
        assertSuccessEmitted();
    }

    @Test
    void skipsWhenNoScheduleOnRequest() {
        underTest.accept(new Event<>(request(null)));

        // No schedule requested: the stack is not even loaded, nothing is created or notified.
        verifyNoInteractions(stackService, scheduleService, eventSenderService);
        assertSuccessEmitted();
    }

    @Test
    void notifiesWhenScheduleJsonIsMalformed() {
        Stack stack = stack();
        when(stackService.getStackById(STACK_ID)).thenReturn(stack);

        underTest.accept(new Event<>(request("{ not valid json")));

        // Parse failure is non-fatal and not a BadRequestException, so a generic reason is surfaced (no internal detail),
        // the schedule service is never called, and the flow still finishes.
        verify(eventSenderService).sendEventAndNotification(eq(stack), eq(USER_CRN), eq(FREEIPA_MAINTENANCE_SCHEDULE_CREATION_FAILED),
                eq(List.of("the maintenance service could not create the schedule")));
        verifyNoInteractions(scheduleService);
        assertSuccessEmitted();
    }

    @Test
    void notifiesWhenServiceNotConfigured() {
        ReflectionTestUtils.setField(underTest, "maintenanceScheduleService", Optional.empty());
        Stack stack = stack();
        when(stackService.getStackById(STACK_ID)).thenReturn(stack);

        underTest.accept(new Event<>(request(scheduleJson())));

        verify(eventSenderService).sendEventAndNotification(eq(stack), eq(USER_CRN), eq(FREEIPA_MAINTENANCE_SCHEDULE_CREATION_FAILED),
                eq(List.of("the maintenance service is not configured")));
        assertSuccessEmitted();
    }

    @Test
    void nonFatalWhenCreateFailsNotifiesAndStillFinishes() {
        Stack stack = stack();
        when(stackService.getStackById(STACK_ID)).thenReturn(stack);
        doThrow(new RuntimeException("maintenance service down"))
                .when(scheduleService).createScheduleIfPresent(eq(RESOURCE_CRN), any());

        underTest.accept(new Event<>(request(scheduleJson())));

        // A non-BadRequest failure must surface a generic reason, not the raw exception text ("maintenance service down").
        verify(eventSenderService).sendEventAndNotification(eq(stack), eq(USER_CRN), eq(FREEIPA_MAINTENANCE_SCHEDULE_CREATION_FAILED),
                eq(List.of("the maintenance service could not create the schedule")));
        assertSuccessEmitted();
    }

    @Test
    void nonFatalWhenCreateFailsWithBadRequestSurfacesValidationMessageWithoutTrailingPeriod() {
        Stack stack = stack();
        when(stackService.getStackById(STACK_ID)).thenReturn(stack);
        doThrow(new BadRequestException("Schedule must have at least one occurrence within the next 90 days."))
                .when(scheduleService).createScheduleIfPresent(eq(RESOURCE_CRN), any());

        underTest.accept(new Event<>(request(scheduleJson())));

        // The maintenance service's 400 validation message is passed through to the user, with its trailing period trimmed.
        verify(eventSenderService).sendEventAndNotification(eq(stack), eq(USER_CRN), eq(FREEIPA_MAINTENANCE_SCHEDULE_CREATION_FAILED),
                eq(List.of("Schedule must have at least one occurrence within the next 90 days")));
        assertSuccessEmitted();
    }

    private void assertSuccessEmitted() {
        ArgumentCaptor<Event> captor = ArgumentCaptor.forClass(Event.class);
        verify(eventBus).notify(eq(EventSelectorUtil.selector(CreateMaintenanceScheduleSuccess.class)), captor.capture());
        assertInstanceOf(CreateMaintenanceScheduleSuccess.class, captor.getValue().getData());
    }

    private static String scheduleJson() {
        return new Json(weeklySchedule()).getValue();
    }

    private static FreeIpaMaintenanceWindowScheduleRequest weeklySchedule() {
        FreeIpaMaintenanceWindowScheduleRequest schedule = new FreeIpaMaintenanceWindowScheduleRequest();
        schedule.setName("weekly-window");
        schedule.setRecurrenceKind("WEEKLY");
        schedule.setTimezone("America/Los_Angeles");
        schedule.setDurationMinutes(120);
        schedule.setStartLocalTime("02:00");
        schedule.setDayOfWeek("SUNDAY");
        return schedule;
    }

    private static CreateMaintenanceScheduleRequest request(String scheduleJson) {
        return new CreateMaintenanceScheduleRequest(STACK_ID, USER_CRN, scheduleJson);
    }

    private static Stack stack() {
        Stack stack = new Stack();
        stack.setId(STACK_ID);
        stack.setResourceCrn(RESOURCE_CRN);
        return stack;
    }
}
