package com.sequenceiq.cloudbreak.reactor.handler.cluster;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.cloudbreak.eventbus.EventBus;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.ClusterStopRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.ClusterStopResult;
import com.sequenceiq.cloudbreak.service.cluster.ClusterApiConnectors;
import com.sequenceiq.cloudbreak.service.stack.StackService;
import com.sequenceiq.flow.event.EventSelectorUtil;
import com.sequenceiq.flow.reactor.api.handler.EventHandler;

@Component
public class ClusterStopHandler implements EventHandler<ClusterStopRequest> {

    private static final Logger LOGGER = LoggerFactory.getLogger(ClusterStopHandler.class);

    @Inject
    private StackService stackService;

    @Inject
    private EventBus eventBus;

    @Inject
    private ClusterApiConnectors apiConnectors;

    @Override
    public String selector() {
        return EventSelectorUtil.selector(ClusterStopRequest.class);
    }

    @Override
    public void accept(Event<ClusterStopRequest> event) {
        ClusterStopRequest request = event.getData();
        ClusterStopResult result;
        try {
            Stack stack = stackService.getByIdWithListsInTransaction(request.getResourceId());
            boolean clusterManagerRunning = apiConnectors.getConnector(stack).clusterStatusService().isClusterManagerRunningOrBusy();
            if (clusterManagerRunning) {
                apiConnectors.getConnector(stack).stopCluster(true);
            } else {
                LOGGER.info("Cluster manager isn't running, cannot stop it.");
            }
            result = new ClusterStopResult(request);
        } catch (Exception e) {
            LOGGER.warn("Cannot stop the cluster: ", e);
            result = new ClusterStopResult(e.getMessage(), e, request);
        }
        eventBus.notify(result.selector(), new Event<>(event.getHeaders(), result));
    }
}
