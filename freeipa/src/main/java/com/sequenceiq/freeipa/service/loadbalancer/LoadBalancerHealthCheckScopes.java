package com.sequenceiq.freeipa.service.loadbalancer;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Maps load balancer traffic ports to the FreeIPA health agent check scope of the service behind them, so each target group
 * probes only that service. Platform variants not listed in {@code scoped-variants} keep the shared, unscoped health check.
 * Whether a particular stack uses the scopes also depends on its health agent version, see
 * {@link com.sequenceiq.freeipa.util.HealthCheckAvailabilityChecker#isScopedHealthCheckSupported}.
 */
@Component
@ConfigurationProperties(prefix = "freeipa.loadbalancer.health-check")
public class LoadBalancerHealthCheckScopes {

    private Map<String, String> scopes = new HashMap<>();

    private Set<String> scopedVariants = new HashSet<>();

    public Map<String, String> getScopes() {
        return scopes;
    }

    public void setScopes(Map<String, String> scopes) {
        this.scopes = scopes;
    }

    public Set<String> getScopedVariants() {
        return scopedVariants;
    }

    public void setScopedVariants(Set<String> scopedVariants) {
        this.scopedVariants = scopedVariants;
    }

    public boolean isScopedVariant(String platformVariant) {
        return scopedVariants.contains(platformVariant);
    }

    public Optional<String> getScope(int trafficPort) {
        return Optional.ofNullable(scopes.get(String.valueOf(trafficPort)));
    }
}
