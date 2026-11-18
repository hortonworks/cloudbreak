package com.sequenceiq.cloudbreak.cloud.event.resource.migration.aws;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.sequenceiq.cloudbreak.cloud.event.CloudPlatformResult;
import com.sequenceiq.cloudbreak.common.event.FlowPayload;

public class DeleteCloudFormationResult extends CloudPlatformResult implements FlowPayload {

    private final boolean cloudFormationTemplateDeleted;

    private final String missingSecurityGroupCheckPermission;

    public DeleteCloudFormationResult(Long resourceId, boolean cloudFormationTemplateDeleted, String missingSecurityGroupCheckPermission) {
        super(resourceId);
        this.cloudFormationTemplateDeleted = cloudFormationTemplateDeleted;
        this.missingSecurityGroupCheckPermission = missingSecurityGroupCheckPermission;
    }

    @JsonCreator
    public DeleteCloudFormationResult(
            @JsonProperty("statusReason") String statusReason,
            @JsonProperty("errorDetails") Exception errorDetails,
            @JsonProperty("resourceId") Long resourceId) {
        super(statusReason, errorDetails, resourceId);
        this.cloudFormationTemplateDeleted = false;
        this.missingSecurityGroupCheckPermission = null;
    }

    public boolean isCloudFormationTemplateDeleted() {
        return cloudFormationTemplateDeleted;
    }

    public String getMissingSecurityGroupCheckPermission() {
        return missingSecurityGroupCheckPermission;
    }

    @Override
    public String toString() {
        return "DeleteCloudFormationResult{" +
                "cloudFormationTemplateDeleted=" + cloudFormationTemplateDeleted +
                ", missingSecurityGroupCheckPermission='" + missingSecurityGroupCheckPermission + '\'' +
                '}';
    }
}
