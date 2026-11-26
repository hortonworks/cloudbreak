package com.sequenceiq.cloudbreak.cm.exception;

/**
 * Identifies a single Cloudera Manager role whose stderr can be fetched: the cluster, the service within it and the
 * role within that service, as required by {@link com.cloudera.api.swagger.RolesResourceApi#getStandardError}.
 */
public record RoleLogTarget(String clusterName, String serviceName, String roleName) {
}
