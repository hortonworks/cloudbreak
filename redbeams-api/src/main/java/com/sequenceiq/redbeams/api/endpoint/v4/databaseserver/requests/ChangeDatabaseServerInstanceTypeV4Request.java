package com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.requests;

import jakarta.validation.constraints.NotBlank;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.sequenceiq.redbeams.doc.ModelDescriptions;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = ModelDescriptions.CHANGE_INSTANCE_TYPE_REQUEST)
@JsonIgnoreProperties(ignoreUnknown = true)
public class ChangeDatabaseServerInstanceTypeV4Request {

    @NotBlank
    @Schema(description = ModelDescriptions.ChangeInstanceTypeModelDescriptions.INSTANCE_TYPE, requiredMode = Schema.RequiredMode.REQUIRED)
    private String instanceType;

    public String getInstanceType() {
        return instanceType;
    }

    public void setInstanceType(String instanceType) {
        this.instanceType = instanceType;
    }

    @Override
    public String toString() {
        return "ChangeDatabaseServerInstanceTypeV4Request{" +
                "instanceType='" + instanceType + '\'' +
                '}';
    }
}
