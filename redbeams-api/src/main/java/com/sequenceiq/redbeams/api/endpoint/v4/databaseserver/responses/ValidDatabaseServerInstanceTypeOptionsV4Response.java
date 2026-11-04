package com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.responses;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.sequenceiq.redbeams.doc.ModelDescriptions;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = ModelDescriptions.VALID_INSTANCE_TYPE_OPTIONS_RESPONSE)
@JsonIgnoreProperties(ignoreUnknown = true)
public class ValidDatabaseServerInstanceTypeOptionsV4Response {

    @Schema(description = ModelDescriptions.ChangeInstanceTypeModelDescriptions.CURRENT_INSTANCE_TYPE)
    private String currentInstanceType;

    @Schema(description = ModelDescriptions.ChangeInstanceTypeModelDescriptions.VALID_INSTANCE_TYPES)
    private List<String> validInstanceTypes = new ArrayList<>();

    public String getCurrentInstanceType() {
        return currentInstanceType;
    }

    public void setCurrentInstanceType(String currentInstanceType) {
        this.currentInstanceType = currentInstanceType;
    }

    public List<String> getValidInstanceTypes() {
        return validInstanceTypes;
    }

    public void setValidInstanceTypes(List<String> validInstanceTypes) {
        this.validInstanceTypes = validInstanceTypes;
    }

    @Override
    public String toString() {
        return "ValidDatabaseServerInstanceTypeOptionsV4Response{" +
                "currentInstanceType='" + currentInstanceType + '\'' +
                ", validInstanceTypes=" + validInstanceTypes +
                '}';
    }
}
