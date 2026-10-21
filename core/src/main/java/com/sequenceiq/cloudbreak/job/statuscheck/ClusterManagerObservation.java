package com.sequenceiq.cloudbreak.job.statuscheck;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.sequenceiq.cloudbreak.cluster.status.ExtendedHostStatuses;

public record ClusterManagerObservation(ExtendedHostStatuses extendedHostStatuses, Map<String, Optional<String>> unhealthyHosts, Set<String> healthyHosts) {

    public boolean isUnhealthy(String host) {
        return host != null && unhealthyHosts.containsKey(host);
    }

    public boolean isHealthy(String host) {
        return host != null && healthyHosts.contains(host);
    }

    public boolean hasUnhealthyHosts() {
        return !unhealthyHosts.isEmpty();
    }
}
