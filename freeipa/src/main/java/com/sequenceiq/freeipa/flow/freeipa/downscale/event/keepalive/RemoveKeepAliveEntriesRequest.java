package com.sequenceiq.freeipa.flow.freeipa.downscale.event.keepalive;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.sequenceiq.freeipa.flow.stack.StackEvent;
import com.sequenceiq.freeipa.service.freeipa.cleanup.KeepAliveCleanupPlan;

public class RemoveKeepAliveEntriesRequest extends StackEvent {

    private final KeepAliveCleanupPlan plan;

    @JsonCreator
    public RemoveKeepAliveEntriesRequest(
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
        return "RemoveKeepAliveEntriesRequest{" +
                "plan=" + plan +
                "} " + super.toString();
    }
}
