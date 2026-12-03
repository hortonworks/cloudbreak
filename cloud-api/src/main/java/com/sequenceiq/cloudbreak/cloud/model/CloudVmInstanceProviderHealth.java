package com.sequenceiq.cloudbreak.cloud.model;

/**
 * Provider reported health of a VM instance beyond its power state (e.g. AWS EC2 system and instance status checks).
 *
 * @param cloudInstance the instance the health belongs to
 * @param status        the summarized health
 * @param details       human readable provider specific text, may be null
 */
public record CloudVmInstanceProviderHealth(CloudInstance cloudInstance, ProviderHealthStatus status, String details) {

    public enum ProviderHealthStatus {
        OK,
        IMPAIRED,
        UNKNOWN
    }
}
