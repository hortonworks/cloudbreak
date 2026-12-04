package com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.sequenceiq.cloudbreak.common.database.TargetMajorVersion;

public class UpgradeRdsUpgradeDatabaseServerRequest extends AbstractUpgradeRdsEvent {

    private final boolean forced;

    @JsonCreator
    public UpgradeRdsUpgradeDatabaseServerRequest(
            @JsonProperty("resourceId") Long stackId,
            @JsonProperty("version") TargetMajorVersion version,
            @JsonProperty("forced") boolean forced) {
        super(stackId, version);
        this.forced = forced;
    }

    public boolean isForced() {
        return forced;
    }

    @Override
    public String toString() {
        return "UpgradeRdsUpgradeDatabaseServerRequest{" +
                "forced=" + forced +
                "} " + super.toString();
    }
}
