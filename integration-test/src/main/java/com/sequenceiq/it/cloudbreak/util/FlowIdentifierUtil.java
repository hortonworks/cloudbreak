package com.sequenceiq.it.cloudbreak.util;

import org.apache.commons.lang3.StringUtils;

import com.sequenceiq.flow.api.FlowEndpoint;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.flow.api.model.FlowLogResponse;
import com.sequenceiq.flow.api.model.FlowType;

public final class FlowIdentifierUtil {

    private FlowIdentifierUtil() {
    }

    public static FlowIdentifier getLastFlowIdentifier(FlowEndpoint flowEndpoint, String resourceCrn) {
        return toFlowIdentifier(flowEndpoint.getLastFlowByResourceCrn(resourceCrn));
    }

    public static FlowIdentifier toFlowIdentifier(FlowLogResponse flow) {
        return StringUtils.isNotBlank(flow.getFlowId())
                ? new FlowIdentifier(FlowType.FLOW, flow.getFlowId())
                : new FlowIdentifier(FlowType.FLOW_CHAIN, flow.getFlowChainId());
    }
}
