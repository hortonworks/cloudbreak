package com.sequenceiq.environment.environment.flow.modify.proxy.handler;

import static com.sequenceiq.environment.environment.EnvironmentStatus.PROXY_CONFIG_MODIFICATION_FAILED;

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
public class EnvProxyModificationSaveAssociationHandler extends ExceptionCatcherEventHandler<EnvProxyModificationDefaultEvent> {

    private static final Logger LOGGER = LoggerFactory.getLogger(EnvProxyModificationSaveAssociationHandler.class);

    @Inject
    private ProxyConfigService proxyConfigService;

    @Inject
    private EnvironmentService environmentService;

    @Override
    public String selector() {
        return EnvProxyModificationHandlerSelectors.SAVE_NEW_PROXY_ASSOCIATION_HANDLER_EVENT.selector();
    }

    @Override
    protected Selectable doAccept(HandlerEvent<EnvProxyModificationDefaultEvent> handlerEvent) {
        EnvProxyModificationDefaultEvent eventData = handlerEvent.getData();
        LOGGER.info("Saving proxy config {} for env {}", eventData.getProxyConfigCrn(), eventData.getResourceCrn());
        ProxyConfig proxyConfig = eventData.getProxyConfigCrn() != null
                ? proxyConfigService.getByCrn(eventData.getProxyConfigCrn())
                : null;
        environmentService.updateProxyConfig(eventData.getResourceId(), proxyConfig);

        return EnvProxyModificationDefaultEvent.from(eventData, EnvProxyModificationStateSelectors.MODIFY_PROXY_FREEIPA_EVENT.selector());
    }

    @Override
    protected Selectable defaultFailureEvent(Long resourceId, Exception e, Event<EnvProxyModificationDefaultEvent> event) {
        return new EnvProxyModificationFailedEvent(event.getData(), e, PROXY_CONFIG_MODIFICATION_FAILED);
    }
}
