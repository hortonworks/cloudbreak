package com.sequenceiq.environment.environment.flow.deletion.handler;

import static com.sequenceiq.environment.environment.flow.deletion.event.EnvDeleteHandlerSelectors.DELETE_MAINTENANCE_WINDOW_SCHEDULE_EVENT;
import static com.sequenceiq.environment.environment.flow.deletion.event.EnvDeleteStateSelectors.FINISH_ENV_DELETE_EVENT;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.common.event.Selectable;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.environment.environment.dto.EnvironmentDeletionDto;
import com.sequenceiq.environment.environment.dto.EnvironmentDto;
import com.sequenceiq.environment.environment.flow.deletion.event.EnvDeleteEvent;
import com.sequenceiq.environment.maintenancewindow.EnvironmentMaintenanceWindowScheduleService;
import com.sequenceiq.flow.reactor.api.handler.ExceptionCatcherEventHandler;
import com.sequenceiq.flow.reactor.api.handler.HandlerEvent;

/**
 * Clears the ENVIRONMENT-scoped maintenance window schedule as part of environment deletion, mirroring the other
 * sub-resource teardown handlers (network, RDBMS, IdBroker, ...). The maintenance service bean is optional
 * ({@code @ConditionalOnExpression}), so it is skipped when the maintenance service is not configured. This is a
 * best-effort step: {@link EnvironmentMaintenanceWindowScheduleService#deleteEnvironmentScheduleQuietly} never throws,
 * and {@link #defaultFailureEvent} advances to finish, so a maintenance-service problem can never block deletion.
 */
@Component
public class MaintenanceWindowScheduleDeleteHandler extends ExceptionCatcherEventHandler<EnvironmentDeletionDto> {

    private static final Logger LOGGER = LoggerFactory.getLogger(MaintenanceWindowScheduleDeleteHandler.class);

    private final ObjectProvider<EnvironmentMaintenanceWindowScheduleService> maintenanceWindowScheduleService;

    public MaintenanceWindowScheduleDeleteHandler(ObjectProvider<EnvironmentMaintenanceWindowScheduleService> maintenanceWindowScheduleService) {
        this.maintenanceWindowScheduleService = maintenanceWindowScheduleService;
    }

    @Override
    public String selector() {
        return DELETE_MAINTENANCE_WINDOW_SCHEDULE_EVENT.selector();
    }

    @Override
    protected Selectable defaultFailureEvent(Long resourceId, Exception e, Event<EnvironmentDeletionDto> event) {
        // Best-effort cleanup: never fail the deletion - advance to finish even if something unexpected threw.
        LOGGER.warn("Clearing the ENVIRONMENT maintenance window schedule failed; continuing with environment deletion", e);
        return finishEvent(event.getData());
    }

    @Override
    protected Selectable doAccept(HandlerEvent<EnvironmentDeletionDto> event) {
        EnvironmentDeletionDto environmentDeletionDto = event.getData();
        EnvironmentDto environmentDto = environmentDeletionDto.getEnvironmentDto();
        maintenanceWindowScheduleService.ifAvailable(service -> service.deleteEnvironmentScheduleQuietly(environmentDto.getResourceCrn()));
        return finishEvent(environmentDeletionDto);
    }

    private static EnvDeleteEvent finishEvent(EnvironmentDeletionDto environmentDeletionDto) {
        EnvironmentDto environmentDto = environmentDeletionDto.getEnvironmentDto();
        return EnvDeleteEvent.builder()
                .withResourceId(environmentDto.getResourceId())
                .withResourceCrn(environmentDto.getResourceCrn())
                .withResourceName(environmentDto.getName())
                .withForceDelete(environmentDeletionDto.isForceDelete())
                .withSelector(FINISH_ENV_DELETE_EVENT.selector())
                .build();
    }
}
