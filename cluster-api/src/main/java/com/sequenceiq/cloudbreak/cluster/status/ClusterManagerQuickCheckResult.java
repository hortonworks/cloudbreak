package com.sequenceiq.cloudbreak.cluster.status;

import org.springframework.http.HttpStatus;

/**
 * Result of a quick Cloudera Manager API check.
 *
 * @param failureHttpStatus the HTTP status code of the failed call (0 when there was no HTTP response, for example on a socket timeout),
 *        null when Cloudera Manager is reachable
 */
public record ClusterManagerQuickCheckResult(Integer failureHttpStatus) {

    private static final int NO_HTTP_RESPONSE_CODE = 0;

    public static ClusterManagerQuickCheckResult success() {
        return new ClusterManagerQuickCheckResult(null);
    }

    public static ClusterManagerQuickCheckResult failure(int httpStatus) {
        return new ClusterManagerQuickCheckResult(httpStatus);
    }

    public boolean isReachable() {
        return failureHttpStatus == null;
    }

    /**
     * @return true when the call failed without any HTTP response, for example on a socket timeout
     */
    public boolean isNoHttpResponse() {
        return failureHttpStatus != null && failureHttpStatus == NO_HTTP_RESPONSE_CODE;
    }

    /**
     * @return true when there was no HTTP response at all or the answer was a gateway timeout
     */
    public boolean isTimeout() {
        return isNoHttpResponse() || failureHttpStatus != null && failureHttpStatus == HttpStatus.GATEWAY_TIMEOUT.value();
    }
}
