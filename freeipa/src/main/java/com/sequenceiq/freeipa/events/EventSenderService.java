package com.sequenceiq.freeipa.events;

import static com.sequenceiq.cloudbreak.cloud.PlatformParametersConsts.FREEIPA_STACK_TYPE;
import static com.sequenceiq.cloudbreak.structuredevent.event.StructuredEventType.NOTIFICATION;
import static java.lang.String.format;

import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.google.gson.Gson;
import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.auth.crn.Crn;
import com.sequenceiq.cloudbreak.common.dal.model.AccountAwareResource;
import com.sequenceiq.cloudbreak.common.event.ResourceCrnPayload;
import com.sequenceiq.cloudbreak.event.ResourceEvent;
import com.sequenceiq.cloudbreak.ha.NodeConfig;
import com.sequenceiq.cloudbreak.message.CloudbreakMessagesService;
import com.sequenceiq.cloudbreak.structuredevent.event.cdp.CDPOperationDetails;
import com.sequenceiq.cloudbreak.structuredevent.event.cdp.CDPStructuredNotificationDetails;
import com.sequenceiq.cloudbreak.structuredevent.event.cdp.CDPStructuredNotificationEvent;
import com.sequenceiq.cloudbreak.structuredevent.service.CDPDefaultStructuredEventClient;
import com.sequenceiq.flow.reactor.api.event.BaseNamedFlowEvent;
import com.sequenceiq.freeipa.converter.stack.StackToStackEventConverter;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.notification.WebSocketNotificationService;

@Service
public class EventSenderService {

    private static final Logger LOGGER = LoggerFactory.getLogger(EventSenderService.class);

    @Inject
    private WebSocketNotificationService webSocketNotificationService;

    @Inject
    private StackToStackEventConverter stackToStackEventConverter;

    @Inject
    private CDPDefaultStructuredEventClient cdpDefaultStructuredEventClient;

    @Inject
    private NodeConfig nodeConfig;

    @Inject
    @Value("${info.app.version:}")
    private String serviceVersion;

    @Inject
    private CloudbreakMessagesService cloudbreakMessagesService;

    public void sendEventAndNotification(Stack stack, String userCrn, ResourceEvent resourceEvent) {
        sendEventAndNotification(stack, userCrn, resourceEvent, new HashSet<>());
    }

    public void sendEventAndNotification(Stack stack, String userCrn, ResourceEvent resourceEvent, Collection<?> messageArgs) {
        sendEventAndNotificationWithPayload(stack, userCrn, resourceEvent, stackToStackEventConverter.convert(stack), messageArgs);
    }

    public void sendEventAndNotificationWithPayload(AccountAwareResource resource, String userCrn, ResourceEvent resourceEvent,
            Object payload) {
        sendEventAndNotificationWithPayload(resource, userCrn, resourceEvent, payload, new HashSet<>());
    }

    public void sendEventAndNotificationWithPayload(AccountAwareResource resource, String userCrn, ResourceEvent resourceEvent, Object payload,
            Collection<?> messageArgs) {
        CDPStructuredNotificationEvent cdpStructuredEvent = getStructuredEvent(resource, resourceEvent, payload, messageArgs);
        cdpDefaultStructuredEventClient.sendStructuredEvent(cdpStructuredEvent);
        webSocketNotificationService.send(resourceEvent, messageArgs, payload, userCrn, null);
    }

    public void sendEventAndNotificationWithoutStack(BaseNamedFlowEvent payload, ResourceEvent resourceEvent, String userCrn) {
        sendEventAndNotificationWithoutStack(payload, resourceEvent, userCrn, new HashSet<>());
    }

    public void sendEventAndNotificationWithoutStack(BaseNamedFlowEvent payload, ResourceEvent resourceEvent, String userCrn,
            Collection<?> messageArgs) {
        CDPStructuredNotificationEvent cdpStructuredEvent = createStructureEventForMissingStack(
                payload,
                payload.getClass().getSimpleName().toLowerCase(Locale.ROOT),
                payload.getResourceName(),
                resourceEvent,
                userCrn,
                messageArgs);
        cdpDefaultStructuredEventClient.sendStructuredEvent(cdpStructuredEvent);
        webSocketNotificationService.send(resourceEvent, messageArgs, payload, userCrn, null);
    }

    public void sendEventAndNotificationWithoutStack(ResourceCrnPayload payload, ResourceEvent resourceEvent, String userCrn) {
        sendEventAndNotificationWithoutStack(payload, resourceEvent, userCrn, new HashSet<>());
    }

    public void sendEventAndNotificationWithoutStack(ResourceCrnPayload payload, ResourceEvent resourceEvent, String userCrn,
            Collection<?> messageArgs) {
        CDPStructuredNotificationEvent cdpStructuredEvent = createStructureEventForMissingStack(
                payload,
                payload.getClass().getSimpleName().toLowerCase(Locale.ROOT),
                null,
                resourceEvent,
                userCrn,
                messageArgs);
        cdpDefaultStructuredEventClient.sendStructuredEvent(cdpStructuredEvent);
        webSocketNotificationService.send(resourceEvent, messageArgs, payload, userCrn, null);
    }

    private CDPStructuredNotificationEvent getStructuredEvent(AccountAwareResource resource, ResourceEvent resourceEvent, Object payload,
            Collection<?> messageArgs) {
        String resourceType = FREEIPA_STACK_TYPE;
        String resourceCrn = resource.getResourceCrn();
        CDPOperationDetails operationDetails = new CDPOperationDetails(
                System.currentTimeMillis(),
                NOTIFICATION,
                resourceType,
                resource.getId(),
                resource.getName(),
                nodeConfig.getId(),
                serviceVersion,
                resource.getAccountId(),
                resourceCrn,
                ThreadBasedUserCrnProvider.getUserCrn(),
                resourceCrn,
                resourceEvent.name());
        CDPStructuredNotificationDetails notificationDetails = getNotificationDetails(resourceEvent, resourceCrn, resourceType, payload);
        String message = cloudbreakMessagesService.getMessage(resourceEvent.getMessage(), messageArgs);
        return new CDPStructuredNotificationEvent(operationDetails, notificationDetails, resourceEvent.name(), message);
    }

    private CDPStructuredNotificationEvent createStructureEventForMissingStack(ResourceCrnPayload payload, String resourceType,
            String resourceName, ResourceEvent resourceEvent, String userCrn, Collection<?> messageArgs) {
        String resourceCrn = payload.getResourceCrn();
        CDPOperationDetails operationDetails = new CDPOperationDetails(
                System.currentTimeMillis(),
                NOTIFICATION,
                resourceType,
                payload.getResourceId(),
                resourceName,
                nodeConfig.getId(),
                serviceVersion,
                getAccountId(resourceCrn),
                resourceCrn,
                userCrn,
                resourceCrn,
                resourceEvent.name());

        CDPStructuredNotificationDetails notificationDetails = getNotificationDetails(resourceEvent, resourceCrn, resourceType, payload);
        String message = cloudbreakMessagesService.getMessage(resourceEvent.getMessage(), messageArgs);
        return new CDPStructuredNotificationEvent(operationDetails, notificationDetails, resourceEvent.name(), message);
    }

    private String getAccountId(String resourceCrn) {
        return Optional.ofNullable(resourceCrn)
                .filter(Crn::isCrn)
                .map(Crn::safeFromString)
                .map(Crn::getAccountId)
                .orElse(null);
    }

    private CDPStructuredNotificationDetails getNotificationDetails(ResourceEvent resourceEvent, String resourceCrn, String resourceType,
            Object payload) {
        String serializedPayload;
        try {
            serializedPayload = new Gson().toJson(payload);
            LOGGER.debug("CDPStructuredNotificationDetails' payload has been serialized with ResourceEvent[{}], resource type[{}], CRN[{}]",
                    resourceEvent.name(), resourceType, resourceCrn);
        } catch (RuntimeException re) {
            serializedPayload = format("CDPStructuredNotificationDetails' payload couldn't be serialized with ResourceEvent[%s], resource type[%s], CRN[%s]",
                    resourceEvent.name(), resourceType, resourceCrn);
            LOGGER.warn(serializedPayload, re);
        }
        return new CDPStructuredNotificationDetails(resourceEvent, resourceCrn, resourceType, serializedPayload);
    }
}

