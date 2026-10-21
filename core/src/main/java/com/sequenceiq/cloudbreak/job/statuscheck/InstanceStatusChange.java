package com.sequenceiq.cloudbreak.job.statuscheck;

import java.util.Optional;

import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;

public record InstanceStatusChange(InstanceMetadataView instance, InstanceStatus status, String statusReason, HostReport report,
        Optional<String> healthIssue) {

    public InstanceStatusChange(InstanceMetadataView instance, InstanceStatus status, String statusReason, HostReport report) {
        this(instance, status, statusReason, report, Optional.empty());
    }
}
