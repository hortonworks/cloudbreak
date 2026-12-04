package com.sequenceiq.freeipa.flow.freeipa.downscale.event.keepalive;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.common.event.Payload;
import com.sequenceiq.cloudbreak.common.json.JsonUtil;
import com.sequenceiq.freeipa.service.freeipa.cleanup.KeepAliveCleanupPlan;

/**
 * The flow log keeps the payloads as JSON and a flow restarted on another node reads them back as {@link Payload} (see FlowLogUtil). The
 * keep-alive cleanup plan must survive that, otherwise the restarted flow cannot replay the same deleter and cutoff.
 */
class PlanKeepAliveCleanupResponseTest {

    private static final Long STACK_ID = 42L;

    private static final KeepAliveCleanupPlan PLAN = new KeepAliveCleanupPlan(Set.of("removed1.example.com", "removed2.example.com"),
            "ipa-a.example.com", Set.of("ipa-a.example.com", "ipa-b.example.com"), 1_700_000_090_123L);

    @Test
    void testPlanKeepAliveCleanupResponseRoundTrip() {
        Payload result = roundTrip(new PlanKeepAliveCleanupResponse(STACK_ID, PLAN));

        assertThat(result).isInstanceOf(PlanKeepAliveCleanupResponse.class);
        PlanKeepAliveCleanupResponse response = (PlanKeepAliveCleanupResponse) result;
        assertThat(response.getResourceId()).isEqualTo(STACK_ID);
        assertThat(response.getPlan()).isEqualTo(PLAN);
    }

    @Test
    void testPlanKeepAliveCleanupResponseWithoutPlanRoundTrip() {
        Payload result = roundTrip(new PlanKeepAliveCleanupResponse(STACK_ID, null));

        assertThat(result).isInstanceOf(PlanKeepAliveCleanupResponse.class);
        PlanKeepAliveCleanupResponse response = (PlanKeepAliveCleanupResponse) result;
        assertThat(response.getResourceId()).isEqualTo(STACK_ID);
        assertThat(response.getPlan()).isNull();
    }

    @Test
    void testRemoveKeepAliveEntriesRequestRoundTrip() {
        Payload result = roundTrip(new RemoveKeepAliveEntriesRequest(STACK_ID, PLAN));

        assertThat(result).isInstanceOf(RemoveKeepAliveEntriesRequest.class);
        RemoveKeepAliveEntriesRequest request = (RemoveKeepAliveEntriesRequest) result;
        assertThat(request.getResourceId()).isEqualTo(STACK_ID);
        assertThat(request.getPlan()).isEqualTo(PLAN);
    }

    @Test
    void testRemoveKeepAliveEntriesRequestWithoutPlanRoundTrip() {
        Payload result = roundTrip(new RemoveKeepAliveEntriesRequest(STACK_ID, null));

        assertThat(result).isInstanceOf(RemoveKeepAliveEntriesRequest.class);
        assertThat(((RemoveKeepAliveEntriesRequest) result).getPlan()).isNull();
    }

    private Payload roundTrip(Payload payload) {
        String json = JsonUtil.writeValueAsStringSilent(payload);
        return JsonUtil.readValueUnchecked(json, Payload.class);
    }
}
