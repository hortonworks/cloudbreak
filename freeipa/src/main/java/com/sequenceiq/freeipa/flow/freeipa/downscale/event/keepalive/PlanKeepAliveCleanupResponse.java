package com.sequenceiq.freeipa.flow.freeipa.downscale.event.keepalive;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.sequenceiq.freeipa.flow.stack.StackEvent;
import com.sequenceiq.freeipa.service.freeipa.cleanup.KeepAliveCleanupPlan;

/**
 * Carries the cleanup plan into the flow log, so a restarted flow runs the same cleanup. A {@code null} plan means the cleanup is skipped.
 */
public class PlanKeepAliveCleanupResponse extends StackEvent {

    private final KeepAliveCleanupPlan plan;

    @JsonCreator
    public PlanKeepAliveCleanupResponse(
            @JsonProperty("resourceId") Long stackId,
            @JsonProperty("plan") KeepAliveCleanupPlan plan) {
        super(stackId);
        this.plan = plan;
    }

    public KeepAliveCleanupPlan getPlan() {
        return plan;
    }

    @Override
    public String toString() {
        return "PlanKeepAliveCleanupResponse{" +
                "plan=" + plan +
                "} " + super.toString();
    }
}
