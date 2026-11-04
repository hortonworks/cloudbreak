package com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.responses;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.redbeams.doc.ModelDescriptions;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = ModelDescriptions.INCREASE_STORAGE_SIZE_RESPONSE)
@JsonIgnoreProperties(ignoreUnknown = true)
public class IncreaseDatabaseServerStorageSizeV4Response {

    @Schema(description = ModelDescriptions.FLOW_IDENTIFIER)
    private FlowIdentifier flowIdentifier;

    public FlowIdentifier getFlowIdentifier() {
        return flowIdentifier;
    }

    public void setFlowIdentifier(FlowIdentifier flowIdentifier) {
        this.flowIdentifier = flowIdentifier;
    }

    @Override
    public String toString() {
        return "IncreaseDatabaseServerStorageSizeV4Response{" +
                "flowIdentifier=" + flowIdentifier +
                '}';
    }
}
