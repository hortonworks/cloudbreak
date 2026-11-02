package com.sequenceiq.freeipa.service.loadbalancer;

import static com.sequenceiq.environment.environment.dto.FreeIpaLoadBalancerType.INTERNAL_NLB;

import java.util.Set;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.sequenceiq.environment.environment.dto.FreeIpaLoadBalancerType;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.service.stack.StackService;
import com.sequenceiq.freeipa.util.HealthCheckAvailabilityChecker;

@Service
public class FreeIpaLoadBalancerProvisionCondition {

    private static final Logger LOGGER = LoggerFactory.getLogger(FreeIpaLoadBalancerProvisionCondition.class);

    @Inject
    private StackService stackService;

    @Value("${freeipa.loadbalancer.supported-variants}")
    private Set<String> supportedVariants;

    @Inject
    private HealthCheckAvailabilityChecker healthCheckAvailabilityChecker;

    public boolean loadBalancerProvisionEnabled(Long stackId, FreeIpaLoadBalancerType loadBalancer) {
        Stack stack = stackService.getStackById(stackId);
        if (loadBalancerCreationSupported(stack) && internalLoadbalancerRequested(loadBalancer)) {
            LOGGER.debug("Load balancer creation is enabled for FreeIPA cluster.");
            return true;
        } else {
            LOGGER.debug("Load balancer creation is not enabled for FreeIPA cluster. Platform variant supported: {}, " +
                            "Health agent version supported: {}, LoadBalancer creation in request: {}",
                    supportedVariants.contains(stack.getPlatformvariant()),
                    healthCheckAvailabilityChecker.isLoadBalancerSupported(stack),
                    loadBalancer);
            return false;
        }
    }

    private boolean internalLoadbalancerRequested(FreeIpaLoadBalancerType loadBalancer) {
        return loadBalancer == INTERNAL_NLB;
    }

    private boolean loadBalancerCreationSupported(Stack stack) {
        return supportedVariants.contains(stack.getPlatformvariant())
                && healthCheckAvailabilityChecker.isLoadBalancerSupported(stack);
    }

}
