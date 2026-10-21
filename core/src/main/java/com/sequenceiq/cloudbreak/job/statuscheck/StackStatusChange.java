package com.sequenceiq.cloudbreak.job.statuscheck;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus;

public record StackStatusChange(DetailedStackStatus status, String reason) {
}
