package com.sequenceiq.environment.environment.service;

import java.util.Collection;
import java.util.Set;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.common.event.Payload;
import com.sequenceiq.cloudbreak.event.ResourceEvent;
import com.sequenceiq.environment.environment.EnvironmentStatus;
import com.sequenceiq.environment.environment.domain.Environment;
import com.sequenceiq.environment.environment.dto.EnvironmentDto;
import com.sequenceiq.environment.events.EventSenderService;
import com.sequenceiq.flow.core.CommonContext;
import com.sequenceiq.flow.reactor.api.event.BaseFailedFlowEvent;

@Service
public class EnvironmentStatusUpdateService {

    private static final Logger LOGGER = LoggerFactory.getLogger(EnvironmentStatusUpdateService.class);

    private final EnvironmentService environmentService;

    private final EventSenderService eventService;

    public EnvironmentStatusUpdateService(EnvironmentService environmentService,
            EventSenderService eventService) {
        this.environmentService = environmentService;
        this.eventService = eventService;
    }

    public EnvironmentDto updateEnvironmentStatusAndNotify(CommonContext context, Payload payload, EnvironmentStatus environmentStatus,
            ResourceEvent resourceEvent, Enum<?> envState) {

        return updateEnvironmentStatusAndNotify(context, payload, environmentStatus, resourceEvent, Set.of(), envState);
    }

    public EnvironmentDto updateEnvironmentStatusAndNotify(CommonContext context, Payload payload, EnvironmentStatus environmentStatus,
            ResourceEvent resourceEvent, Collection<?> messageArgs, Enum<?> envState) {
        return findAndNotify(payload.getResourceId(), context, resourceEvent, messageArgs, envState,
                env -> environmentService.updateEnvironmentStatus(env, environmentStatus, null));
    }

    public EnvironmentDto notifyOnly(CommonContext context, Payload payload, ResourceEvent resourceEvent, Enum<?> envState) {
        return notifyOnly(context, payload, resourceEvent, Set.of(), envState);
    }

    public EnvironmentDto notifyOnly(CommonContext context, Payload payload, ResourceEvent resourceEvent,
            Collection<?> messageArgs, Enum<?> envState) {
        return findAndNotify(payload.getResourceId(), context, resourceEvent, messageArgs, envState, Function.identity());
    }

    public EnvironmentDto updateFailedEnvironmentStatusAndNotify(CommonContext context, BaseFailedFlowEvent failedFlowEvent,
            EnvironmentStatus environmentStatus, ResourceEvent resourceEvent, Enum<?> envState) {
        return updateFailedEnvironmentStatusAndNotify(context, failedFlowEvent, environmentStatus, resourceEvent, Set.of(), envState);
    }

    public EnvironmentDto updateFailedEnvironmentStatusAndNotify(CommonContext context, BaseFailedFlowEvent failedFlowEvent,
            EnvironmentStatus environmentStatus, ResourceEvent resourceEvent, Collection<?> messageArgs, Enum<?> envState) {
        return findAndNotify(failedFlowEvent.getResourceId(), context, resourceEvent, messageArgs, envState,
                env -> environmentService.updateEnvironmentStatus(env, environmentStatus, failedFlowEvent.getException().getMessage()));
    }

    private EnvironmentDto findAndNotify(long resourceId, CommonContext context, ResourceEvent resourceEvent,
            Collection<?> messageArgs, Enum<?> envState, Function<Environment, Environment> prepareEnv) {
        LOGGER.info("Flow entered into {}", envState.name());
        return environmentService.findEnvironmentById(resourceId)
                .map(environment -> {
                    EnvironmentDto environmentDto = environmentService.getEnvironmentDto(prepareEnv.apply(environment));
                    eventService.sendEventAndNotification(environmentDto, context.getFlowTriggerUserCrn(), resourceEvent, messageArgs);
                    return environmentDto;
                }).orElseThrow(() -> new IllegalStateException(
                        String.format("Flow state '%s': environment does not exist: %s", envState.name(), resourceId)
                ));
    }

    public void updateEnvironmentStatusAndNotify(Environment environment, EnvironmentStatus environmentStatus, ResourceEvent resourceEvent) {
        LOGGER.info("Update environment status from {} to {} and notify", environment.getStatus().name(), environmentStatus.name());
        Environment env = environmentService.updateEnvironmentStatus(environment, environmentStatus, null);
        EnvironmentDto environmentDto = environmentService.getEnvironmentDto(env);
        eventService.sendEventAndNotification(environmentDto, env.getCreator(), resourceEvent, Set.of(environmentStatus));
    }
}
