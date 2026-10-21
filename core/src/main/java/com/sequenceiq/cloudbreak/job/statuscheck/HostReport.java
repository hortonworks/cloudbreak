package com.sequenceiq.cloudbreak.job.statuscheck;

public enum HostReport {
    NONE,
    UNHEALTHY,
    RECOVERED,
    DELETED_ON_PROVIDER_SIDE,
    DELETED_BY_PROVIDER
}
