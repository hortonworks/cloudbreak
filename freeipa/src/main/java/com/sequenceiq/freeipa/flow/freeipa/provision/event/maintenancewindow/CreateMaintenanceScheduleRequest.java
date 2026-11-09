package com.sequenceiq.freeipa.flow.freeipa.provision.event.maintenancewindow;

import java.util.Objects;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.sequenceiq.freeipa.flow.stack.StackEvent;

/**
 * Drives the late provision step that creates the optional FreeIPA maintenance window schedule. Carries the schedule as
 * serialized JSON and the initiating user CRN (so {@code createdBy} reflects the real creator, not the internal actor).
 */
public class CreateMaintenanceScheduleRequest extends StackEvent {

    private final String initiatorUserCrn;

    private final String maintenanceWindowSchedule;

    @JsonCreator
    public CreateMaintenanceScheduleRequest(
            @JsonProperty("resourceId") Long stackId,
            @JsonProperty("initiatorUserCrn") String initiatorUserCrn,
            @JsonProperty("maintenanceWindowSchedule") String maintenanceWindowSchedule) {
        super(stackId);
        this.initiatorUserCrn = initiatorUserCrn;
        this.maintenanceWindowSchedule = maintenanceWindowSchedule;
    }

    public String getInitiatorUserCrn() {
        return initiatorUserCrn;
    }

    public String getMaintenanceWindowSchedule() {
        return maintenanceWindowSchedule;
    }

    @Override
    public boolean equalsEvent(StackEvent other) {
        return isClassAndEqualsEvent(CreateMaintenanceScheduleRequest.class, other,
                event -> Objects.equals(initiatorUserCrn, event.initiatorUserCrn)
                        && Objects.equals(maintenanceWindowSchedule, event.maintenanceWindowSchedule));
    }

    @Override
    public String toString() {
        return "CreateMaintenanceScheduleRequest{initiatorUserCrn='" + initiatorUserCrn + "'"
                + ", maintenanceWindowSchedule=" + maintenanceWindowSchedule + "} " + super.toString();
    }
}
