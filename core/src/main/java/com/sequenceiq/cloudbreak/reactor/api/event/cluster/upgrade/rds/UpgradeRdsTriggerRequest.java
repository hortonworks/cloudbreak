package com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.sequenceiq.cloudbreak.common.database.TargetMajorVersion;

public class UpgradeRdsTriggerRequest extends AbstractUpgradeRdsEvent {

    private final String backupLocation;

    private final String backupInstanceProfile;

    private final boolean forced;

    @JsonCreator
    public UpgradeRdsTriggerRequest(
            @JsonProperty("selector") String selector,
            @JsonProperty("resourceId") Long stackId,
            @JsonProperty("version") TargetMajorVersion version,
            @JsonProperty("backupLocation") String backupLocation,
            @JsonProperty("backupInstanceProfile") String backupInstanceProfile,
            @JsonProperty("forced") boolean forced) {
        super(selector, stackId, version);
        this.backupLocation = backupLocation;
        this.backupInstanceProfile = backupInstanceProfile;
        this.forced = forced;
    }

    public String getBackupLocation() {
        return backupLocation;
    }

    public String getBackupInstanceProfile() {
        return backupInstanceProfile;
    }

    public boolean isForced() {
        return forced;
    }

    @Override
    public String toString() {
        return "UpgradeRdsTriggerRequest{" +
                "backupLocation='" + backupLocation + '\'' +
                ", backupInstanceProfile='" + backupInstanceProfile + '\'' +
                ", forced=" + forced +
                "} " + super.toString();
    }
}
