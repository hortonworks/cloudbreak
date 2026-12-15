package com.sequenceiq.cloudbreak.rotation.flow.rotation.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.cloudbreak.eventbus.EventBus;
import com.sequenceiq.cloudbreak.rotation.common.SecretRotationException;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.event.PreValidateRotationFinishedEvent;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.event.PreValidateRotationSuppressedSuccessEvent;
import com.sequenceiq.cloudbreak.rotation.flow.rotation.event.PreValidateRotationTriggerEvent;
import com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowRotationOutcomeNotifier;
import com.sequenceiq.cloudbreak.rotation.service.SecretRotationOrchestrationService;

@ExtendWith(MockitoExtension.class)
public class PreValidateRotationHandlerTest {

    private static final String RESOURCE_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1";

    private ArgumentCaptor<Event> argumentCaptor;

    @Mock
    private SecretRotationOrchestrationService secretRotationOrchestrationService;

    @Mock
    private MaintenanceWindowRotationOutcomeNotifier maintenanceWindowRotationOutcomeNotifier;

    @InjectMocks
    private PreValidateRotationHandler underTest;

    @BeforeEach
    public void setup() throws IllegalAccessException {
        argumentCaptor = ArgumentCaptor.forClass(Event.class);
        EventBus eventBus = mock(EventBus.class);
        doNothing().when(eventBus).notify(anyString(), argumentCaptor.capture());
        FieldUtils.writeField(underTest, "eventBus", eventBus, true);
    }

    @Test
    public void testHandler() {
        when(secretRotationOrchestrationService.preValidateIfNeeded(any(), any(), any(), any())).thenReturn(Optional.empty());

        underTest.accept(Event.wrap(getTriggerEvent()));

        assertEquals(PreValidateRotationFinishedEvent.class, argumentCaptor.getValue().getData().getClass());
        verifyNoInteractions(maintenanceWindowRotationOutcomeNotifier);
    }

    @Test
    public void testHandlerPreValidateFailureClosesFlowSuccessfully() {
        when(secretRotationOrchestrationService.preValidateIfNeeded(any(), any(), any(), any()))
                .thenReturn(Optional.of(new SecretRotationException("CM is not reachable")));

        underTest.accept(Event.wrap(getTriggerEvent()));

        assertEquals(PreValidateRotationSuppressedSuccessEvent.class, argumentCaptor.getValue().getData().getClass());
        verify(maintenanceWindowRotationOutcomeNotifier).rotationFailed(eq(RESOURCE_CRN), isNull(),
                eq("Secret rotation pre-validation failed, nothing was rotated: CM is not reachable"));
    }

    private static PreValidateRotationTriggerEvent getTriggerEvent() {
        return new PreValidateRotationTriggerEvent(null, null, RESOURCE_CRN, null, null, null);
    }

}
