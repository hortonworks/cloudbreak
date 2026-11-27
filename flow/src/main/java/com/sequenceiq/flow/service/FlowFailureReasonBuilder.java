package com.sequenceiq.flow.service;

import java.util.Objects;

import org.apache.commons.lang3.ClassUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.flow.api.model.FlowCheckResponse;

/**
 * Describes why a polled flow failed, from the flow's own result (flow type, failed state and failure reason) instead of the resource's
 * current status text. The message is shown to customers, so it names the flow by its display name and not the service the flow ran in;
 * callers log which service they polled.
 */
@Component
public class FlowFailureReasonBuilder {

    static final int MAX_REASON_LENGTH = 1000;

    static final String NO_FAILURE_REASON_RECORDED = "no failure reason was recorded";

    private static final Logger LOGGER = LoggerFactory.getLogger(FlowFailureReasonBuilder.class);

    private final FlowNameFormatService flowNameFormatService;

    public FlowFailureReasonBuilder(FlowNameFormatService flowNameFormatService) {
        this.flowNameFormatService = flowNameFormatService;
    }

    public String build(FlowCheckResponse flowCheckResponse) {
        return build(flowCheckResponse, null);
    }

    /**
     * @param flowCheckResponse the response of the failed flow or flow chain; its flow name and failed state are left out of the message if missing
     * @param fallbackReason    used if the latest attempt of the flow recorded no failure reason, before the reason of an earlier attempt;
     *                          callers pass only a reason they know belongs to this failure
     * @return the flow name, the failed state and the failure reason, capped at {@value #MAX_REASON_LENGTH} characters
     */
    public String build(FlowCheckResponse flowCheckResponse, String fallbackReason) {
        FlowCheckResponse response = Objects.requireNonNullElseGet(flowCheckResponse, FlowCheckResponse::new);
        String reason = describeFailedFlow(response) + ": " + getFailureCause(response, fallbackReason);
        if (reason.length() > MAX_REASON_LENGTH) {
            LOGGER.info("Failure reason of flow {} (flow chain {}) is capped at {} characters, the full reason: {}",
                    response.getFlowId(), response.getFlowChainId(), MAX_REASON_LENGTH, reason);
        }
        return StringUtils.abbreviate(reason, MAX_REASON_LENGTH);
    }

    private String describeFailedFlow(FlowCheckResponse response) {
        StringBuilder description = new StringBuilder("Flow");
        String flowName = getFlowName(response);
        if (StringUtils.isNotBlank(flowName)) {
            description.append(" '").append(flowName).append('\'');
        }
        description.append(" failed");
        if (StringUtils.isNotBlank(response.getFailedState())) {
            description.append(" in state ").append(response.getFailedState());
        }
        return description.toString();
    }

    private String getFlowName(FlowCheckResponse response) {
        if (StringUtils.isNotBlank(response.getFlowDisplayName())) {
            return response.getFlowDisplayName();
        } else if (StringUtils.isNotBlank(response.getFlowType())) {
            return flowNameFormatService.formatFlowName(ClassUtils.getShortClassName(response.getFlowType()));
        } else {
            return null;
        }
    }

    private String getFailureCause(FlowCheckResponse response, String fallbackReason) {
        if (StringUtils.isNotBlank(response.getReason())) {
            return response.getReason();
        } else if (StringUtils.isNotBlank(fallbackReason)) {
            return fallbackReason;
        } else if (StringUtils.isNotBlank(response.getEarlierAttemptReason())) {
            return NO_FAILURE_REASON_RECORDED + " for this attempt; an earlier attempt failed with: " + response.getEarlierAttemptReason();
        } else {
            return NO_FAILURE_REASON_RECORDED + describeFlowId(response);
        }
    }

    private String describeFlowId(FlowCheckResponse response) {
        if (StringUtils.isNotBlank(response.getFlowChainId())) {
            return " (flow chain id: " + response.getFlowChainId() + ")";
        } else if (StringUtils.isNotBlank(response.getFlowId())) {
            return " (flow id: " + response.getFlowId() + ")";
        } else {
            return "";
        }
    }
}
