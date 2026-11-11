package com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request;

import java.util.List;
import java.util.StringJoiner;

import jakarta.validation.constraints.NotEmpty;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.sequenceiq.cloudbreak.doc.ModelDescriptions.InstanceGroupModelDescription;
import com.sequenceiq.cloudbreak.doc.ModelDescriptions.TemplateModelDescription;
import com.sequenceiq.common.model.JsonEntity;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema
@JsonIgnoreProperties(ignoreUnknown = true)
public class UpdateFallbackInstanceTypesV4Request implements JsonEntity {

    @NotEmpty
    @Schema(description = InstanceGroupModelDescription.INSTANCE_GROUP_NAME, requiredMode = Schema.RequiredMode.REQUIRED)
    private String group;

    @Schema(description = TemplateModelDescription.REPLACE_FALLBACK_INSTANCE_TYPES)
    private List<String> fallbackInstanceTypes;

    public String getGroup() {
        return group;
    }

    public void setGroup(String group) {
        this.group = group;
    }

    public List<String> getFallbackInstanceTypes() {
        return fallbackInstanceTypes;
    }

    public void setFallbackInstanceTypes(List<String> fallbackInstanceTypes) {
        this.fallbackInstanceTypes = fallbackInstanceTypes;
    }

    @Override
    public String toString() {
        return new StringJoiner(", ", UpdateFallbackInstanceTypesV4Request.class.getSimpleName() + "[", "]")
                .add("group='" + group + "'")
                .add("fallbackInstanceTypes=" + fallbackInstanceTypes)
                .toString();
    }
}
