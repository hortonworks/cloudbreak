package com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.validation;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.sequenceiq.cloudbreak.common.database.TargetMajorVersion;
import com.sequenceiq.cloudbreak.common.event.AcceptResult;
import com.sequenceiq.cloudbreak.common.json.JsonIgnoreDeserialization;
import com.sequenceiq.cloudbreak.eventbus.Promise;

public class ValidateRdsUpgradeTriggerRequest extends AbstractValidateRdsUpgradeEvent {

    private final TargetMajorVersion version;

    private final boolean forced;

    @JsonCreator
    public ValidateRdsUpgradeTriggerRequest(
            @JsonProperty("selector") String selector,
            @JsonProperty("resourceId") Long stackId,
            @JsonProperty("version") TargetMajorVersion version,
            @JsonProperty("forced") boolean forced,
            @JsonIgnoreDeserialization @JsonProperty("accepted") Promise<AcceptResult> accepted) {
        super(selector, stackId, accepted);
        this.version = version;
        this.forced = forced;
    }

    public TargetMajorVersion getVersion() {
        return version;
    }

    public boolean isForced() {
        return forced;
    }
}
