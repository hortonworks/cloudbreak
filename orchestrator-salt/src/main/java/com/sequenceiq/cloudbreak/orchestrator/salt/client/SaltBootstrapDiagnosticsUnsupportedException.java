package com.sequenceiq.cloudbreak.orchestrator.salt.client;

/**
 * Thrown when the salt-bootstrap on a gateway has no diagnostics endpoint (HTTP 404), so it is too old to be diagnosed. It is not retried, and no
 * other gateway is tried either, as they run the same salt-bootstrap version.
 */
public class SaltBootstrapDiagnosticsUnsupportedException extends RuntimeException {

    public SaltBootstrapDiagnosticsUnsupportedException(String message) {
        super(message);
    }
}
