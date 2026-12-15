package com.sequenceiq.cloudbreak.rotation.flow.rotation.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.common.exception.CloudbreakServiceException;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.cloudbreak.eventbus.EventBus;
import com.sequenceiq.cloudbreak.rotation.SecretType;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.event.ExecuteRollbackFinishedEvent;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.event.RollbackRotationTriggerEvent;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.event.RotationFailedEvent;
import com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowRotationOutcomeNotifier;
import com.sequenceiq.cloudbreak.rotation.service.SecretRotationOrchestrationService;

@ExtendWith(MockitoExtension.class)
public class RollbackRotationHandlerTest {

    private static final SecretType SECRET_TYPE = mock(SecretType.class);

    private static final String RESOURCE_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1";

    private ArgumentCaptor<Event> argumentCaptor;

    @Mock
    private SecretRotationOrchestrationService secretRotationOrchestrationService;

    @Mock
    private MaintenanceWindowRotationOutcomeNotifier maintenanceWindowRotationOutcomeNotifier;

    @InjectMocks
    private RollbackRotationHandler underTest;

    @BeforeEach
    public void setup() throws IllegalAccessException {
        argumentCaptor = ArgumentCaptor.forClass(Event.class);
        EventBus eventBus = mock(EventBus.class);
        doNothing().when(eventBus).notify(anyString(), argumentCaptor.capture());
        FieldUtils.writeField(underTest, "eventBus", eventBus, true);
    }

    @Test
    public void testHandler() {
        doNothing().when(secretRotationOrchestrationService).rollbackIfNeeded(any(), any(), any(), any(), any());

        underTest.accept(Event.wrap(getTriggerEvent()));

        assertEquals(ExecuteRollbackFinishedEvent.class, argumentCaptor.getValue().getData().getClass());
        verify(maintenanceWindowRotationOutcomeNotifier).rotationFailed(eq(RESOURCE_CRN), isNull(), eq("Secret rotation failed and was rolled back"));
    }

    @Test
    public void testHandlerFailure() {
        doThrow(new CloudbreakServiceException("anything")).when(secretRotationOrchestrationService).rollbackIfNeeded(any(), any(), any(), any(), any());

        underTest.accept(Event.wrap(getTriggerEvent()));

        assertEquals(RotationFailedEvent.class, argumentCaptor.getValue().getData().getClass());
        verifyNoInteractions(maintenanceWindowRotationOutcomeNotifier);
    }

    private static RollbackRotationTriggerEvent getTriggerEvent() {
        return new RollbackRotationTriggerEvent(null, null, RESOURCE_CRN, SECRET_TYPE, null, null, null);
    }

}
