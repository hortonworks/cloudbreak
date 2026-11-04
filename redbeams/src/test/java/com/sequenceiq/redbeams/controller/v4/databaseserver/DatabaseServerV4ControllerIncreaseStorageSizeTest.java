package com.sequenceiq.redbeams.controller.v4.databaseserver;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.requests.IncreaseDatabaseServerStorageSizeV4Request;
import com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.responses.IncreaseDatabaseServerStorageSizeV4Response;
import com.sequenceiq.redbeams.service.stack.RedbeamsIncreaseStorageSizeService;

@ExtendWith(MockitoExtension.class)
class DatabaseServerV4ControllerIncreaseStorageSizeTest {

    private static final String CRN = "crn:cdp:redbeams:us-west-1:cloudera:databaseServer:name";

    @Mock
    private RedbeamsIncreaseStorageSizeService redbeamsIncreaseStorageSizeService;

    @InjectMocks
    private DatabaseServerV4Controller underTest;

    @Test
    void testIncreaseStorageSize() {
        IncreaseDatabaseServerStorageSizeV4Request request = new IncreaseDatabaseServerStorageSizeV4Request();
        request.setStorageSizeInGb(200);
        IncreaseDatabaseServerStorageSizeV4Response expected = new IncreaseDatabaseServerStorageSizeV4Response();
        when(redbeamsIncreaseStorageSizeService.increaseStorageSize(CRN, 200)).thenReturn(expected);

        assertSame(expected, underTest.increaseStorageSize(CRN, request));
    }
}
