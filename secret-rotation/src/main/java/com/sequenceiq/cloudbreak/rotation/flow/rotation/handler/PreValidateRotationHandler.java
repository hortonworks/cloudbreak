package com.sequenceiq.cloudbreak.rotation.flow.rotation.handler;

import static com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowSecretRotationSupport.failureReason;

import java.util.Optional;

import jakarta.inject.Inject;

import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.common.event.Selectable;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.cloudbreak.rotation.RotationFlowExecutionType;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.event.PreValidateRotationFinishedEvent;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.event.PreValidateRotationSuppressedSuccessEvent;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.event.PreValidateRotationTriggerEvent;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.event.RotationFailedEvent;
import com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowRotationOutcomeNotifier;
import com.sequenceiq.cloudbreak.rotation.service.SecretRotationOrchestrationService;
import com.sequenceiq.flow.event.EventSelectorUtil;
import com.sequenceiq.flow.reactor.api.handler.ExceptionCatcherEventHandler;
import com.sequenceiq.flow.reactor.api.handler.HandlerEvent;

@Component
public class PreValidateRotationHandler extends ExceptionCatcherEventHandler<PreValidateRotationTriggerEvent> {

    private static final String PRE_VALIDATION_SUPPRESSED_REASON = "Secret rotation pre-validation failed, nothing was rotated";

    @Inject
    private SecretRotationOrchestrationService secretRotationOrchestrationService;

    @Inject
    private MaintenanceWindowRotationOutcomeNotifier maintenanceWindowRotationOutcomeNotifier;

    @Override
    public String selector() {
        return EventSelectorUtil.selector(PreValidateRotationTriggerEvent.class);
    }

    @Override
    protected Selectable defaultFailureEvent(Long resourceId, Exception e, Event<PreValidateRotationTriggerEvent> event) {
        return RotationFailedEvent.fromPayload(event.getData(), e, RotationFlowExecutionType.PREVALIDATE);
    }

    @Override
    protected Selectable doAccept(HandlerEvent<PreValidateRotationTriggerEvent> event) {
        Optional<Exception> suppressedFailure = secretRotationOrchestrationService.preValidateIfNeeded(event.getData().getSecretType(),
                event.getData().getResourceCrn(), event.getData().getExecutionType(), event.getData().getAdditionalProperties());
        if (suppressedFailure.isEmpty()) {
            return PreValidateRotationFinishedEvent.fromPayload(event.getData());
        }
        maintenanceWindowRotationOutcomeNotifier.rotationFailed(event.getData().getResourceCrn(), event.getData().getAdditionalProperties(),
                failureReason(PRE_VALIDATION_SUPPRESSED_REASON, suppressedFailure.get()));
        return PreValidateRotationSuppressedSuccessEvent.fromPayload(event.getData());
    }
}
