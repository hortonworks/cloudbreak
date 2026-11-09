package com.sequenceiq.freeipa.flow.freeipa.provision.handler;

import static com.sequenceiq.cloudbreak.event.ResourceEvent.FREEIPA_MAINTENANCE_SCHEDULE_CREATION_FAILED;

import java.util.List;
import java.util.Optional;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.common.event.Selectable;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.flow.event.EventSelectorUtil;
import com.sequenceiq.flow.reactor.api.handler.ExceptionCatcherEventHandler;
import com.sequenceiq.flow.reactor.api.handler.HandlerEvent;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.create.FreeIpaMaintenanceWindowScheduleRequest;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.events.EventSenderService;
import com.sequenceiq.freeipa.flow.freeipa.provision.event.maintenancewindow.CreateMaintenanceScheduleRequest;
import com.sequenceiq.freeipa.flow.freeipa.provision.event.maintenancewindow.CreateMaintenanceScheduleSuccess;
import com.sequenceiq.freeipa.maintenancewindow.FreeIpaMaintenanceWindowScheduleService;
import com.sequenceiq.freeipa.service.stack.StackService;

/**
 * Creates the optional FreeIPA maintenance window schedule as a late provision step, from the request carried on the
 * flow event. Non-fatal by design: the FreeIPA is already up, so a maintenance-service
 * failure is logged and surfaced in event history (the user can re-create the schedule via the maintenance API) rather
 * than failing the provision.
 */
@Component
public class CreateMaintenanceScheduleHandler extends ExceptionCatcherEventHandler<CreateMaintenanceScheduleRequest> {

    private static final Logger LOGGER = LoggerFactory.getLogger(CreateMaintenanceScheduleHandler.class);

    @Inject
    private StackService stackService;

    @Inject
    private Optional<FreeIpaMaintenanceWindowScheduleService> maintenanceScheduleService;

    @Inject
    private EventSenderService eventSenderService;

    @Override
    public String selector() {
        return EventSelectorUtil.selector(CreateMaintenanceScheduleRequest.class);
    }

    @Override
    protected Selectable defaultFailureEvent(Long resourceId, Exception e, Event<CreateMaintenanceScheduleRequest> event) {
        // Non-fatal: never fail the provision flow because of the maintenance window schedule step.
        LOGGER.warn("Unexpected error in the FreeIPA maintenance window schedule step for stack {}", resourceId, e);
        return new CreateMaintenanceScheduleSuccess(resourceId);
    }

    @Override
    protected Selectable doAccept(HandlerEvent<CreateMaintenanceScheduleRequest> event) {
        CreateMaintenanceScheduleRequest request = event.getData();
        Long stackId = request.getResourceId();
        String scheduleJson = request.getMaintenanceWindowSchedule();
        if (StringUtils.isBlank(scheduleJson)) {
            LOGGER.debug("No maintenance window schedule requested for FreeIPA stack {}; nothing to create", stackId);
        } else {
            createScheduleQuietly(stackService.getStackById(stackId), request.getInitiatorUserCrn(), scheduleJson);
        }
        return new CreateMaintenanceScheduleSuccess(stackId);
    }

    private void createScheduleQuietly(Stack stack, String initiatorUserCrn, String scheduleJson) {
        String resourceCrn = stack.getResourceCrn();
        if (maintenanceScheduleService.isEmpty()) {
            LOGGER.warn("Maintenance service is not configured; skipping maintenance window schedule creation for FreeIPA {}", resourceCrn);
            eventSenderService.sendEventAndNotification(stack, initiatorUserCrn, FREEIPA_MAINTENANCE_SCHEDULE_CREATION_FAILED,
                    List.of("the maintenance service is not configured"));
        } else {
            try {
                FreeIpaMaintenanceWindowScheduleRequest schedule = new Json(scheduleJson).getUnchecked(FreeIpaMaintenanceWindowScheduleRequest.class);
                LOGGER.info("Creating maintenance window schedule for FreeIPA {}", resourceCrn);
                ThreadBasedUserCrnProvider.doAs(initiatorUserCrn,
                        () -> maintenanceScheduleService.get().createScheduleIfPresent(resourceCrn, schedule));
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to create the maintenance window schedule for FreeIPA {}", resourceCrn, e);
                eventSenderService.sendEventAndNotification(stack, initiatorUserCrn, FREEIPA_MAINTENANCE_SCHEDULE_CREATION_FAILED,
                        List.of(notificationReason(e)));
            }
        }
    }

    // Surface the maintenance service's 400 (validation) message to end users; any other failure gets a generic reason.
    private static String notificationReason(RuntimeException e) {
        String message = e instanceof BadRequestException ? e.getMessage() : null;
        if (StringUtils.isBlank(message)) {
            return "the maintenance service could not create the schedule";
        }
        return StringUtils.removeEnd(message.strip(), ".");
    }
}
