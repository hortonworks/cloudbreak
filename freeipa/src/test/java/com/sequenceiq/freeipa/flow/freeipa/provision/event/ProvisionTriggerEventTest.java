package com.sequenceiq.freeipa.flow.freeipa.provision.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.common.json.JsonUtil;
import com.sequenceiq.environment.environment.dto.FreeIpaLoadBalancerType;

class ProvisionTriggerEventTest {

    private static final String SCHEDULE_JSON = "{\"recurrenceKind\":\"WEEKLY\"}";

    @Test
    void scheduleSurvivesJsonRoundTrip() throws Exception {
        ProvisionTriggerEvent original = new ProvisionTriggerEvent("selector", 1L, FreeIpaLoadBalancerType.INTERNAL_NLB, SCHEDULE_JSON);

        ProvisionTriggerEvent restored = JsonUtil.readValue(JsonUtil.writeValueAsString(original), ProvisionTriggerEvent.class);

        assertEquals(SCHEDULE_JSON, restored.getMaintenanceWindowSchedule());
        assertEquals(FreeIpaLoadBalancerType.INTERNAL_NLB, restored.getLoadBalancer());
    }

    @Test
    void equalsEventHoldsForIdenticalScheduleCarryingEventsAcrossRoundTrip() throws Exception {
        ProvisionTriggerEvent original = new ProvisionTriggerEvent("selector", 1L, FreeIpaLoadBalancerType.INTERNAL_NLB, SCHEDULE_JSON);
        ProvisionTriggerEvent restored = JsonUtil.readValue(JsonUtil.writeValueAsString(original), ProvisionTriggerEvent.class);

        // Regression: the schedule is carried as a String (value equality), so isIdempotentTriggers still matches a
        // re-trigger carrying a schedule after it was persisted and deserialized from the flow-chain log.
        assertTrue(original.equalsEvent(restored));
        assertTrue(restored.equalsEvent(original));
    }
}
