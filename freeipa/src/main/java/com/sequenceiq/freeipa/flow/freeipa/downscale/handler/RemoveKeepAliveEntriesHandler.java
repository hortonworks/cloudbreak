package com.sequenceiq.freeipa.flow.freeipa.downscale.handler;

import java.util.Map;
import java.util.Set;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.common.event.Selectable;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.flow.event.EventSelectorUtil;
import com.sequenceiq.flow.reactor.api.handler.ExceptionCatcherEventHandler;
import com.sequenceiq.flow.reactor.api.handler.HandlerEvent;
import com.sequenceiq.freeipa.flow.freeipa.downscale.DownscaleFlowEvent;
import com.sequenceiq.freeipa.flow.freeipa.downscale.event.DownscaleFailureEvent;
import com.sequenceiq.freeipa.flow.freeipa.downscale.event.keepalive.RemoveKeepAliveEntriesRequest;
import com.sequenceiq.freeipa.flow.stack.StackEvent;
import com.sequenceiq.freeipa.service.freeipa.cleanup.KeepAliveEntryCleanupService;

@Component
public class RemoveKeepAliveEntriesHandler extends ExceptionCatcherEventHandler<RemoveKeepAliveEntriesRequest> {

    private static final Logger LOGGER = LoggerFactory.getLogger(RemoveKeepAliveEntriesHandler.class);

    @Inject
    private KeepAliveEntryCleanupService keepAliveEntryCleanupService;

    @Override
    public String selector() {
        return EventSelectorUtil.selector(RemoveKeepAliveEntriesRequest.class);
    }

    @Override
    protected Selectable defaultFailureEvent(Long resourceId, Exception e, Event<RemoveKeepAliveEntriesRequest> event) {
        return new DownscaleFailureEvent(DownscaleFlowEvent.FAILURE_EVENT.event(), resourceId, "Removing replication keep-alive entries", Set.of(),
                Map.of(), e);
    }

    @Override
    public Selectable doAccept(HandlerEvent<RemoveKeepAliveEntriesRequest> event) {
        RemoveKeepAliveEntriesRequest request = event.getData();
        try {
            keepAliveEntryCleanupService.removeKeepAliveEntries(request.getResourceId(), request.getPlan());
        } catch (Exception e) {
            LOGGER.warn("Failed to remove the replication keep-alive entries planned in {}. Continuing with downscale.", request.getPlan(), e);
        }
        return new StackEvent(DownscaleFlowEvent.REMOVE_KEEPALIVE_ENTRIES_FINISHED_EVENT.event(), request.getResourceId());
    }
}
