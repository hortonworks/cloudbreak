package com.sequenceiq.datalake.flow.dr.backup;

import static com.sequenceiq.cloudbreak.datalakedr.model.DatalakeOperationStatus.NO_FAILURES;
import static com.sequenceiq.datalake.flow.dr.backup.DatalakeBackupEvent.DATALAKE_BACKUP_FAILED_EVENT;
import static com.sequenceiq.datalake.flow.dr.backup.DatalakeBackupEvent.DATALAKE_BACKUP_FAILURE_HANDLED_EVENT;
import static com.sequenceiq.datalake.flow.dr.backup.DatalakeBackupEvent.DATALAKE_TRIGGER_BACKUP_EVENT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.statemachine.action.Action;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.datalakedr.DatalakeDrSkipOptions;
import com.sequenceiq.cloudbreak.datalakedr.model.DatalakeBackupStatusResponse;
import com.sequenceiq.cloudbreak.datalakedr.model.DatalakeOperationStatus;
import com.sequenceiq.cloudbreak.event.ResourceEvent;
import com.sequenceiq.cloudbreak.eventbus.ErrorHandlerAwareReactorEventFactory;
import com.sequenceiq.cloudbreak.eventbus.EventBus;
import com.sequenceiq.datalake.entity.DatalakeStatusEnum;
import com.sequenceiq.datalake.flow.SdxContext;
import com.sequenceiq.datalake.flow.dr.backup.event.DatalakeBackupFailedEvent;
import com.sequenceiq.datalake.flow.dr.backup.event.DatalakeDatabaseBackupStartEvent;
import com.sequenceiq.datalake.flow.dr.backup.event.DatalakeTriggerBackupEvent;
import com.sequenceiq.datalake.metric.SdxMetricService;
import com.sequenceiq.datalake.service.sdx.dr.SdxBackupRestoreService;
import com.sequenceiq.datalake.service.sdx.status.SdxStatusService;
import com.sequenceiq.flow.core.AbstractAction;
import com.sequenceiq.flow.core.AbstractActionTestSupport;
import com.sequenceiq.flow.core.FlowParameters;
import com.sequenceiq.flow.core.FlowRegister;

@ExtendWith(MockitoExtension.class)
class DatalakeBackupActionsTest {

    private static final Long SDX_ID = 1L;

    private static final String FLOW_ID = "flow_id";

    private static final String USER_CRN = "crn:cdp:iam:us-west-1:1234:user:1";

    private static final String BACKUP_LOCATION = "s3://cloudbreak-bucket/backup-location";

    private static final String BACKUP_NAME = "backup_name";

    private static final String BACKUP_ID = "backup_id";

    private static final String NO_CONNECTOR_REASON = "The thunderhead-datalakedr service connector is not configured. Cannot get status.";

    private static final DatalakeDrSkipOptions SKIP_OPTIONS = new DatalakeDrSkipOptions(false, false, false, false);

    @InjectMocks
    private final DatalakeBackupActions underTest = new DatalakeBackupActions();

    @Mock
    private SdxBackupRestoreService sdxBackupRestoreService;

    @Mock
    private SdxStatusService sdxStatusService;

    @Mock
    private SdxMetricService metricService;

    @Mock
    private FlowRegister runningFlows;

    @Mock
    private EventBus eventBus;

    @Mock
    private ErrorHandlerAwareReactorEventFactory reactorEventFactory;

    @ParameterizedTest
    @EnumSource(value = DatalakeOperationStatus.State.class, names = {"FAILED", "VALIDATION_FAILED"})
    void testTriggerBackupSendsBackupFailedEventWithReasonWhenBackupCouldNotStart(DatalakeOperationStatus.State state) throws Exception {
        mockTriggerBackupResponse(state, NO_CONNECTOR_REASON);

        executeTriggerBackup(triggerBackupEvent(DatalakeBackupFailureReason.USER_TRIGGERED), new HashMap<>());

        DatalakeBackupFailedEvent failedEvent = assertInstanceOf(DatalakeBackupFailedEvent.class, captureSentPayload());
        assertEquals(SDX_ID, failedEvent.getResourceId());
        assertEquals(USER_CRN, failedEvent.getUserId());
        assertEquals(NO_CONNECTOR_REASON, failedEvent.getException().getMessage());
        verify(eventBus).notify(eq(DATALAKE_BACKUP_FAILED_EVENT.event()), any());
    }

    @Test
    void testTriggerBackupSendsBackupFailedEventWithDefaultReasonWhenDrGivesNoReason() throws Exception {
        mockTriggerBackupResponse(DatalakeOperationStatus.State.FAILED, null);

        executeTriggerBackup(triggerBackupEvent(DatalakeBackupFailureReason.USER_TRIGGERED), new HashMap<>());

        DatalakeBackupFailedEvent failedEvent = assertInstanceOf(DatalakeBackupFailedEvent.class, captureSentPayload());
        assertEquals(NO_FAILURES, failedEvent.getException().getMessage());
    }

    @Test
    void testTriggerBackupSendsDatabaseBackupStartEventWhenBackupStarted() throws Exception {
        mockTriggerBackupResponse(DatalakeOperationStatus.State.STARTED, null);

        executeTriggerBackup(triggerBackupEvent(DatalakeBackupFailureReason.USER_TRIGGERED), new HashMap<>());

        DatalakeDatabaseBackupStartEvent startEvent = assertInstanceOf(DatalakeDatabaseBackupStartEvent.class, captureSentPayload());
        assertEquals(SDX_ID, startEvent.getResourceId());
        assertEquals(BACKUP_ID, startEvent.getBackupRequest().getBackupId());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "USER_TRIGGERED    | Backup failed, returning Data Lake to running state.",
            "BACKUP_ON_RESIZE  | Backup failed, returning Data Lake to running state.",
            "BACKUP_ON_UPGRADE | Upgrade not started, Data Lake backup failed."
    })
    void testBackupFailedStateShowsReasonWhenBackupCouldNotStart(DatalakeBackupFailureReason reason, String expectedPrefix) throws Exception {
        mockTriggerBackupResponse(DatalakeOperationStatus.State.FAILED, NO_CONNECTOR_REASON);
        Map<Object, Object> variables = new HashMap<>();
        executeTriggerBackup(triggerBackupEvent(reason), variables);
        DatalakeBackupFailedEvent failedEvent = assertInstanceOf(DatalakeBackupFailedEvent.class, captureSentPayload());

        AbstractAction failedAction = (AbstractAction) underTest.backupFailed();
        initActionPrivateFields(failedAction);
        new AbstractActionTestSupport(failedAction).doExecute(SdxContext.from(new FlowParameters(FLOW_ID, USER_CRN), failedEvent), failedEvent, variables);

        String expectedStatusReason = expectedPrefix + " Failure message: " + NO_CONNECTOR_REASON;
        verify(sdxStatusService).setStatusForDatalakeAndNotify(DatalakeStatusEnum.RUNNING, ResourceEvent.DATALAKE_BACKUP_FAILED,
                Set.of(expectedStatusReason), expectedStatusReason, SDX_ID);
        verify(eventBus).notify(eq(DATALAKE_BACKUP_FAILURE_HANDLED_EVENT.event()), any());
    }

    private void mockTriggerBackupResponse(DatalakeOperationStatus.State state, String failureReason) {
        when(sdxBackupRestoreService.triggerDatalakeBackup(SDX_ID, BACKUP_LOCATION, BACKUP_NAME, USER_CRN, SKIP_OPTIONS))
                .thenReturn(new DatalakeBackupStatusResponse(BACKUP_ID, state, List.of(), "", failureReason, ""));
    }

    private DatalakeTriggerBackupEvent triggerBackupEvent(DatalakeBackupFailureReason reason) {
        return new DatalakeTriggerBackupEvent(DATALAKE_TRIGGER_BACKUP_EVENT.event(), SDX_ID, USER_CRN, BACKUP_LOCATION, BACKUP_NAME, SKIP_OPTIONS,
                reason, List.of(), 0);
    }

    private void executeTriggerBackup(DatalakeTriggerBackupEvent event, Map<Object, Object> variables) throws Exception {
        AbstractAction action = (AbstractAction) underTest.triggerDatalakeBackup();
        initActionPrivateFields(action);
        AbstractActionTestSupport testSupport = new AbstractActionTestSupport(action);
        testSupport.prepareExecution(event, variables);
        testSupport.doExecute(SdxContext.from(new FlowParameters(FLOW_ID, USER_CRN), event), event, variables);
    }

    private Object captureSentPayload() {
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(reactorEventFactory).createEvent(any(), captor.capture());
        return captor.getValue();
    }

    private void initActionPrivateFields(Action<?, ?> action) {
        ReflectionTestUtils.setField(action, null, runningFlows, FlowRegister.class);
        ReflectionTestUtils.setField(action, null, eventBus, EventBus.class);
        ReflectionTestUtils.setField(action, null, reactorEventFactory, ErrorHandlerAwareReactorEventFactory.class);
    }
}
