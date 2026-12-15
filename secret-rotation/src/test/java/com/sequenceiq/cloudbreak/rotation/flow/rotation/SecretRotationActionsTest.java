package com.sequenceiq.cloudbreak.rotation.flow.rotation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.statemachine.action.Action;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.eventbus.ErrorHandlerAwareReactorEventFactory;
import com.sequenceiq.cloudbreak.eventbus.EventBus;
import com.sequenceiq.cloudbreak.rotation.RotationFlowExecutionType;
import com.sequenceiq.cloudbreak.rotation.SecretType;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.config.SecretRotationState;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.config.SecretRotationStateSelectors;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.event.RotationFailedEvent;
import com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowRotationOutcomeNotifier;
import com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowSecretRotationSupport;
import com.sequenceiq.cloudbreak.rotation.service.status.SecretRotationStatusService;
import com.sequenceiq.cloudbreak.rotation.service.usage.SecretRotationUsageService;
import com.sequenceiq.flow.core.AbstractAction;
import com.sequenceiq.flow.core.AbstractActionTestSupport;
import com.sequenceiq.flow.core.FlowParameters;
import com.sequenceiq.flow.core.FlowRegister;

@ExtendWith(MockitoExtension.class)
class SecretRotationActionsTest {

    private static final String RESOURCE_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1";

    private static final Map<String, String> MAINTENANCE_RUN_PROPERTIES =
            MaintenanceWindowSecretRotationSupport.maintenanceWindowAdditionalProperties(11L, 22L, 2);

    private final SecretType secretType = mock(SecretType.class);

    @Mock
    private SecretRotationStatusService secretRotationStatusService;

    @Mock
    private SecretRotationUsageService secretRotationUsageService;

    @Mock
    private MaintenanceWindowRotationOutcomeNotifier maintenanceWindowRotationOutcomeNotifier;

    @Mock
    private FlowRegister runningFlows;

    @Mock
    private EventBus eventBus;

    @Mock
    private ErrorHandlerAwareReactorEventFactory reactorEventFactory;

    @Mock
    private FlowParameters flowParameters;

    @InjectMocks
    private SecretRotationActions underTest;

    @Test
    void failureActionReportsFailedRotationWithFailedStepAndCause() throws Exception {
        RotationFailedEvent payload = failedEvent(RotationFlowExecutionType.ROTATE, new IllegalStateException("salt unreachable"));

        executeFailureAction(payload);

        verify(secretRotationStatusService).rotationFailed(RESOURCE_CRN, secretType, "salt unreachable");
        verify(maintenanceWindowRotationOutcomeNotifier).rotationFailed(RESOURCE_CRN, MAINTENANCE_RUN_PROPERTIES,
                "Secret rotation failed at ROTATE: salt unreachable");
    }

    @Test
    void failureActionReportsFailedPreValidation() throws Exception {
        RotationFailedEvent payload = failedEvent(RotationFlowExecutionType.PREVALIDATE, new IllegalStateException("not available"));

        executeFailureAction(payload);

        verify(secretRotationStatusService).preVaildationFailed(RESOURCE_CRN, secretType, "not available");
        verify(maintenanceWindowRotationOutcomeNotifier).rotationFailed(RESOURCE_CRN, MAINTENANCE_RUN_PROPERTIES,
                "Secret rotation failed at PREVALIDATE: not available");
    }

    private RotationFailedEvent failedEvent(RotationFlowExecutionType failedAt, Exception exception) {
        return new RotationFailedEvent("selector", 1L, RESOURCE_CRN, secretType, null, MAINTENANCE_RUN_PROPERTIES, exception, failedAt);
    }

    private void executeFailureAction(RotationFailedEvent payload) throws Exception {
        doCallRealMethod().when(reactorEventFactory).createEvent(any(), any());
        AbstractAction<SecretRotationState, SecretRotationStateSelectors, RotationFlowContext, RotationFailedEvent> action =
                (AbstractAction<SecretRotationState, SecretRotationStateSelectors, RotationFlowContext, RotationFailedEvent>)
                        underTest.rotationFailureAction();
        initActionPrivateFields(action);
        RotationFlowContext context = RotationFlowContext.fromPayload(flowParameters, payload);

        new AbstractActionTestSupport<>(action).doExecute(context, payload, new HashMap<>());
    }

    private void initActionPrivateFields(Action<?, ?> action) {
        ReflectionTestUtils.setField(action, null, runningFlows, FlowRegister.class);
        ReflectionTestUtils.setField(action, null, eventBus, EventBus.class);
        ReflectionTestUtils.setField(action, null, reactorEventFactory, ErrorHandlerAwareReactorEventFactory.class);
    }
}
