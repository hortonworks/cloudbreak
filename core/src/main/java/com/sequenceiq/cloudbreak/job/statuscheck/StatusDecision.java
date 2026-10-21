package com.sequenceiq.cloudbreak.job.statuscheck;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus;

public record StatusDecision(List<InstanceStatusChange> instanceStatusChanges, Optional<StackStatusChange> stackStatusChange, boolean anyInstanceRunning,
        Map<String, Optional<String>> unchangedUnhealthyHosts) {

    public boolean hasChanges() {
        return stackStatusChange.isPresent() || !instanceStatusChanges.isEmpty();
    }

    public boolean isStackStatusChangedTo(DetailedStackStatus status) {
        return stackStatusChange.map(StackStatusChange::status).filter(status::equals).isPresent();
    }
}
