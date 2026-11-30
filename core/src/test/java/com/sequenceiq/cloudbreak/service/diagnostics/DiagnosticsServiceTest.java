package com.sequenceiq.cloudbreak.service.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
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

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.StackType;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.controller.validation.diagnostics.DiagnosticsCollectionValidator;
import com.sequenceiq.cloudbreak.core.flow2.diagnostics.event.DiagnosticsCollectionEvent;
import com.sequenceiq.cloudbreak.core.flow2.service.ReactorNotifier;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.cloudbreak.service.ComponentConfigProviderService;
import com.sequenceiq.cloudbreak.service.stack.StackService;
import com.sequenceiq.cloudbreak.telemetry.DataBusEndpointProvider;
import com.sequenceiq.cloudbreak.telemetry.converter.DiagnosticsDataToParameterConverter;
import com.sequenceiq.cloudbreak.workspace.model.Tenant;
import com.sequenceiq.cloudbreak.workspace.model.Workspace;
import com.sequenceiq.common.api.diagnostics.BaseDiagnosticsCollectionRequest;
import com.sequenceiq.common.api.telemetry.model.Telemetry;
import com.sequenceiq.common.model.diagnostics.DiagnosticParameters;

@ExtendWith(MockitoExtension.class)
class DiagnosticsServiceTest {

    private static final Long STACK_ID = 1L;

    private static final String USER_CRN = "crn:cdp:iam:us-west-1:accountId:user:userId";

    private static final String ENVIRONMENT_CRN = "crn:cdp:environments:us-west-1:accountId:environment:envId";

    private static final String RESOURCE_CRN = "crn:cdp:datalake:us-west-1:accountId:datalake:datalakeId";

    @InjectMocks
    private DiagnosticsService underTest;

    @Mock
    private StackService stackService;

    @Mock
    private ReactorNotifier reactorNotifier;

    @Mock
    private DiagnosticsDataToParameterConverter diagnosticsDataToParameterConverter;

    @Mock
    private ComponentConfigProviderService componentConfigProviderService;

    @Mock
    private DiagnosticsCollectionValidator diagnosticsCollectionValidator;

    @Mock
    private EntitlementService entitlementService;

    @Mock
    private DataBusEndpointProvider dataBusEndpointProvider;

    @Test
    void testStartDiagnosticsCollectionSetsResourceAndEnvironmentCrn() {
        Stack stack = new Stack();
        stack.setId(STACK_ID);
        stack.setResourceCrn(RESOURCE_CRN);
        stack.setEnvironmentCrn(ENVIRONMENT_CRN);
        stack.setType(StackType.DATALAKE);
        Workspace workspace = new Workspace();
        workspace.setTenant(new Tenant());
        stack.setWorkspace(workspace);
        BaseDiagnosticsCollectionRequest request = new BaseDiagnosticsCollectionRequest();
        Telemetry telemetry = new Telemetry();
        when(stackService.getByCrn(RESOURCE_CRN)).thenReturn(stack);
        when(componentConfigProviderService.getTelemetry(STACK_ID)).thenReturn(telemetry);
        when(dataBusEndpointProvider.getDataBusEndpoint(any(), anyBoolean())).thenReturn("dbusEndpoint");
        when(diagnosticsDataToParameterConverter.convert(eq(request), eq(telemetry), eq("DATALAKE"), any(), eq("accountId"), any(), eq("dbusEndpoint")))
                .thenReturn(new DiagnosticParameters());

        underTest.startDiagnosticsCollection(request, RESOURCE_CRN, USER_CRN, "uuid");

        ArgumentCaptor<DiagnosticsCollectionEvent> eventCaptor = ArgumentCaptor.forClass(DiagnosticsCollectionEvent.class);
        verify(reactorNotifier).notify(eventCaptor.capture(), any(Event.Headers.class));
        DiagnosticParameters parameters = eventCaptor.getValue().getParameters();
        assertEquals(RESOURCE_CRN, parameters.getResourceCrn());
        assertEquals(ENVIRONMENT_CRN, parameters.getEnvironmentCrn());
        Map<String, Object> pillar = (Map<String, Object>) parameters.toMap().get(DiagnosticParameters.DEFAULT_ROOT);
        assertEquals(RESOURCE_CRN, pillar.get("resourceCrn"));
        assertEquals(ENVIRONMENT_CRN, pillar.get("environmentCrn"));
    }
}
