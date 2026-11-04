package com.sequenceiq.redbeams.service.stack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import jakarta.ws.rs.ServerErrorException;
import jakarta.ws.rs.core.Response.Status;

import org.junit.jupiter.api.Test;

class RedbeamsIncreaseStorageSizeServiceTest {

    private final RedbeamsIncreaseStorageSizeService underTest = new RedbeamsIncreaseStorageSizeService();

    @Test
    void testIncreaseStorageSizeIsNotImplementedYet() {
        ServerErrorException exception = assertThrows(ServerErrorException.class, () -> underTest.increaseStorageSize("crn", 100));

        assertEquals(Status.NOT_IMPLEMENTED.getStatusCode(), exception.getResponse().getStatus());
    }
}
