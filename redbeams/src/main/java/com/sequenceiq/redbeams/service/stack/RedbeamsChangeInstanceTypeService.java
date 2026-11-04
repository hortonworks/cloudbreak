package com.sequenceiq.redbeams.service.stack;

import jakarta.ws.rs.ServerErrorException;
import jakarta.ws.rs.core.Response.Status;

import org.springframework.stereotype.Service;

import com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.responses.ChangeDatabaseServerInstanceTypeV4Response;
import com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.responses.ValidDatabaseServerInstanceTypeOptionsV4Response;

@Service
public class RedbeamsChangeInstanceTypeService {

    // TODO: replace the stubs with the change instance type flow trigger and cloud provider lookups
    public ChangeDatabaseServerInstanceTypeV4Response changeInstanceType(String crn, String instanceType) {
        throw new ServerErrorException("Changing the instance type of a database server is not implemented yet", Status.NOT_IMPLEMENTED);
    }

    public ValidDatabaseServerInstanceTypeOptionsV4Response getValidInstanceTypeOptions(String crn) {
        throw new ServerErrorException("Listing the valid instance types of a database server is not implemented yet", Status.NOT_IMPLEMENTED);
    }
}
