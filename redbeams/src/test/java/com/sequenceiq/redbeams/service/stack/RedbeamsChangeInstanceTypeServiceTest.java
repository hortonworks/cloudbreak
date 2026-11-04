package com.sequenceiq.redbeams.service.stack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import jakarta.ws.rs.ServerErrorException;
import jakarta.ws.rs.core.Response.Status;

import org.junit.jupiter.api.Test;

class RedbeamsChangeInstanceTypeServiceTest {

    private final RedbeamsChangeInstanceTypeService underTest = new RedbeamsChangeInstanceTypeService();

    @Test
    void testChangeInstanceTypeIsNotImplementedYet() {
        ServerErrorException exception = assertThrows(ServerErrorException.class, () -> underTest.changeInstanceType("crn", "db.m5.xlarge"));

        assertEquals(Status.NOT_IMPLEMENTED.getStatusCode(), exception.getResponse().getStatus());
    }

    @Test
    void testGetValidInstanceTypeOptionsIsNotImplementedYet() {
        ServerErrorException exception = assertThrows(ServerErrorException.class, () -> underTest.getValidInstanceTypeOptions("crn"));

        assertEquals(Status.NOT_IMPLEMENTED.getStatusCode(), exception.getResponse().getStatus());
    }
}
