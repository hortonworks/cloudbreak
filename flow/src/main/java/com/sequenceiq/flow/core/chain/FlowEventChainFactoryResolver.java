package com.sequenceiq.flow.core.chain;

import java.util.List;
import java.util.Optional;

import jakarta.annotation.Resource;

import org.springframework.stereotype.Component;

/**
 * Finds the {@link FlowEventChainFactory} that created a flow chain, for the chain lifecycle callbacks.
 */
@Component
public class FlowEventChainFactoryResolver {

    private static final char CHAIN_TYPE_SEPARATOR = '/';

    @Resource
    private List<FlowEventChainFactory<?>> flowEventChainFactories;

    /**
     * @param flowChainType the chain type; a nested chain's type is its parents' names and its own, separated by {@code /}
     * @return the factory whose name is the last segment of the chain type
     */
    public Optional<FlowEventChainFactory<?>> findByChainType(String flowChainType) {
        if (flowChainType == null) {
            return Optional.empty();
        }
        String leafChainType = leafChainType(flowChainType);
        return flowEventChainFactories.stream()
                .filter(factory -> factory.getName().equals(leafChainType))
                .findFirst();
    }

    public String leafChainType(String flowChainType) {
        return flowChainType.substring(flowChainType.lastIndexOf(CHAIN_TYPE_SEPARATOR) + 1);
    }
}
