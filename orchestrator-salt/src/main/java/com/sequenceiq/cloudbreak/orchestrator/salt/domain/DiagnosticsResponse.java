package com.sequenceiq.cloudbreak.orchestrator.salt.domain;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Response of the salt-bootstrap diagnostics distribute endpoint; the per-node {@code nodes} are deliberately not mapped, only the checks are used.
 * Missing or null {@code checks} become an empty list.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DiagnosticsResponse(List<DiagnosticsCheck> checks, String errorText, int statusCode) {

    public DiagnosticsResponse {
        checks = checks == null ? List.of() : checks;
    }
}
