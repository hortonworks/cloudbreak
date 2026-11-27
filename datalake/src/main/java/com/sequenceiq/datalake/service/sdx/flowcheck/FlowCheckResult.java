package com.sequenceiq.datalake.service.sdx.flowcheck;

import com.sequenceiq.flow.api.model.FlowCheckResponse;

/**
 * The last known state of a flow or flow chain, together with the response it was derived from.
 * The response is null when no flow could be checked, in which case the state is {@link FlowState#UNKNOWN}.
 */
public record FlowCheckResult(FlowState flowState, FlowCheckResponse flowCheckResponse) {

    public static FlowCheckResult unknown() {
        return new FlowCheckResult(FlowState.UNKNOWN, null);
    }
}
