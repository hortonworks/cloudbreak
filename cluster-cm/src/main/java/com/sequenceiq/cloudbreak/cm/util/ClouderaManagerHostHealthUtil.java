package com.sequenceiq.cloudbreak.cm.util;

import static org.apache.commons.collections4.CollectionUtils.emptyIfNull;

import java.util.List;
import java.util.stream.Stream;

import com.cloudera.api.swagger.model.ApiHealthCheck;
import com.cloudera.api.swagger.model.ApiHealthSummary;
import com.cloudera.api.swagger.model.ApiHost;

public final class ClouderaManagerHostHealthUtil {

    public static final String HOST_SCM_HEALTH = "HOST_SCM_HEALTH";

    public static final String HOST_VIEW_FULL = "FULL";

    private static final String HOST_AGENT_CERTIFICATE_EXPIRY = "HOST_AGENT_CERTIFICATE_EXPIRY";

    private ClouderaManagerHostHealthUtil() {
    }

    public static Stream<ApiHealthCheck> getHostScmHealthChecks(ApiHost host) {
        return emptyIfNull(host.getHealthChecks()).stream()
                .filter(healthCheck -> HOST_SCM_HEALTH.equals(healthCheck.getName()));
    }

    /**
     * A host is healthy when its health is GOOD, or CONCERNING only because of the expiring agent certificate.
     */
    public static boolean isGoodHealth(ApiHost apiHost) {
        ApiHealthSummary healthSummary = apiHost.getHealthSummary();
        if (healthSummary == ApiHealthSummary.GOOD) {
            return true;
        } else if (healthSummary == ApiHealthSummary.CONCERNING) {
            List<String> concerningHealthCheckNames = emptyIfNull(apiHost.getHealthChecks()).stream()
                    .filter(apiHealthCheck -> ApiHealthSummary.CONCERNING.equals(apiHealthCheck.getSummary()))
                    .map(ApiHealthCheck::getName)
                    .toList();
            return concerningHealthCheckNames.size() == 1 && HOST_AGENT_CERTIFICATE_EXPIRY.equals(concerningHealthCheckNames.getFirst());
        }
        return false;
    }
}
