package com.sequenceiq.cloudbreak.core.flow2.cluster.rds.upgrade;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.common.database.TargetMajorVersion;
import com.sequenceiq.cloudbreak.core.flow2.externaldatabase.ExternalDatabaseService;
import com.sequenceiq.cloudbreak.domain.stack.Database;
import com.sequenceiq.cloudbreak.eventbus.ErrorHandlerAwareReactorEventFactory;
import com.sequenceiq.cloudbreak.eventbus.EventBus;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.AbstractUpgradeRdsEvent;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsDataBackupRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsDataBackupResult;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsDataRestoreRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsDataRestoreResult;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsGetLatestCertsRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsGetLatestCertsResult;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsInstallPostgresPackagesResult;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsMigrateAttachedDatahubsRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsMigrateAttachedDatahubsResponse;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsMigrateDatabaseSettingsRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsMigrateDatabaseSettingsResponse;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsMigrateServicesDBSettingsRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsMigrateServicesDBSettingsResponse;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsStartCMRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsStartCMResult;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsStartCMServicesRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsStopServicesRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsStopServicesResult;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsTriggerRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsUpdateLatestCertsRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsUpdateLatestCertsResult;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsUpgradeDatabaseServerRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.UpgradeRdsUpgradeDatabaseServerResult;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.WaitForDatabaseServerUpgradeRequest;
import com.sequenceiq.cloudbreak.reactor.api.event.cluster.upgrade.rds.WaitForDatabaseServerUpgradeResult;
import com.sequenceiq.cloudbreak.view.ClusterView;
import com.sequenceiq.cloudbreak.view.StackView;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.flow.api.model.FlowType;
import com.sequenceiq.flow.core.AbstractAction;
import com.sequenceiq.flow.core.AbstractActionTestSupport;
import com.sequenceiq.flow.core.FlowParameters;
import com.sequenceiq.flow.core.FlowRegister;

@ExtendWith(MockitoExtension.class)
class UpgradeRdsActionsTest {

    private static final Long STACK_ID = 1L;

    private static final String FLOW_ID = "flow_id_1";

    @Mock
    private UpgradeRdsService upgradeRdsService;

    @Mock
    private FlowRegister runningFlows;

    @Mock
    private EventBus eventBus;

    @Mock
    private ErrorHandlerAwareReactorEventFactory reactorEventFactory;

    @Mock
    private ExternalDatabaseService externalDatabaseService;

    @InjectMocks
    private UpgradeRdsActions upgradeRdsActions;

    @Test
    public void testShouldAddBackupLocationIfNotNull() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.stopServicesAndCm();
        UpgradeRdsTriggerRequest triggerEvent =
                new UpgradeRdsTriggerRequest(UpgradeRdsEvent.UPGRADE_RDS_EVENT.event(), STACK_ID, TargetMajorVersion.VERSION_11, "aLocation",
                        "anInstanceProfile", false);
        Map<Object, Object> variables = mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true);

        verify(upgradeRdsService).stopServicesState(STACK_ID);
        assertEquals("aLocation", variables.get("cloud_storage_backup_location"));
        verifyBackupRestoreAction(UpgradeRdsStopServicesRequest.class);
    }

    @Test
    public void testShouldNotAddBackupLocationIfItIsNull() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.stopServicesAndCm();
        UpgradeRdsTriggerRequest triggerEvent =
                new UpgradeRdsTriggerRequest(UpgradeRdsEvent.UPGRADE_RDS_EVENT.event(), STACK_ID, TargetMajorVersion.VERSION_11, null, null, false);
        Map<Object, Object> variables = mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true);

        verify(upgradeRdsService).stopServicesState(STACK_ID);
        assertNull(variables.get("cloud_storage_backup_location"));
        assertEquals(false, variables.get("forced"));
        verifyBackupRestoreAction(UpgradeRdsStopServicesRequest.class);
    }

    @Test
    public void testShouldStoreForcedFlag() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.stopServicesAndCm();
        UpgradeRdsTriggerRequest triggerEvent =
                new UpgradeRdsTriggerRequest(UpgradeRdsEvent.UPGRADE_RDS_EVENT.event(), STACK_ID, TargetMajorVersion.VERSION_11, null, null, true);
        Map<Object, Object> variables = mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true);

        assertEquals(true, variables.get("forced"));
    }

    @Test
    public void testShouldBackupDataFromRds() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.backupDataFromRds();
        UpgradeRdsStopServicesResult triggerEvent = new UpgradeRdsStopServicesResult(STACK_ID, TargetMajorVersion.VERSION_11);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true);

        verify(upgradeRdsService).backupRdsState(STACK_ID);
        verifyBackupRestoreAction(UpgradeRdsDataBackupRequest.class);
    }

    @Test
    public void testShouldNotBackupDataFromRds() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.backupDataFromRds();
        UpgradeRdsStopServicesResult triggerEvent = new UpgradeRdsStopServicesResult(STACK_ID, TargetMajorVersion.VERSION_11);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, false, true, true);

        verify(upgradeRdsService, never()).backupRdsState(STACK_ID);
        verifyBackupRestoreAction(UpgradeRdsDataBackupResult.class);
    }

    @Test
    public void testShouldStopServicesAlways() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.stopServicesAndCm();
        UpgradeRdsTriggerRequest triggerEvent = new UpgradeRdsTriggerRequest(UpgradeRdsEvent.UPGRADE_RDS_EVENT.event(), STACK_ID,
                TargetMajorVersion.VERSION_11, "aLocation", "anInstanceProfile", false);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true);

        verify(upgradeRdsService, times(1)).stopServicesState(STACK_ID);
    }

    @Test
    public void testShouldUpgradeDatabaseServer() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.upgradeDatabaseServer();
        UpgradeRdsDataBackupResult triggerEvent = new UpgradeRdsDataBackupResult(STACK_ID, TargetMajorVersion.VERSION_11);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true);

        verify(upgradeRdsService, times(1)).upgradeRdsState(STACK_ID);
        UpgradeRdsUpgradeDatabaseServerRequest actualEvent =
                (UpgradeRdsUpgradeDatabaseServerRequest) verifyBackupRestoreAction(UpgradeRdsUpgradeDatabaseServerRequest.class);
        assertFalse(actualEvent.isForced());
    }

    @Test
    public void testShouldUpgradeDatabaseServerWithForcedFlagFromVariables() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.upgradeDatabaseServer();
        UpgradeRdsDataBackupResult triggerEvent = new UpgradeRdsDataBackupResult(STACK_ID, TargetMajorVersion.VERSION_11);
        Map<Object, Object> variables = new HashMap<>();
        variables.put("forced", true);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true, false, variables);

        UpgradeRdsUpgradeDatabaseServerRequest actualEvent =
                (UpgradeRdsUpgradeDatabaseServerRequest) verifyBackupRestoreAction(UpgradeRdsUpgradeDatabaseServerRequest.class);
        assertTrue(actualEvent.isForced());
    }

    @Test
    public void testShouldWaitForDatabaseServerUpgrade() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.waitForDatabaseServerUpgrade();
        FlowIdentifier flowIdentifier = new FlowIdentifier(FlowType.FLOW, "flowid");
        UpgradeRdsUpgradeDatabaseServerResult triggerEvent = new UpgradeRdsUpgradeDatabaseServerResult(STACK_ID, TargetMajorVersion.VERSION_11, flowIdentifier);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true);

        WaitForDatabaseServerUpgradeRequest actualEvent =
                (WaitForDatabaseServerUpgradeRequest) verifyBackupRestoreAction(WaitForDatabaseServerUpgradeRequest.class);
        assertEquals(flowIdentifier, actualEvent.getFlowIdentifier());
    }

    @Test
    public void testShouldNotWaitForDatabaseServerUpgrade() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.waitForDatabaseServerUpgrade();
        UpgradeRdsUpgradeDatabaseServerResult triggerEvent = new UpgradeRdsUpgradeDatabaseServerResult(STACK_ID, TargetMajorVersion.VERSION_11, null);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, false);

        verify(upgradeRdsService, never()).migrateDatabaseSettingsState(STACK_ID);
        WaitForDatabaseServerUpgradeResult actualEvent =
                (WaitForDatabaseServerUpgradeResult) verifyBackupRestoreAction(WaitForDatabaseServerUpgradeResult.class);
        assertNull(actualEvent.getFlowIdentifier());
    }

    @Test
    public void testShouldGetLatestCertsWhenSslEnabled() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.getLatestCerts();
        WaitForDatabaseServerUpgradeResult triggerEvent = new WaitForDatabaseServerUpgradeResult(STACK_ID, TargetMajorVersion.VERSION_11, null);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true, true);

        verify(upgradeRdsService).getLatestCertsState(STACK_ID);
        verifyBackupRestoreAction(UpgradeRdsGetLatestCertsRequest.class);
    }

    @Test
    public void testShouldNotGetLatestCertsWhenSslDisabled() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.getLatestCerts();
        WaitForDatabaseServerUpgradeResult triggerEvent = new WaitForDatabaseServerUpgradeResult(STACK_ID, TargetMajorVersion.VERSION_11, null);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true, false);

        verify(upgradeRdsService, never()).getLatestCertsState(STACK_ID);
        verifyBackupRestoreAction(UpgradeRdsGetLatestCertsResult.class);
    }

    @Test
    public void testShouldUpdateLatestCertsWhenSslEnabled() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.updateLatestCerts();
        UpgradeRdsGetLatestCertsResult triggerEvent = new UpgradeRdsGetLatestCertsResult(STACK_ID, TargetMajorVersion.VERSION_11);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true, true);

        verify(upgradeRdsService).updateLatestCertsState(STACK_ID);
        verifyBackupRestoreAction(UpgradeRdsUpdateLatestCertsRequest.class);
    }

    @Test
    public void testShouldNotUpdateLatestCertsWhenSslDisabled() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.updateLatestCerts();
        UpgradeRdsGetLatestCertsResult triggerEvent = new UpgradeRdsGetLatestCertsResult(STACK_ID, TargetMajorVersion.VERSION_11);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true, false);

        verify(upgradeRdsService, never()).updateLatestCertsState(STACK_ID);
        verifyBackupRestoreAction(UpgradeRdsUpdateLatestCertsResult.class);
    }

    @Test
    public void testShouldMigrateDatabaseSettings() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.migrateDatabaseSettings();
        UpgradeRdsUpdateLatestCertsResult triggerEvent = new UpgradeRdsUpdateLatestCertsResult(STACK_ID, TargetMajorVersion.VERSION_11);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true);

        verify(upgradeRdsService).migrateDatabaseSettingsState(STACK_ID);
        verifyBackupRestoreAction(UpgradeRdsMigrateDatabaseSettingsRequest.class);
    }

    @Test
    public void testShouldNotMigrateDatabaseSettings() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.migrateDatabaseSettings();
        UpgradeRdsUpdateLatestCertsResult triggerEvent = new UpgradeRdsUpdateLatestCertsResult(STACK_ID, TargetMajorVersion.VERSION_11);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, false);

        verify(upgradeRdsService, never()).migrateDatabaseSettingsState(STACK_ID);
        verifyBackupRestoreAction(UpgradeRdsMigrateDatabaseSettingsResponse.class);
    }

    @Test
    public void testShouldRestoreDataFromRds() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.restoreDataToRds();
        UpgradeRdsMigrateDatabaseSettingsResponse triggerEvent = new UpgradeRdsMigrateDatabaseSettingsResponse(STACK_ID, TargetMajorVersion.VERSION_11);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true);

        verify(upgradeRdsService).restoreRdsState(STACK_ID);
        verifyBackupRestoreAction(UpgradeRdsDataRestoreRequest.class);
    }

    @Test
    public void testShouldNotRestoreDataFromRds() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.restoreDataToRds();
        UpgradeRdsMigrateDatabaseSettingsResponse triggerEvent = new UpgradeRdsMigrateDatabaseSettingsResponse(STACK_ID, TargetMajorVersion.VERSION_11);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, false, true, true);

        verify(upgradeRdsService, never()).restoreRdsState(STACK_ID);
        verifyBackupRestoreAction(UpgradeRdsDataRestoreResult.class);
    }

    @Test
    public void testRestartClusterManager() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.restartClusterManager();
        UpgradeRdsDataRestoreResult triggerEvent = new UpgradeRdsDataRestoreResult(STACK_ID, TargetMajorVersion.VERSION_11);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true);

        verify(upgradeRdsService).startClusterManagerState(STACK_ID);
        verifyBackupRestoreAction(UpgradeRdsStartCMRequest.class);
    }

    @Test
    public void testShouldMigrateServicesDatabaseSettings() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.migrateServicesDatabaseSettings();
        UpgradeRdsStartCMResult triggerEvent = new UpgradeRdsStartCMResult(STACK_ID, TargetMajorVersion.VERSION_11);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true);

        verify(upgradeRdsService).migrateServicesDatabaseSettingsState(STACK_ID);
        verifyBackupRestoreAction(UpgradeRdsMigrateServicesDBSettingsRequest.class);
    }

    @Test
    public void testShouldNotMigrateServicesDatabaseSettings() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.migrateServicesDatabaseSettings();
        UpgradeRdsStartCMResult triggerEvent = new UpgradeRdsStartCMResult(STACK_ID, TargetMajorVersion.VERSION_11);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, false);

        verify(upgradeRdsService, never()).migrateServicesDatabaseSettingsState(STACK_ID);
        verifyBackupRestoreAction(UpgradeRdsMigrateServicesDBSettingsResponse.class);
    }

    @Test
    public void testShouldMigrateAttachedDatahubs() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.migrateAttachedDatahubs();
        UpgradeRdsInstallPostgresPackagesResult triggerEvent = new UpgradeRdsInstallPostgresPackagesResult(STACK_ID, TargetMajorVersion.VERSION_11);
        when(upgradeRdsService.shouldMigrateAttachedDatahubs(any())).thenReturn(true);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true);
        verify(upgradeRdsService).migrateAttachedDatahubs(STACK_ID);
        verifyBackupRestoreAction(UpgradeRdsMigrateAttachedDatahubsRequest.class);
    }

    @Test
    public void testShouldNotMigrateAttachedDatahubs() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.migrateAttachedDatahubs();
        UpgradeRdsInstallPostgresPackagesResult triggerEvent = new UpgradeRdsInstallPostgresPackagesResult(STACK_ID, TargetMajorVersion.VERSION_11);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, false);

        verify(upgradeRdsService, never()).migrateAttachedDatahubs(STACK_ID);
        verifyBackupRestoreAction(UpgradeRdsMigrateAttachedDatahubsResponse.class);
    }

    @Test
    public void testRestartCMServices() throws Exception {
        AbstractAction action = (AbstractAction) upgradeRdsActions.restartCMServices();
        UpgradeRdsMigrateServicesDBSettingsResponse triggerEvent = new UpgradeRdsMigrateServicesDBSettingsResponse(STACK_ID, TargetMajorVersion.VERSION_11);
        mockAndTriggerRdsUpgradeAction(action, triggerEvent, true, true, true);

        verify(upgradeRdsService).startCMServicesState(STACK_ID);
        verifyBackupRestoreAction(UpgradeRdsStartCMServicesRequest.class);
    }

    private Map<Object, Object> mockAndTriggerRdsUpgradeAction(AbstractAction action, AbstractUpgradeRdsEvent triggerEvent,
            boolean shouldRunDataBackupRestore, boolean shouldStopServices, boolean shouldMigrateDBSettings) throws Exception {
        return mockAndTriggerRdsUpgradeAction(action, triggerEvent, shouldRunDataBackupRestore, shouldStopServices, shouldMigrateDBSettings, false);
    }

    private Map<Object, Object> mockAndTriggerRdsUpgradeAction(AbstractAction action, AbstractUpgradeRdsEvent triggerEvent,
            boolean shouldRunDataBackupRestore, boolean shouldStopServices, boolean shouldMigrateDBSettings, boolean sslEnabled) throws Exception {
        return mockAndTriggerRdsUpgradeAction(action, triggerEvent, shouldRunDataBackupRestore, shouldStopServices, shouldMigrateDBSettings, sslEnabled,
                new HashMap<>());
    }

    private Map<Object, Object> mockAndTriggerRdsUpgradeAction(AbstractAction action, AbstractUpgradeRdsEvent triggerEvent,
            boolean shouldRunDataBackupRestore, boolean shouldStopServices, boolean shouldMigrateDBSettings, boolean sslEnabled,
            Map<Object, Object> variables) throws Exception {
        ReflectionTestUtils.setField(action, null, runningFlows, FlowRegister.class);
        ReflectionTestUtils.setField(action, null, eventBus, EventBus.class);
        ReflectionTestUtils.setField(action, null, reactorEventFactory, ErrorHandlerAwareReactorEventFactory.class);
        when(runningFlows.getFlowChainId(anyString())).thenReturn(FLOW_ID);

        StackView stack = mock(StackView.class);
        when(stack.getId()).thenReturn(STACK_ID);
        ClusterView cluster = mock(ClusterView.class);
        lenient().when(cluster.getDbSslEnabled()).thenReturn(sslEnabled);
        Database database = new Database();
        UpgradeRdsContext context =  new UpgradeRdsContext(new FlowParameters(FLOW_ID, FLOW_ID), stack, cluster, database, TargetMajorVersion.VERSION_11);
        lenient().when(upgradeRdsService.shouldRunDataBackupRestore(stack, cluster, context.getDatabase())).thenReturn(shouldRunDataBackupRestore);
        lenient().when(upgradeRdsService.shouldStopStartServices(stack)).thenReturn(shouldStopServices);
        lenient().when(externalDatabaseService.isMigrationNeededDuringUpgrade(context)).thenReturn(shouldMigrateDBSettings);

        AbstractActionTestSupport testSupport = new AbstractActionTestSupport(action);
        testSupport.doExecute(context, triggerEvent, variables);
        return variables;
    }

    private AbstractUpgradeRdsEvent verifyBackupRestoreAction(Object expectedEvent) {
        ArgumentCaptor<AbstractUpgradeRdsEvent> captor = ArgumentCaptor.forClass(AbstractUpgradeRdsEvent.class);
        verify(reactorEventFactory, times(1)).createEvent(any(), captor.capture());
        AbstractUpgradeRdsEvent captorValue = captor.getValue();
        assertEquals(expectedEvent, captorValue.getClass());
        assertEquals(STACK_ID, captorValue.getResourceId());
        assertEquals(TargetMajorVersion.VERSION_11, captorValue.getVersion());
        return captorValue;
    }
}