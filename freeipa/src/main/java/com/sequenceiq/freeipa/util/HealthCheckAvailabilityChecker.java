package com.sequenceiq.freeipa.util;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.common.type.Versioned;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.service.image.ImageCatalogException;
import com.sequenceiq.freeipa.service.image.ImageNotFoundException;

@Component
public class HealthCheckAvailabilityChecker extends AvailabilityChecker {

    static final String HEALTH_CHECK_PACKAGE_NAME = "freeipa-health-agent";

    private static final Logger LOGGER = LoggerFactory.getLogger(HealthCheckAvailabilityChecker.class);

    // only check if package is available, its version does not matter
    private static final Versioned HEALTH_CHECK_PACKAGE_MIN_VERSION = () -> "0.0.0";

    // feature supported from 2.32
    private static final Versioned CDP_FREEIPA_HEALTH_AGENT_AFTER_VERSION = () -> "2.31.0";

    private static final Versioned LOAD_BALANCER_MIN_VERSION = () -> "2.1.0.2-b2228";

    @Value("${freeipa.loadbalancer.health-check.scoped-min-agent-version:}")
    private String scopedHealthCheckMinVersion;

    public boolean isCdpFreeIpaHeathAgentAvailable(Stack stack) {
        return isAvailable(stack, CDP_FREEIPA_HEALTH_AGENT_AFTER_VERSION)
                && isPackageAvailable(stack, HEALTH_CHECK_PACKAGE_NAME, HEALTH_CHECK_PACKAGE_MIN_VERSION);
    }

    /**
     * Whether the health agent in the stack's image serves the load balancer health check.
     */
    public boolean isLoadBalancerSupported(Stack stack) {
        return isPackageVersionAtLeast(HEALTH_CHECK_PACKAGE_NAME, LOAD_BALANCER_MIN_VERSION, getImageService().getImageForStack(stack));
    }

    /**
     * Whether the health agent in the stack's image understands the {@code ?scope=} query of the load balancer health check.
     * <p>
     * The stack's image is checked, not every instance: the load balancer is updated during the upscale step of an upgrade, while
     * nodes on the old image are still running. Agents without scope support ignore the query and run the full check, so scoped paths
     * are valid on every node. They are held back for old agents because they would cost more: on Azure, scoped probes replace one
     * shared probe with three, so an old agent would run three full checks per interval instead of one, and on AWS an existing target
     * group would briefly drop new connections for a path change that brings nothing.
     * <p>
     * No configured minimum version, no agent version in the image and an image that cannot be found all count as not supported.
     */
    public boolean isScopedHealthCheckSupported(Stack stack) {
        boolean supported;
        if (StringUtils.isBlank(scopedHealthCheckMinVersion)) {
            LOGGER.debug("No minimum health agent version is configured for scoped health checks.");
            supported = false;
        } else {
            try {
                supported = isPackageVersionAtLeast(HEALTH_CHECK_PACKAGE_NAME, () -> scopedHealthCheckMinVersion,
                        getImageService().getImageForStack(stack));
            } catch (ImageNotFoundException | ImageCatalogException e) {
                LOGGER.warn("Could not get the image of stack {}, scoped health checks are not used: {}", stack.getId(), e.getMessage());
                supported = false;
            }
        }
        return supported;
    }
}
