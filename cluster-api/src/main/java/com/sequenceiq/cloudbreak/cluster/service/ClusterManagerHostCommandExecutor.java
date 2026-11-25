package com.sequenceiq.cloudbreak.cluster.service;

import java.util.Optional;

import com.sequenceiq.cloudbreak.dto.StackDtoDelegate;

/**
 * Lets the cluster manager connectors run commands on the cluster manager host, as they cannot depend on the orchestrator in core.
 */
public interface ClusterManagerHostCommandExecutor {

    /**
     * @return empty if the host could not be reached or the output is blank, never throws
     */
    Optional<String> runOnClusterManagerHost(StackDtoDelegate stack, String command);
}
