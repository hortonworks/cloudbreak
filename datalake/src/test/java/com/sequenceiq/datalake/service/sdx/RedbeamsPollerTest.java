package com.sequenceiq.datalake.service.sdx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.dyngr.exception.UserBreakException;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.flow.api.model.FlowType;
import com.sequenceiq.redbeams.api.endpoint.v1.RedBeamsFlowEndpoint;

@ExtendWith(MockitoExtension.class)
class RedbeamsPollerTest {

    private static final Long SDX_ID = 1L;

    private static final String POLLABLE_ID = "chain-1";

    @Mock
    private RedBeamsFlowEndpoint redbeamsFlowEndpoint;

    @Mock
    private DatalakePollingCancellationService datalakePollingCancellationService;

    @InjectMocks
    private RedbeamsPoller underTest;

    @Test
    void testPollFlowStateCancelled() {
        PollingConfig pollingConfig = new PollingConfig(100, TimeUnit.MILLISECONDS, 5, TimeUnit.SECONDS);
        when(datalakePollingCancellationService.isCancelled(SDX_ID)).thenReturn(true);
        when(datalakePollingCancellationService.cancelledMessage("Database backup", SDX_ID)).thenReturn("cancelled message");

        UserBreakException exception = assertThrows(UserBreakException.class,
                () -> underTest.pollFlowStateByFlowIdentifierUntilComplete("Database backup", new FlowIdentifier(FlowType.FLOW_CHAIN, POLLABLE_ID),
                        SDX_ID, pollingConfig));

        assertEquals("cancelled message Polled FLOW_CHAIN: chain-1.", exception.getMessage());
        verifyNoInteractions(redbeamsFlowEndpoint);
    }
}
