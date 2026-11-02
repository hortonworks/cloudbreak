package com.sequenceiq.freeipa.converter.cloud;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import jakarta.inject.Inject;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.cloud.model.CloudLoadBalancer;
import com.sequenceiq.cloudbreak.cloud.model.Group;
import com.sequenceiq.cloudbreak.cloud.model.HealthProbeParameters;
import com.sequenceiq.cloudbreak.cloud.model.NetworkProtocol;
import com.sequenceiq.cloudbreak.cloud.model.TargetGroupPortPair;
import com.sequenceiq.common.api.type.LoadBalancerType;
import com.sequenceiq.freeipa.entity.LoadBalancer;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.entity.TargetGroup;
import com.sequenceiq.freeipa.service.loadbalancer.FreeIpaLoadBalancerService;
import com.sequenceiq.freeipa.service.loadbalancer.LoadBalancerHealthCheckScopes;
import com.sequenceiq.freeipa.util.HealthCheckAvailabilityChecker;

@Service
public class LoadBalancerToCloudLoadBalancerConverter {

    @Value("${freeipa.loadbalancer.health-check.path}")
    private String healthCheckPath;

    @Value("${freeipa.loadbalancer.health-check.port}")
    private int healthCheckPort;

    @Value("${freeipa.loadbalancer.health-check.protocol}")
    private String healthCheckProtocol;

    @Value("${freeipa.loadbalancer.health-check.interval}")
    private int healthCheckInterval;

    @Value("${freeipa.loadbalancer.health-check.probeDownThreshold}")
    private int healthCheckProbeDownThreshold;

    @Inject
    private FreeIpaLoadBalancerService freeIpaLoadBalancerService;

    @Inject
    private LoadBalancerHealthCheckScopes healthCheckScopes;

    @Inject
    private HealthCheckAvailabilityChecker healthCheckAvailabilityChecker;

    public List<CloudLoadBalancer> convertLoadBalancer(Stack stack, Set<Group> instanceGroups) {
        Optional<LoadBalancer> loadBalancer = freeIpaLoadBalancerService.findByStackId(stack.getId());
        if (loadBalancer.isPresent()) {
            CloudLoadBalancer cloudLoadBalancer = new CloudLoadBalancer(LoadBalancerType.PRIVATE);
            boolean scopedHealthCheck = useScopedHealthCheck(stack);
            loadBalancer.get().getTargetGroups().forEach(targetGroup ->
                    cloudLoadBalancer.addPortToTargetGroupMapping(
                            new TargetGroupPortPair(targetGroup.getTrafficPort(), getTrafficProtocol(targetGroup),
                                    getHealthProbeParameters(targetGroup.getTrafficPort(), scopedHealthCheck)), instanceGroups));
            return Collections.singletonList(cloudLoadBalancer);
        } else {
            return Collections.emptyList();
        }
    }

    /**
     * Scoped health checks need a platform that supports separate probes per target group and a health agent in the image that
     * understands the scope. Otherwise the shared health check path, which every agent version serves, is used.
     */
    private boolean useScopedHealthCheck(Stack stack) {
        return healthCheckScopes.isScopedVariant(stack.getPlatformvariant())
                && healthCheckAvailabilityChecker.isScopedHealthCheckSupported(stack);
    }

    private HealthProbeParameters getHealthProbeParameters(int trafficPort, boolean scopedHealthCheck) {
        NetworkProtocol protocol = NetworkProtocol.valueOf(healthCheckProtocol);
        Optional<String> scope = scopedHealthCheck ? healthCheckScopes.getScope(trafficPort) : Optional.empty();
        return scope
                .map(scopeName -> new HealthProbeParameters(healthCheckPath + "?scope=" + scopeName, healthCheckPort, protocol, healthCheckInterval,
                        healthCheckProbeDownThreshold, String.format("port-%d-%s-probe", healthCheckPort, scopeName), true))
                .orElseGet(() -> new HealthProbeParameters(healthCheckPath, healthCheckPort, protocol, healthCheckInterval,
                        healthCheckProbeDownThreshold));
    }

    private NetworkProtocol getTrafficProtocol(TargetGroup targetGroup) {
        return NetworkProtocol.valueOf(targetGroup.getProtocol());
    }
}
