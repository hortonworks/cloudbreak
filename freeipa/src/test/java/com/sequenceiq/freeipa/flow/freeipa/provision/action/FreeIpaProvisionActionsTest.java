package com.sequenceiq.freeipa.flow.freeipa.provision.action;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.statemachine.action.Action;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.common.event.Payload;
import com.sequenceiq.cloudbreak.eventbus.ErrorHandlerAwareReactorEventFactory;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.cloudbreak.eventbus.EventBus;
import com.sequenceiq.cloudbreak.rotation.job.PeriodicRotationJobService;
import com.sequenceiq.flow.core.AbstractAction;
import com.sequenceiq.flow.core.AbstractActionTestSupport;
import com.sequenceiq.flow.core.FlowParameters;
import com.sequenceiq.flow.core.FlowRegister;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.flow.freeipa.provision.event.ProvisionTriggerEvent;
import com.sequenceiq.freeipa.flow.freeipa.provision.event.maintenancewindow.CreateMaintenanceScheduleRequest;
import com.sequenceiq.freeipa.flow.freeipa.provision.event.postinstall.PostInstallFreeIpaSuccess;
import com.sequenceiq.freeipa.flow.stack.StackContext;
import com.sequenceiq.freeipa.metrics.FreeIpaMetricService;
import com.sequenceiq.freeipa.service.stack.StackUpdater;
import com.sequenceiq.freeipa.sync.dynamicentitlement.DynamicEntitlementRefreshJobService;
import com.sequenceiq.freeipa.sync.provider.ProviderSyncJobService;

@ExtendWith(MockitoExtension.class)
class FreeIpaProvisionActionsTest {

    private static final Long STACK_ID = 1L;

    private static final String SCHEDULE_JSON = "{\"recurrenceKind\":\"WEEKLY\",\"dayOfWeek\":\"SUNDAY\"}";

    private static final String MAINTENANCE_WINDOW_SCHEDULE = "MAINTENANCE_WINDOW_SCHEDULE";

    @Mock
    private StackUpdater stackUpdater;

    @Mock
    private FreeIpaMetricService metricService;

    @Mock
    private DynamicEntitlementRefreshJobService dynamicEntitlementRefreshJobService;

    @Mock
    private ProviderSyncJobService providerSyncJobService;

    @Mock
    private PeriodicRotationJobService periodicRotationJobService;

    @InjectMocks
    private FreeIpaProvisionActions underTest;

    @Mock
    private EventBus eventBus;

    @Mock
    private ErrorHandlerAwareReactorEventFactory reactorEventFactory;

    @Mock
    private FlowRegister runningFlows;

    @Mock
    private FlowParameters flowParameters;

    @Mock
    private Stack stack;

    private Map<Object, Object> variables;

    private StackContext context;

    @BeforeEach
    void setUp() {
        variables = new HashMap<>();
        context = new StackContext(flowParameters, stack, null, null, null);
    }

    @Test
    void bootstrappingActionStashesScheduleFromTriggerIntoVariables() throws Exception {
        ProvisionTriggerEvent event = new ProvisionTriggerEvent("PROVISION_TRIGGER_EVENT", STACK_ID, null, SCHEDULE_JSON);
        stubReactor(event);

        execute(underTest.bootstrappingMachinesAction(), event);

        assertThat(variables).containsEntry(MAINTENANCE_WINDOW_SCHEDULE, SCHEDULE_JSON);
    }

    @Test
    void bootstrappingActionSetsNoVariableWhenTriggerHasNoSchedule() throws Exception {
        ProvisionTriggerEvent event = new ProvisionTriggerEvent("PROVISION_TRIGGER_EVENT", STACK_ID, null, null);
        stubReactor(event);

        execute(underTest.bootstrappingMachinesAction(), event);

        assertThat(variables).doesNotContainKey(MAINTENANCE_WINDOW_SCHEDULE);
    }

    @Test
    void createMaintenanceScheduleActionForwardsStashedScheduleJson() throws Exception {
        when(stack.getId()).thenReturn(STACK_ID);
        variables.put(MAINTENANCE_WINDOW_SCHEDULE, SCHEDULE_JSON);
        PostInstallFreeIpaSuccess event = new PostInstallFreeIpaSuccess(STACK_ID);
        stubReactor(event);

        execute(underTest.createMaintenanceSchedule(), event);

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);
        verify(reactorEventFactory).createEvent(any(), payloadCaptor.capture());
        assertInstanceOf(CreateMaintenanceScheduleRequest.class, payloadCaptor.getValue());
        CreateMaintenanceScheduleRequest sent = (CreateMaintenanceScheduleRequest) payloadCaptor.getValue();
        assertThat(sent.getMaintenanceWindowSchedule()).isEqualTo(SCHEDULE_JSON);
        assertThat(sent.getResourceId()).isEqualTo(STACK_ID);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void execute(Action<?, ?> action, Payload event) throws Exception {
        ReflectionTestUtils.setField(action, null, runningFlows, FlowRegister.class);
        ReflectionTestUtils.setField(action, null, eventBus, EventBus.class);
        ReflectionTestUtils.setField(action, null, reactorEventFactory, ErrorHandlerAwareReactorEventFactory.class);
        new AbstractActionTestSupport((AbstractAction) action).doExecute(context, event, variables);
    }

    private void stubReactor(Object event) {
        doReturn(new Event<>(new Event.Headers(new HashMap<>()), event)).when(reactorEventFactory).createEvent(any(), any());
    }
}
