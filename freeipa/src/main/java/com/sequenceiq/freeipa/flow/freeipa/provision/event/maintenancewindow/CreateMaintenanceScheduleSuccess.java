package com.sequenceiq.freeipa.flow.freeipa.provision.event.maintenancewindow;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.sequenceiq.freeipa.flow.stack.StackEvent;

/**
 * Emitted once the maintenance window schedule step has run. Always sent (even when the schedule could not be created or
 * was skipped) — the step is non-fatal and must not block the provision flow from finishing.
 */
public class CreateMaintenanceScheduleSuccess extends StackEvent {

    @JsonCreator
    public CreateMaintenanceScheduleSuccess(@JsonProperty("resourceId") Long stackId) {
        super(stackId);
    }
}
