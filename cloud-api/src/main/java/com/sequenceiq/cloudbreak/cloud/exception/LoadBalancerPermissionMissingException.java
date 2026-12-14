package com.sequenceiq.cloudbreak.cloud.exception;

/**
 * Thrown when the cloud credential is not allowed to set the attributes of a new or reused load balancer and cross-zone load balancing
 * is enforced. The message is human-readable and safe to surface to the user.
 */
public class LoadBalancerPermissionMissingException extends CloudConnectorException {

    public LoadBalancerPermissionMissingException(String message, Throwable cause) {
        super(message, cause);
    }
}
