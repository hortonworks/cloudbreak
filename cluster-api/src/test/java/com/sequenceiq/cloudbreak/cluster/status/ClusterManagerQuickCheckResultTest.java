package com.sequenceiq.cloudbreak.cluster.status;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ClusterManagerQuickCheckResultTest {

    @Test
    void testSuccess() {
        assertResult(ClusterManagerQuickCheckResult.success(), true, false, false);
    }

    @Test
    void testNoHttpResponse() {
        assertResult(ClusterManagerQuickCheckResult.failure(0), false, true, true);
    }

    @Test
    void testGatewayTimeout() {
        assertResult(ClusterManagerQuickCheckResult.failure(504), false, true, false);
    }

    @Test
    void testUnauthorized() {
        assertResult(ClusterManagerQuickCheckResult.failure(401), false, false, false);
    }

    private void assertResult(ClusterManagerQuickCheckResult result, boolean reachable, boolean timeout, boolean noHttpResponse) {
        assertEquals(reachable, result.isReachable());
        assertEquals(timeout, result.isTimeout());
        assertEquals(noHttpResponse, result.isNoHttpResponse());
    }
}
