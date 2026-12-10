package com.sequenceiq.environment.environment.flow.modify.proxy.handler;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.common.event.Selectable;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.environment.environment.flow.modify.proxy.event.EnvProxyModificationDefaultEvent;
import com.sequenceiq.environment.environment.flow.modify.proxy.event.EnvProxyModificationFailedEvent;
import com.sequenceiq.environment.environment.flow.modify.proxy.event.EnvProxyModificationHandlerSelectors;
import com.sequenceiq.environment.environment.flow.modify.proxy.event.EnvProxyModificationStateSelectors;
import com.sequenceiq.environment.environment.service.EnvironmentService;
import com.sequenceiq.environment.proxy.domain.ProxyConfig;
import com.sequenceiq.environment.proxy.service.ProxyConfigService;
import com.sequenceiq.flow.reactor.api.handler.ExceptionCatcherEventHandler;
import com.sequenceiq.flow.reactor.api.handler.HandlerEvent;

@Component
public class EnvProxyModificationRevertAssociationHandler extends ExceptionCatcherEventHandler<EnvProxyModificationFailedEvent> {

    private static final Logger LOGGER = LoggerFactory.getLogger(EnvProxyModificationRevertAssociationHandler.class);

    @Inject
    private ProxyConfigService proxyConfigService;

    @Inject
    private EnvironmentService environmentService;

    @Override
    public String selector() {
        return EnvProxyModificationHandlerSelectors.REVERT_PROXY_ASSOCIATION_HANDLER_EVENT.selector();
    }

    @Override
    protected Selectable doAccept(HandlerEvent<EnvProxyModificationFailedEvent> handlerEvent) {
        EnvProxyModificationFailedEvent eventData = handlerEvent.getData();
        LOGGER.info("Reverting proxy config to {} for env {}", eventData.getPreviousProxyConfigCrn(), eventData.getResourceCrn());

        try {
            ProxyConfig previousProxyConfig = eventData.getPreviousProxyConfigCrn() != null
                    ? proxyConfigService.getByCrn(eventData.getPreviousProxyConfigCrn())
                    : null;
            environmentService.updateProxyConfig(eventData.getResourceId(), previousProxyConfig);
        } catch (Exception e) {
            LOGGER.warn("Failed to revert proxy config", e);
        }

        return EnvProxyModificationDefaultEvent.from(eventData, EnvProxyModificationStateSelectors.HANDLE_FAILED_MODIFY_PROXY_EVENT.selector());
    }

    @Override
    protected Selectable defaultFailureEvent(Long resourceId, Exception e, Event<EnvProxyModificationFailedEvent> event) {
        return EnvProxyModificationDefaultEvent.from(event.getData(), EnvProxyModificationStateSelectors.HANDLE_FAILED_MODIFY_PROXY_EVENT.selector());
    }
}
