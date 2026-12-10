package com.sequenceiq.environment.environment.flow.modify.proxy.handler;

import static com.sequenceiq.environment.environment.EnvironmentStatus.PROXY_CONFIG_MODIFICATION_ON_DATAHUBS_FAILED;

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
import com.sequenceiq.environment.environment.service.datahub.DatahubModifyProxyConfigPollerService;
import com.sequenceiq.flow.reactor.api.handler.ExceptionCatcherEventHandler;
import com.sequenceiq.flow.reactor.api.handler.HandlerEvent;

@Component
public class ProxyModificationOnDatahubsHandler extends ExceptionCatcherEventHandler<EnvProxyModificationDefaultEvent> {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProxyModificationOnDatahubsHandler.class);

    @Inject
    private DatahubModifyProxyConfigPollerService datahubModifyProxyConfigPollerService;

    @Override
    public String selector() {
        return EnvProxyModificationHandlerSelectors.TRACK_DATAHUBS_PROXY_MODIFICATION_EVENT.selector();
    }

    @Override
    protected Selectable doAccept(HandlerEvent<EnvProxyModificationDefaultEvent> handlerEvent) {
        EnvProxyModificationDefaultEvent eventData = handlerEvent.getData();
        LOGGER.info("Starting and waiting for all datahubs modify proxy config");
        datahubModifyProxyConfigPollerService.modifyProxyOnAttachedDatahubs(
                eventData.getResourceId(), eventData.getResourceCrn(), eventData.getPreviousProxyConfigCrn());

        return EnvProxyModificationDefaultEvent.from(eventData, EnvProxyModificationStateSelectors.FINISH_MODIFY_PROXY_EVENT.selector());
    }

    @Override
    protected Selectable defaultFailureEvent(Long resourceId, Exception e, Event<EnvProxyModificationDefaultEvent> event) {
        return new EnvProxyModificationFailedEvent(event.getData(), e, PROXY_CONFIG_MODIFICATION_ON_DATAHUBS_FAILED);
    }
}
