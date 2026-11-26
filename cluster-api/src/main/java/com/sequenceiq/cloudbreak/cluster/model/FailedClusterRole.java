package com.sequenceiq.cloudbreak.cluster.model;

/**
 * An immutable description of a single Cloudera Manager role that is in a failed (BAD health) state. The {@code reason}
 * is a short, human readable summary built from the role's BAD health-check names and explanations; it is capped by the
 * producer so it is safe to surface.
 */
public record FailedClusterRole(String serviceName, String roleName, String hostName, String reason) {
}
