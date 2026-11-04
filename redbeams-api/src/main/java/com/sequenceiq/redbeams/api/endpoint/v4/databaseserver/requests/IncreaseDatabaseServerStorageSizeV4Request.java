package com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.requests;

import jakarta.validation.constraints.Min;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.sequenceiq.redbeams.doc.ModelDescriptions;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = ModelDescriptions.INCREASE_STORAGE_SIZE_REQUEST)
@JsonIgnoreProperties(ignoreUnknown = true)
public class IncreaseDatabaseServerStorageSizeV4Request {

    @Min(1)
    @Schema(description = ModelDescriptions.IncreaseStorageSizeModelDescriptions.STORAGE_SIZE_IN_GB, requiredMode = Schema.RequiredMode.REQUIRED)
    private int storageSizeInGb;

    public int getStorageSizeInGb() {
        return storageSizeInGb;
    }

    public void setStorageSizeInGb(int storageSizeInGb) {
        this.storageSizeInGb = storageSizeInGb;
    }

    @Override
    public String toString() {
        return "IncreaseDatabaseServerStorageSizeV4Request{" +
                "storageSizeInGb=" + storageSizeInGb +
                '}';
    }
}
