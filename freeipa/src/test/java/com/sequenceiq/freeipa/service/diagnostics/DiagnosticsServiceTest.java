package com.sequenceiq.freeipa.service.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.cloudbreak.telemetry.DataBusEndpointProvider;
import com.sequenceiq.cloudbreak.telemetry.converter.DiagnosticsDataToParameterConverter;
import com.sequenceiq.common.api.telemetry.model.Telemetry;
import com.sequenceiq.common.model.diagnostics.DiagnosticParameters;
import com.sequenceiq.freeipa.api.v1.diagnostics.model.DiagnosticsCollectionRequest;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.flow.freeipa.diagnostics.event.DiagnosticsCollectionEvent;
import com.sequenceiq.freeipa.service.freeipa.flow.FreeIpaFlowManager;
import com.sequenceiq.freeipa.service.stack.StackService;

@ExtendWith(MockitoExtension.class)
class DiagnosticsServiceTest {

    private static final String ACCOUNT_ID = "accountId";

    private static final String USER_CRN = "crn:cdp:iam:us-west-1:accountId:user:userId";

    private static final String ENVIRONMENT_CRN = "crn:cdp:environments:us-west-1:accountId:environment:envId";

    private static final String RESOURCE_CRN = "crn:cdp:freeipa:us-west-1:accountId:freeipa:freeipaId";

    @InjectMocks
    private DiagnosticsService underTest;

    @Mock
    private StackService stackService;

    @Mock
    private FreeIpaFlowManager flowManager;

    @Mock
    private DiagnosticsCollectionValidator diagnosticsCollectionValidator;

    @Mock
    private DiagnosticsDataToParameterConverter diagnosticsDataToParameterConverter;

    @Mock
    private EntitlementService entitlementService;

    @Mock
    private DataBusEndpointProvider dataBusEndpointProvider;

    @Test
    void testStartDiagnosticsCollectionSetsResourceAndEnvironmentCrn() {
        Stack stack = new Stack();
        stack.setId(1L);
        stack.setAccountId(ACCOUNT_ID);
        stack.setResourceCrn(RESOURCE_CRN);
        stack.setEnvironmentCrn(ENVIRONMENT_CRN);
        stack.setTelemetry(new Telemetry());
        DiagnosticsCollectionRequest request = new DiagnosticsCollectionRequest();
        request.setEnvironmentCrn(ENVIRONMENT_CRN);
        when(stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(ENVIRONMENT_CRN, ACCOUNT_ID)).thenReturn(stack);
        when(dataBusEndpointProvider.getDataBusEndpoint(any(), anyBoolean())).thenReturn("dbusEndpoint");
        when(diagnosticsDataToParameterConverter.convert(eq(request), any(), anyString(), any(), eq(ACCOUNT_ID), any(), eq("dbusEndpoint")))
                .thenReturn(new DiagnosticParameters());

        underTest.startDiagnosticsCollection(request, ACCOUNT_ID, USER_CRN);

        ArgumentCaptor<DiagnosticsCollectionEvent> eventCaptor = ArgumentCaptor.forClass(DiagnosticsCollectionEvent.class);
        verify(flowManager).notify(eventCaptor.capture(), any(Event.Headers.class));
        DiagnosticParameters parameters = eventCaptor.getValue().getParameters();
        assertEquals(RESOURCE_CRN, parameters.getResourceCrn());
        assertEquals(ENVIRONMENT_CRN, parameters.getEnvironmentCrn());
        Map<String, Object> pillar = (Map<String, Object>) parameters.toMap().get(DiagnosticParameters.DEFAULT_ROOT);
        assertEquals(RESOURCE_CRN, pillar.get("resourceCrn"));
        assertEquals(ENVIRONMENT_CRN, pillar.get("environmentCrn"));
    }
}
