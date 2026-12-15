package com.sequenceiq.cloudbreak.orchestrator.salt.domain;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * One cross-node check of the salt-bootstrap diagnostics, mirrors {@code saltboot.DiagnosticsCheck}. Missing or null {@code nodes} become an empty list.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DiagnosticsCheck(String id, String status, String message, List<String> nodes) {

    public DiagnosticsCheck {
        nodes = nodes == null ? List.of() : nodes;
    }
}
