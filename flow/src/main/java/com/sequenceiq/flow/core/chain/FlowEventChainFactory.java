package com.sequenceiq.flow.core.chain;

import java.util.Map;

import com.sequenceiq.cloudbreak.common.event.Payload;
import com.sequenceiq.flow.api.model.operation.OperationType;
import com.sequenceiq.flow.core.FlowEventContext;
import com.sequenceiq.flow.core.chain.config.FlowTriggerEventQueue;
import com.sequenceiq.flow.core.config.FlowToOperationNameConverter;

public interface FlowEventChainFactory<P extends Payload> {

    String initEvent();

    FlowTriggerEventQueue createFlowTriggerEventQueue(P event);

    default FlowTriggerEventQueue createFlowTriggerEventQueue(P event, Map<Object, Object> contextParams) {
        return createFlowTriggerEventQueue(event);
    }

    default String getName() {
        return getClass().getSimpleName();
    }

    default OperationType getFlowOperationType() {
        return OperationType.UNKNOWN;
    }

    default String getOperationName() {
        return FlowToOperationNameConverter.toOperationName(getClass().getSimpleName().replace("FlowEventChainFactory", ""));
    }

    /**
     * Is called when a flow running in a flowchain is finalized after a failure
     * @param flowEventContext flowEventContext
     */
    default void onFlowChainFailure(FlowEventContext flowEventContext) {
    }

    /**
     * Is called once when every flow of this flowchain has finished without a failure, before a parent flowchain continues.
     * Exceptions are logged and do not affect the flowchain.
     *
     * @param flowChainId  the id of the finished flowchain
     * @param triggerEvent the event that started the flowchain
     */
    default void onFlowChainSuccess(String flowChainId, Payload triggerEvent) {
    }
}
