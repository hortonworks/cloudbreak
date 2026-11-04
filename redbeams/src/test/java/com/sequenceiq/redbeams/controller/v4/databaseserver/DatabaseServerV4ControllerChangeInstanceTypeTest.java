package com.sequenceiq.redbeams.controller.v4.databaseserver;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.requests.ChangeDatabaseServerInstanceTypeV4Request;
import com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.responses.ChangeDatabaseServerInstanceTypeV4Response;
import com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.responses.ValidDatabaseServerInstanceTypeOptionsV4Response;
import com.sequenceiq.redbeams.service.stack.RedbeamsChangeInstanceTypeService;

@ExtendWith(MockitoExtension.class)
class DatabaseServerV4ControllerChangeInstanceTypeTest {

    private static final String CRN = "crn:cdp:redbeams:us-west-1:cloudera:databaseServer:name";

    @Mock
    private RedbeamsChangeInstanceTypeService redbeamsChangeInstanceTypeService;

    @InjectMocks
    private DatabaseServerV4Controller underTest;

    @Test
    void testChangeInstanceType() {
        ChangeDatabaseServerInstanceTypeV4Request request = new ChangeDatabaseServerInstanceTypeV4Request();
        request.setInstanceType("db.m5.xlarge");
        ChangeDatabaseServerInstanceTypeV4Response expected = new ChangeDatabaseServerInstanceTypeV4Response();
        when(redbeamsChangeInstanceTypeService.changeInstanceType(CRN, "db.m5.xlarge")).thenReturn(expected);

        assertSame(expected, underTest.changeInstanceType(CRN, request));
    }

    @Test
    void testGetValidInstanceTypeOptions() {
        ValidDatabaseServerInstanceTypeOptionsV4Response expected = new ValidDatabaseServerInstanceTypeOptionsV4Response();
        when(redbeamsChangeInstanceTypeService.getValidInstanceTypeOptions(CRN)).thenReturn(expected);

        assertSame(expected, underTest.getValidInstanceTypeOptions(CRN));
        verify(redbeamsChangeInstanceTypeService).getValidInstanceTypeOptions(CRN);
    }
}
