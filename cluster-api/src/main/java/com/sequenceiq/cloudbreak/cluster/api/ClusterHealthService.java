package com.sequenceiq.cloudbreak.cluster.api;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.sequenceiq.cloudbreak.cluster.model.FailedClusterRole;
import com.sequenceiq.cloudbreak.cluster.status.DetailedHostStatuses;

/**
 * Determine cluster host health info from CM APIs
 */
public interface ClusterHealthService {

    boolean isClusterManagerRunning();

    DetailedHostStatuses getDetailedHostStatuses(Optional<String> runtimeVersion);

    Set<String> getDisconnectedNodeManagers();

    Map<String, String> readServicesHealth(String stackName);

    /**
     * Collects the cluster's failed roles, ignoring roles in maintenance mode. A role counts as failed when its CM
     * health summary is BAD, its entity status is DOWN or BAD_HEALTH, or it is STOPPED/UNKNOWN while its service is
     * STARTED.
     *
     * @return the failed roles, never {@code null}; empty when none are failed
     */
    default List<FailedClusterRole> getFailedRoles() {
        return List.of();
    }

    /**
     * Best-effort fetch of a short, redacted stderr extract for each of the given failed roles.
     *
     * @return {@code serviceName + "/" + roleName} to redacted stderr extract (keyed by service and role so roles that
     *         share a name across services never collide); empty when nothing could be fetched
     */
    default Map<String, String> getRoleStderrExtracts(List<FailedClusterRole> roles) {
        return Map.of();
    }
}
