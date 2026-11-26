package com.sequenceiq.cloudbreak.cm.polling.task;

import com.sequenceiq.cloudbreak.cluster.service.ClusterEventService;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerApiPojoFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerRoleLogFetcher;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerBusyPollingGuard;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerCommandListPollerObject;

public class ClouderaManagerBatchCommandsListenerTask extends AbstractClouderaManagerCommandListCheckerTask<ClouderaManagerCommandListPollerObject> {
    private String commandName;

    public ClouderaManagerBatchCommandsListenerTask(ClouderaManagerApiPojoFactory clouderaManagerApiPojoFactory,
            ClusterEventService clusterEventService, ClouderaManagerBusyPollingGuard clouderaManagerBusyPollingGuard,
            ClouderaManagerRoleLogFetcher clouderaManagerRoleLogFetcher, String commandName) {
        super(clouderaManagerApiPojoFactory, clusterEventService, clouderaManagerBusyPollingGuard, clouderaManagerRoleLogFetcher);
        this.commandName = commandName;
    }

    @Override
    public void handleTimeout(ClouderaManagerCommandListPollerObject pollerObject) {
        throw new ClouderaManagerOperationFailedException(String.format("Operation timed out. Failed to execute all of the following commands: %s.%s",
                pollerObject.getIdList(), getBusyClusterManagerTimeoutDetails().orElse("")));
    }

    @Override
    public String successMessage(ClouderaManagerCommandListPollerObject pollerObject) {
        return String.format("Cloudera Manager executed the following commands: %s", pollerObject.getIdList());
    }

    @Override
    protected String getCommandName() {
        return "Batch command of " + commandName + " commands";
    }
}
