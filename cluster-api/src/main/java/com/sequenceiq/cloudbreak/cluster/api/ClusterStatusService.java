package com.sequenceiq.cloudbreak.cluster.api;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.sequenceiq.cloudbreak.cloud.model.HostName;
import com.sequenceiq.cloudbreak.cluster.model.ClusterManagerCommand;
import com.sequenceiq.cloudbreak.cluster.service.ClusterClientInitException;
import com.sequenceiq.cloudbreak.cluster.status.ClusterManagerQuickCheckResult;
import com.sequenceiq.cloudbreak.cluster.status.ClusterManagerServerProcessState;
import com.sequenceiq.cloudbreak.cluster.status.ClusterStatusResult;
import com.sequenceiq.cloudbreak.cluster.status.ExtendedHostStatuses;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.cluster.ClusterCommandType;
import com.sequenceiq.cloudbreak.dto.StackDtoDelegate;
import com.sequenceiq.cloudbreak.polling.ExtendedPollingResult;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;

public interface ClusterStatusService {

    /**
     * Determine cluster-level status based on service/component states.
     */
    ClusterStatusResult getStatus(boolean blueprintPresent);

    ExtendedHostStatuses getExtendedHostStatuses(Optional<String> runtimeVersion);

    List<String> getDecommissionedHostsFromCM();

    Map<HostName, String> getHostStatusesRaw();

    boolean isClusterManagerRunning();

    /**
     * Like {@link #isClusterManagerRunning()}, but a cluster manager that does not respond in time while its server process is running counts as running.
     */
    boolean isClusterManagerRunningOrBusy();

    boolean isClusterManagerRunningQuickCheck();

    /**
     * Same quick check as {@link #isClusterManagerRunningQuickCheck()}, but also returns the HTTP status code of the failure.
     */
    ClusterManagerQuickCheckResult clusterManagerQuickCheck();

    /**
     * Checks the cluster manager server process on its host (not through the cluster manager API), for example to tell a busy cluster manager
     * from a stopped one.
     *
     * @return empty if the host could not be reached or the state could not be determined, never throws
     */
    Optional<ClusterManagerServerProcessState> getClusterManagerServerProcessState();

    boolean isServiceRunningByType(String clusterName, String serviceType);

    Optional<String> getClusterManagerVersion();

    List<ClusterManagerCommand> getActiveCommandsList();

    Optional<ClusterManagerCommand> findCommand(StackDtoDelegate stack, ClusterCommandType command);

    boolean waitForHealthyServices(Optional<String> runtimeVersion);

    ExtendedPollingResult waitForHostHealthyServices(Set<InstanceMetadataView> hostsInCluster,
            Optional<String> runtimeVersion) throws ClusterClientInitException;

    String getDeployment(Stack stack);
}
