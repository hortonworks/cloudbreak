package com.sequenceiq.cloudbreak.orchestrator.salt.domain;

import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Request of the salt-bootstrap {@code saltboot/diagnostics/distribute} endpoint, mirrors {@code saltboot.DiagnosticsRequest}.
 * Null fields are left out, so salt-bootstrap applies its own defaults for them.
 *
 * @param targets            the nodes to collect the diagnostics from
 * @param logLines           number of log lines to collect per log; null means the node's configured default, salt-bootstrap caps it at its
 *                           configured maximum
 * @param additionalUnits    extra systemd units to report next to the salt units; invalid names are reported as rejected, the request still runs
 * @param saltUserPassword   expected saltuser password, checked against /etc/shadow on the nodes. Sent to every target, so only set it when needed.
 *                           Never log it, it is left out of {@link #toString()}
 * @param probeDeadline      how long every node collects, as a Go duration, e.g. "10s"; null means each node's configured deadline
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DiagnosticsRequest(List<String> targets, Integer logLines, Set<String> additionalUnits, String saltUserPassword, String probeDeadline) {

    @Override
    public String toString() {
        return "DiagnosticsRequest{" +
                "targets=" + targets +
                ", logLines=" + logLines +
                ", additionalUnits=" + additionalUnits +
                ", saltUserPasswordSet=" + (saltUserPassword != null) +
                ", probeDeadline='" + probeDeadline + '\'' +
                '}';
    }
}
