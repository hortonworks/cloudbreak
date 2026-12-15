package com.sequenceiq.cloudbreak.rotation.flow.chain;

import static com.sequenceiq.cloudbreak.rotation.config.PeriodicRotationProperties.MAINTENANCE_WINDOW_RUN_ID;
import static com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowSecretRotationSupport.failureReason;

import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

import jakarta.inject.Inject;

import org.apache.commons.lang3.tuple.Pair;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.common.event.Payload;
import com.sequenceiq.cloudbreak.common.event.Selectable;
import com.sequenceiq.cloudbreak.rotation.SecretType;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.config.SecretRotationFlowConfig;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.config.SecretRotationStateSelectors;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.event.SecretRotationTriggerEvent;
import com.sequenceiq.cloudbreak.rotation.flow.subrotation.event.SecretSubRotationTriggerEvent;
import com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowRotationOutcomeNotifier;
import com.sequenceiq.flow.core.FlowEventContext;
import com.sequenceiq.flow.core.FlowLogService;
import com.sequenceiq.flow.core.chain.FlowChains;
import com.sequenceiq.flow.core.chain.FlowEventChainFactory;
import com.sequenceiq.flow.core.chain.config.FlowTriggerEventQueue;
import com.sequenceiq.flow.domain.ClassValue;
import com.sequenceiq.flow.domain.FlowLogWithoutPayload;
import com.sequenceiq.flow.event.EventSelectorUtil;

@Component
public class SecretRotationFlowEventChainFactory implements FlowEventChainFactory<SecretRotationFlowChainTriggerEvent> {

    private static final Logger LOGGER = LoggerFactory.getLogger(SecretRotationFlowEventChainFactory.class);

    @Inject
    private Optional<SecretRotationFlowEventProvider> secretRotationFlowEventProviderOptional;

    @Inject
    private MaintenanceWindowRotationOutcomeNotifier maintenanceWindowRotationOutcomeNotifier;

    @Inject
    private FlowLogService flowLogService;

    @Lazy
    @Inject
    private FlowChains flowChains;

    @Override
    public String initEvent() {
        return EventSelectorUtil.selector(SecretRotationFlowChainTriggerEvent.class);
    }

    @Override
    public FlowTriggerEventQueue createFlowTriggerEventQueue(SecretRotationFlowChainTriggerEvent event) {
        Queue<Selectable> flowEventChain = new ConcurrentLinkedQueue<>();
        secretRotationFlowEventProviderOptional.stream()
                .filter(flowEventProvider -> flowEventProvider.saltUpdateNeeded(event))
                .forEach(flowEventProvider -> flowEventChain.add(flowEventProvider.getSaltUpdateTriggerEvent(event)));
        event.getSecretTypes().forEach(secretType -> flowEventChain.add(getSecretRotationFlowTriggerEvent(event, secretType)));
        secretRotationFlowEventProviderOptional.ifPresent(flowEventProvider -> flowEventChain.addAll(flowEventProvider.getPostFlowEvent(event)));
        return new FlowTriggerEventQueue(getName(), event, flowEventChain);
    }

    /**
     * A maintenance window run is completed only when the whole chain has finished, because flows can follow the rotation
     * (for example certificate rotation). A rotation that was rolled back or whose pre-validation was suppressed ends the
     * chain successfully too; the rotation flow has already reported it as failed, so nothing is reported here.
     */
    @Override
    public void onFlowChainSuccess(String flowChainId, Payload triggerEvent) {
        maintenanceWindowRotation(triggerEvent).ifPresent(chainTrigger -> {
            if (rotationFinished(flowChainId)) {
                maintenanceWindowRotationOutcomeNotifier.rotationCompleted(chainTrigger.getResourceCrn(), chainTrigger.getAdditionalProperties());
            } else {
                LOGGER.info("Secret rotation chain {} finished without finishing the rotation; its outcome was reported by the rotation flow",
                        flowChainId);
            }
        });
    }

    /**
     * Reports a maintenance window run as failed when a flow before or after the rotation (for example Salt update) fails.
     * A failure of the rotation flow itself is reported by the rotation flow, with the failed step and its cause.
     */
    @Override
    public void onFlowChainFailure(FlowEventContext flowEventContext) {
        String flowChainId = flowEventContext.getFlowChainId();
        flowChains.getRootTriggerEvent(flowChainId)
                .map(Pair::getValue)
                .flatMap(this::maintenanceWindowRotation)
                .ifPresent(chainTrigger -> {
                    Optional<ClassValue> failedFlowType = flowLogService.findAllWithoutPayloadByFlowIdOrderByCreatedDesc(flowEventContext.getFlowId())
                            .stream()
                            .findFirst()
                            .map(FlowLogWithoutPayload::getFlowType);
                    if (failedFlowType.map(type -> SecretRotationFlowConfig.class.getName().equals(type.getName())).orElse(false)) {
                        return;
                    }
                    String failedFlow = failedFlowType.map(ClassValue::getSimpleName).orElse("a flow");
                    String stage = rotationFinished(flowChainId) ? "after" : "before";
                    String summary = String.format("Secret rotation flow chain failed in %s %s the secret was rotated", failedFlow, stage);
                    maintenanceWindowRotationOutcomeNotifier.rotationFailed(chainTrigger.getResourceCrn(), chainTrigger.getAdditionalProperties(),
                            failureReason(summary, flowEventContext.getPayload() == null ? null : flowEventContext.getPayload().getException()));
                });
    }

    private Optional<SecretRotationFlowChainTriggerEvent> maintenanceWindowRotation(Payload triggerEvent) {
        if (triggerEvent instanceof SecretRotationFlowChainTriggerEvent chainTrigger && chainTrigger.getExecutionType() == null) {
            Map<String, String> additionalProperties = chainTrigger.getAdditionalProperties();
            if (additionalProperties != null && additionalProperties.containsKey(MAINTENANCE_WINDOW_RUN_ID)) {
                return Optional.of(chainTrigger);
            }
        }
        return Optional.empty();
    }

    private boolean rotationFinished(String flowChainId) {
        String rotationFinishedEvent = SecretRotationStateSelectors.ROTATION_FINISHED_EVENT.event();
        return flowLogService.getFlowLogsWithoutPayloadByFlowChainIdsCreatedDesc(Set.of(flowChainId)).stream()
                .anyMatch(flowLog -> rotationFinishedEvent.equals(flowLog.getNextEvent()));
    }

    private static Selectable getSecretRotationFlowTriggerEvent(SecretRotationFlowChainTriggerEvent event, SecretType secretType) {
        if (event.getExecutionType() == null) {
            return SecretRotationTriggerEvent.fromChainTrigger(event, secretType);
        } else {
            return SecretSubRotationTriggerEvent.fromChainTrigger(event, secretType);
        }
    }
}
