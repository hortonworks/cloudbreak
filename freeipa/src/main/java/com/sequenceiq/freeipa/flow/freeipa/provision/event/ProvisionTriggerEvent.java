package com.sequenceiq.freeipa.flow.freeipa.provision.event;

import java.util.Objects;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.sequenceiq.environment.environment.dto.FreeIpaLoadBalancerType;
import com.sequenceiq.freeipa.flow.stack.StackEvent;

public class ProvisionTriggerEvent extends StackEvent {

    private FreeIpaLoadBalancerType loadBalancer;

    // Optional maintenance window schedule request as serialized JSON (String for value equality and flow-log round trip).
    private final String maintenanceWindowSchedule;

    public ProvisionTriggerEvent(String selector, Long stackId, FreeIpaLoadBalancerType loadBalancer) {
        this(selector, stackId, loadBalancer, null);
    }

    @JsonCreator
    public ProvisionTriggerEvent(
            @JsonProperty("selector") String selector,
            @JsonProperty("resourceId") Long stackId,
            @JsonProperty("loadBalancer") FreeIpaLoadBalancerType loadBalancer,
            @JsonProperty("maintenanceWindowSchedule") String maintenanceWindowSchedule) {
        super(selector, stackId);
        this.loadBalancer = loadBalancer;
        this.maintenanceWindowSchedule = maintenanceWindowSchedule;
    }

    public FreeIpaLoadBalancerType getLoadBalancer() {
        return loadBalancer;
    }

    public void setLoadBalancer(FreeIpaLoadBalancerType loadBalancer) {
        this.loadBalancer = loadBalancer;
    }

    public String getMaintenanceWindowSchedule() {
        return maintenanceWindowSchedule;
    }

    @Override
    public boolean equalsEvent(StackEvent other) {
        return isClassAndEqualsEvent(ProvisionTriggerEvent.class, other,
                event -> loadBalancer == event.loadBalancer && Objects.equals(maintenanceWindowSchedule, event.maintenanceWindowSchedule));
    }

    @Override
    public String toString() {
        return "ProvisionTriggerEvent{" +
                "loadBalancer=" + loadBalancer +
                ", maintenanceWindowSchedule=" + maintenanceWindowSchedule +
                "} " + super.toString();
    }
}
