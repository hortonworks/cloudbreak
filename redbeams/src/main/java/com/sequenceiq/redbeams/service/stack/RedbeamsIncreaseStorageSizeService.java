package com.sequenceiq.redbeams.service.stack;

import jakarta.ws.rs.ServerErrorException;
import jakarta.ws.rs.core.Response.Status;

import org.springframework.stereotype.Service;

import com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.responses.IncreaseDatabaseServerStorageSizeV4Response;

@Service
public class RedbeamsIncreaseStorageSizeService {

    // TODO: replace the stub with the increase storage size flow trigger
    public IncreaseDatabaseServerStorageSizeV4Response increaseStorageSize(String crn, int storageSizeInGb) {
        throw new ServerErrorException("Increasing the storage size of a database server is not implemented yet", Status.NOT_IMPLEMENTED);
    }
}
