package com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.validation;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.sequenceiq.cloudbreak.common.database.TargetMajorVersion;

public class ValidateRdsUpgradeOnCloudProviderRequest extends AbstractValidateRdsUpgradeEvent {

    private final TargetMajorVersion version;

    private final boolean forced;

    @JsonCreator
    public ValidateRdsUpgradeOnCloudProviderRequest(
            @JsonProperty("resourceId") Long stackId,
            @JsonProperty("version") TargetMajorVersion version,
            @JsonProperty("forced") boolean forced) {
        super(stackId);
        this.version = version;
        this.forced = forced;
    }

    public TargetMajorVersion getVersion() {
        return version;
    }

    public boolean isForced() {
        return forced;
    }

    @Override
    public String toString() {
        return "ValidateRdsUpgradeOnCloudProviderRequest{" +
                "version=" + version +
                ", forced=" + forced +
                "} " + super.toString();
    }
}