package com.sequenceiq.cloudbreak.service.upgrade.rds;

import static com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider.doAs;
import static com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider.doAsAndThrow;
import static com.sequenceiq.cloudbreak.common.database.TargetMajorVersion.VERSION11;
import static com.sequenceiq.cloudbreak.common.database.TargetMajorVersion.VERSION14;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_RDS_UPGRADE_ALREADY_UPGRADED;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_RDS_UPGRADE_NOT_AVAILABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.StackType;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.api.endpoint.v4.dto.NameOrCrn;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.database.DatabaseAvailabilityType;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.database.DatabaseServerStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.database.StackDatabaseServerResponse;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.upgrade.RdsUpgradeV4Response;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.common.database.MajorVersion;
import com.sequenceiq.cloudbreak.common.database.TargetMajorVersion;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.core.flow2.service.ReactorFlowManager;
import com.sequenceiq.cloudbreak.domain.projection.StackListItem;
import com.sequenceiq.cloudbreak.domain.stack.Database;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.StackStatus;
import com.sequenceiq.cloudbreak.domain.stack.cluster.Cluster;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.message.CloudbreakMessagesService;
import com.sequenceiq.cloudbreak.service.database.DatabaseDefaultVersionProvider;
import com.sequenceiq.cloudbreak.service.database.DatabaseService;
import com.sequenceiq.cloudbreak.service.environment.EnvironmentService;
import com.sequenceiq.cloudbreak.service.externaldatabase.AzureDatabaseServerParameterDecorator;
import com.sequenceiq.cloudbreak.service.stack.StackDtoService;
import com.sequenceiq.cloudbreak.service.stack.StackService;
import com.sequenceiq.cloudbreak.structuredevent.CloudbreakRestRequestThreadLocalService;
import com.sequenceiq.cloudbreak.workspace.model.Tenant;
import com.sequenceiq.cloudbreak.workspace.model.Workspace;
import com.sequenceiq.common.api.backup.response.BackupResponse;
import com.sequenceiq.common.api.cloudstorage.old.AdlsGen2CloudStorageV1Parameters;
import com.sequenceiq.common.model.AzureDatabaseType;
import com.sequenceiq.environment.api.v1.environment.model.response.DetailedEnvironmentResponse;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.flow.api.model.FlowType;

@ExtendWith(MockitoExtension.class)
class RdsUpgradeServiceTest {

    private static final Long CLUSTER_ID = 123L;

    private static final Long STACK_ID = 234L;

    private static final String ENV_CRN = "envCrn";

    private static final String STACK_CRN = "crn";

    private static final NameOrCrn STACK_NAME_OR_CRN = NameOrCrn.ofCrn(STACK_CRN);

    private static final String FLOW_ID = "Mocked flowId";

    private static final String ERROR_REASON = "reason";

    private static final TargetMajorVersion TARGET_VERSION = VERSION11;

    private static final String WORKSPACE_NAME = "workspaceName";

    private static final String TENANT_NAME = "tenant";

    private static final String STACK_VERSION = "7.2.10";

    private static final String ACCOUNT_ID = UUID.randomUUID().toString();

    private static final String BACKUP_LOCATION = "location";

    private static final String BACKUP_INSTANCE_PROFILE = "BACKUP_INSTANCE_PROFILE";

    private static final String USER_CRN = "crn:cdp:iam:us-west-1:" + ACCOUNT_ID + ":user:" + UUID.randomUUID();

    @Mock
    private EnvironmentService environmentService;

    @Mock
    private CloudbreakRestRequestThreadLocalService restRequestThreadLocalService;

    @Mock
    private StackDtoService stackDtoService;

    @Mock
    private ReactorFlowManager reactorFlowManager;

    @Mock
    private DatabaseService databaseService;

    @Mock
    private CloudbreakMessagesService messagesService;

    @Mock
    private DatabaseUpgradeRuntimeValidator databaseUpgradeRuntimeValidator;

    @Mock
    private EntitlementService entitlementService;

    @Mock
    private StackService stackService;

    @Mock
    private DatabaseDefaultVersionProvider databaseDefaultVersionProvider;

    @Mock
    private AzureDatabaseServerParameterDecorator azureDatabaseServerParameterDecorator;

    @InjectMocks
    private RdsUpgradeService underTest;

    @BeforeEach
    void setup() {
        DetailedEnvironmentResponse environmentResponse = new DetailedEnvironmentResponse();
        BackupResponse backupResponse = new BackupResponse();
        backupResponse.setStorageLocation(BACKUP_LOCATION);
        AdlsGen2CloudStorageV1Parameters adlsGen2CloudStorageV1Parameters = new AdlsGen2CloudStorageV1Parameters();
        adlsGen2CloudStorageV1Parameters.setManagedIdentity(BACKUP_INSTANCE_PROFILE);
        backupResponse.setAdlsGen2(adlsGen2CloudStorageV1Parameters);
        environmentResponse.setBackup(backupResponse);
        lenient().when(environmentService.getByCrn(anyString())).thenReturn(environmentResponse);
    }

    @Test
    void testUpgradeRdsWithValidSetupThenSuccess() {
        Stack stack = createStack(Status.AVAILABLE);
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.HA);
        when(databaseService.getDatabaseServer(eq(STACK_NAME_OR_CRN), any())).thenReturn(createDatabaseServerResponse(MajorVersion.VERSION_10));
        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        FlowIdentifier flowId = new FlowIdentifier(FlowType.FLOW_CHAIN, FLOW_ID);
        when(databaseUpgradeRuntimeValidator.validateRuntimeVersionForUpgrade(STACK_VERSION, TARGET_VERSION.getMajorVersion(), ACCOUNT_ID))
                .thenReturn(Optional.empty());
        when(reactorFlowManager.triggerRdsUpgrade(eq(STACK_ID), eq(TARGET_VERSION), eq(BACKUP_LOCATION), eq(BACKUP_INSTANCE_PROFILE), eq(false)))
                .thenReturn(flowId);
        when(entitlementService.isPostgresUpgradeAttachedDatahubsCheckSkipped(ACCOUNT_ID)).thenReturn(false);
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(TARGET_VERSION.getMajorVersion());

        RdsUpgradeV4Response response = doAs(USER_CRN, () -> underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), TARGET_VERSION, false));

        verify(reactorFlowManager).triggerRdsUpgrade(eq(STACK_ID), eq(TARGET_VERSION), eq(BACKUP_LOCATION), eq(BACKUP_INSTANCE_PROFILE), eq(false));
        assertThat(response.getFlowIdentifier().getType()).isEqualTo(FlowType.FLOW_CHAIN);
        assertThat(response.getFlowIdentifier().getPollableId()).isEqualTo(FLOW_ID);
    }

    @Test
    void testUpgradeRdsOnAzureSkipServicesAndCmStopEnabledThenFailure() {
        Stack stack = createStack(Status.AVAILABLE);
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.HA);
        stack.setCloudPlatform("AZURE");
        when(databaseService.getDatabaseServer(eq(STACK_NAME_OR_CRN), any())).thenReturn(createDatabaseServerResponse(MajorVersion.VERSION_10));
        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        when(databaseUpgradeRuntimeValidator.validateRuntimeVersionForUpgrade(STACK_VERSION, TARGET_VERSION.getMajorVersion(), ACCOUNT_ID))
                .thenReturn(Optional.empty());
        when(entitlementService.isPostgresUpgradeAttachedDatahubsCheckSkipped(ACCOUNT_ID)).thenReturn(false);
        when(entitlementService.isPostgresUpgradeSkipServicesAndCmStopEnabled(ACCOUNT_ID)).thenReturn(true);
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(TARGET_VERSION.getMajorVersion());

        BadRequestException exception = assertThrows(BadRequestException.class, () -> doAsAndThrow(USER_CRN,
                () -> underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), TARGET_VERSION, false)));

        verifyNoInteractions(reactorFlowManager);
        assertThat(exception.getMessage())
                .isEqualTo("Azure external database cannot be upgraded if 'CDP_POSTGRES_UPGRADE_SKIP_SERVICE_STOP' entitlement is enabled");
    }

    @Test
    void testUpgradeRdsOnAzureFlexibleServerAndSkipServicesAndCmStopEnabledThenSuccess() {
        TargetMajorVersion target = VERSION14;
        Stack stack = createStack(Status.AVAILABLE);
        stack.setCloudPlatform("AZURE");
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.HA);
        Database database = mock(Database.class);
        Json attributes = mock(Json.class);
        when(database.getAttributes()).thenReturn(attributes);
        when(attributes.getMap()).thenReturn(Map.of());

        when(databaseService.findById(isNull())).thenReturn(Optional.of(database));
        when(azureDatabaseServerParameterDecorator.getAzureDatabaseType(Map.of())).thenReturn(AzureDatabaseType.FLEXIBLE_SERVER);
        when(databaseService.getDatabaseServer(eq(STACK_NAME_OR_CRN), any())).thenReturn(createDatabaseServerResponse(MajorVersion.VERSION_11));
        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        when(databaseUpgradeRuntimeValidator.validateRuntimeVersionForUpgrade(STACK_VERSION, target.getMajorVersion(), ACCOUNT_ID))
                .thenReturn(Optional.empty());
        when(entitlementService.isPostgresUpgradeAttachedDatahubsCheckSkipped(ACCOUNT_ID)).thenReturn(false);
        when(entitlementService.isPostgresUpgradeSkipServicesAndCmStopEnabled(ACCOUNT_ID)).thenReturn(true);
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(target.getMajorVersion());
        FlowIdentifier flowId = new FlowIdentifier(FlowType.FLOW_CHAIN, FLOW_ID);
        when(reactorFlowManager.triggerRdsUpgrade(eq(STACK_ID), eq(target), eq(BACKUP_LOCATION), eq(BACKUP_INSTANCE_PROFILE), eq(false))).thenReturn(flowId);

        RdsUpgradeV4Response response = doAs(USER_CRN, () -> underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), target, false));

        verify(reactorFlowManager).triggerRdsUpgrade(eq(STACK_ID), eq(target), eq(BACKUP_LOCATION), eq(BACKUP_INSTANCE_PROFILE), eq(false));
        assertThat(response.getFlowIdentifier().getType()).isEqualTo(FlowType.FLOW_CHAIN);
        assertThat(response.getFlowIdentifier().getPollableId()).isEqualTo(FLOW_ID);
    }

    @Test
    void testUpgradeRdsOnAzureSingleServerAndSkipServicesAndCmStopEnabledThenFailure() {
        Stack stack = createStack(Status.AVAILABLE);
        stack.setCloudPlatform("AZURE");
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.HA);
        Database database = mock(Database.class);
        Json attributes = mock(Json.class);
        when(database.getAttributes()).thenReturn(attributes);
        when(attributes.getMap()).thenReturn(Map.of());

        when(databaseService.findById(isNull())).thenReturn(Optional.of(database));
        when(azureDatabaseServerParameterDecorator.getAzureDatabaseType(Map.of())).thenReturn(AzureDatabaseType.SINGLE_SERVER);
        when(databaseService.getDatabaseServer(eq(STACK_NAME_OR_CRN), any())).thenReturn(createDatabaseServerResponse(MajorVersion.VERSION_10));
        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        when(databaseUpgradeRuntimeValidator.validateRuntimeVersionForUpgrade(STACK_VERSION, TARGET_VERSION.getMajorVersion(), ACCOUNT_ID))
                .thenReturn(Optional.empty());
        when(entitlementService.isPostgresUpgradeAttachedDatahubsCheckSkipped(ACCOUNT_ID)).thenReturn(false);
        when(entitlementService.isPostgresUpgradeSkipServicesAndCmStopEnabled(ACCOUNT_ID)).thenReturn(true);
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(TARGET_VERSION.getMajorVersion());

        BadRequestException exception = assertThrows(BadRequestException.class, () -> doAsAndThrow(USER_CRN,
                () -> underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), TARGET_VERSION, false)));

        verify(azureDatabaseServerParameterDecorator).getAzureDatabaseType(Map.of());
        verifyNoInteractions(reactorFlowManager);
        assertThat(exception.getMessage())
                .isEqualTo("Azure external database cannot be upgraded if 'CDP_POSTGRES_UPGRADE_SKIP_SERVICE_STOP' entitlement is enabled");
    }

    @Test
    void testUpgradeRdsRejectedOnDataHubWithEmbeddedDB() {
        Stack stack = createStack(Status.AVAILABLE);
        stack.setType(StackType.WORKLOAD);
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.ON_ROOT_VOLUME);

        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(TARGET_VERSION.getMajorVersion());

        BadRequestException exception = assertThrows(BadRequestException.class, () -> doAsAndThrow(USER_CRN, () ->
                underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), TARGET_VERSION, false)));

        assertThat(exception.getMessage()).isEqualTo("Database upgrade is not allowed for DataHubs with embedded database");
    }

    @Test
    void testUpgradeRdsWithValidSetupWithoutBackupLocationThenSuccess() {
        DetailedEnvironmentResponse environmentResponse = new DetailedEnvironmentResponse();
        when(environmentService.getByCrn(anyString())).thenReturn(environmentResponse);
        Stack stack = createStack(Status.AVAILABLE);
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.HA);
        when(databaseService.getDatabaseServer(eq(STACK_NAME_OR_CRN), any())).thenReturn(createDatabaseServerResponse(MajorVersion.VERSION_10));
        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        FlowIdentifier flowId = new FlowIdentifier(FlowType.FLOW_CHAIN, FLOW_ID);
        when(databaseUpgradeRuntimeValidator.validateRuntimeVersionForUpgrade(STACK_VERSION, TARGET_VERSION.getMajorVersion(), ACCOUNT_ID))
                .thenReturn(Optional.empty());
        when(reactorFlowManager.triggerRdsUpgrade(eq(STACK_ID), eq(TARGET_VERSION), eq(null), eq(null), eq(false))).thenReturn(flowId);
        when(entitlementService.isPostgresUpgradeAttachedDatahubsCheckSkipped(ACCOUNT_ID)).thenReturn(false);
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(TARGET_VERSION.getMajorVersion());

        RdsUpgradeV4Response response =
                doAs(
                        USER_CRN, () -> underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), TARGET_VERSION, false));

        verify(reactorFlowManager).triggerRdsUpgrade(eq(STACK_ID), eq(TARGET_VERSION), eq(null), eq(null), eq(false));
        assertThat(response.getFlowIdentifier().getType()).isEqualTo(FlowType.FLOW_CHAIN);
        assertThat(response.getFlowIdentifier().getPollableId()).isEqualTo(FLOW_ID);
    }

    @Test
    void testUpgradeRdsWithMissingTargetVersionThenSuccess() {
        TargetMajorVersion desiredVersion = VERSION14;
        Stack stack = createStack(Status.AVAILABLE);
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.HA);
        when(databaseService.getDatabaseServer(eq(STACK_NAME_OR_CRN), any())).thenReturn(createDatabaseServerResponse(MajorVersion.VERSION_10));
        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        when(databaseUpgradeRuntimeValidator.validateRuntimeVersionForUpgrade(STACK_VERSION, desiredVersion.getMajorVersion(), ACCOUNT_ID))
                .thenReturn(Optional.empty());
        FlowIdentifier flowId = new FlowIdentifier(FlowType.FLOW_CHAIN, FLOW_ID);
        lenient().when(reactorFlowManager.triggerRdsUpgrade(eq(STACK_ID), eq(desiredVersion), eq(BACKUP_LOCATION), eq(BACKUP_INSTANCE_PROFILE), eq(false)))
                .thenReturn(flowId);
        when(entitlementService.isPostgresUpgradeAttachedDatahubsCheckSkipped(ACCOUNT_ID)).thenReturn(false);
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(desiredVersion.getMajorVersion());

        RdsUpgradeV4Response response =
                doAs(
                        USER_CRN, () -> underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), null, false));

        verify(reactorFlowManager).triggerRdsUpgrade(eq(STACK_ID), eq(desiredVersion), eq(BACKUP_LOCATION), eq(BACKUP_INSTANCE_PROFILE), eq(false));
        assertThat(response.getFlowIdentifier().getType()).isEqualTo(FlowType.FLOW_CHAIN);
        assertThat(response.getFlowIdentifier().getPollableId()).isEqualTo(FLOW_ID);
    }

    @Test
    void testUpgradeRdsWithValidSetupAndMissingDatabaseVersionThenSuccess() {
        Stack stack = createStack(Status.AVAILABLE);
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.HA);
        when(databaseService.getDatabaseServer(eq(STACK_NAME_OR_CRN), any())).thenReturn(createDatabaseServerResponse(null));
        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        FlowIdentifier flowId = new FlowIdentifier(FlowType.FLOW_CHAIN, FLOW_ID);
        when(databaseUpgradeRuntimeValidator.validateRuntimeVersionForUpgrade(STACK_VERSION, TARGET_VERSION.getMajorVersion(), ACCOUNT_ID))
                .thenReturn(Optional.empty());
        when(reactorFlowManager.triggerRdsUpgrade(eq(STACK_ID), eq(TARGET_VERSION), eq(BACKUP_LOCATION), eq(BACKUP_INSTANCE_PROFILE), eq(false)))
                .thenReturn(flowId);
        when(entitlementService.isPostgresUpgradeAttachedDatahubsCheckSkipped(ACCOUNT_ID)).thenReturn(false);
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(TARGET_VERSION.getMajorVersion());

        RdsUpgradeV4Response response =
                doAs(
                        USER_CRN, () -> underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), TARGET_VERSION, false));

        verify(reactorFlowManager).triggerRdsUpgrade(eq(STACK_ID), eq(TARGET_VERSION), eq(BACKUP_LOCATION), eq(BACKUP_INSTANCE_PROFILE), eq(false));
        assertThat(response.getFlowIdentifier().getType()).isEqualTo(FlowType.FLOW_CHAIN);
        assertThat(response.getFlowIdentifier().getPollableId()).isEqualTo(FLOW_ID);
    }

    @Test
    void testWhenRdsAlreadyUpgradedThenError() {
        Stack stack = createStack(Status.AVAILABLE);
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.HA);
        when(databaseService.getDatabaseServer(eq(STACK_NAME_OR_CRN), any())).thenReturn(createDatabaseServerResponse(MajorVersion.VERSION_11));
        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        when(messagesService.getMessage(CLUSTER_RDS_UPGRADE_ALREADY_UPGRADED.getMessage(),
                List.of(MajorVersion.VERSION_11.getMajorVersion()))).thenReturn(ERROR_REASON);
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(TARGET_VERSION.getMajorVersion());

        Assertions.assertThatCode(() -> doAs(
                        USER_CRN, () -> underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), TARGET_VERSION, false)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage(ERROR_REASON);

        verifyNoInteractions(reactorFlowManager);
    }

    @Test
    void testWhenRdsAlreadyUpgradedWithForceThenNoError() {
        Stack stack = createStack(Status.AVAILABLE);
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.HA);
        when(databaseService.getDatabaseServer(eq(STACK_NAME_OR_CRN), any())).thenReturn(createDatabaseServerResponse(MajorVersion.VERSION_11));
        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        FlowIdentifier flowId = new FlowIdentifier(FlowType.FLOW_CHAIN, FLOW_ID);
        when(reactorFlowManager.triggerRdsUpgrade(eq(STACK_ID), eq(TARGET_VERSION), eq(BACKUP_LOCATION), eq(BACKUP_INSTANCE_PROFILE), eq(true)))
                .thenReturn(flowId);
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(TARGET_VERSION.getMajorVersion());

        RdsUpgradeV4Response response =
                doAs(
                        USER_CRN, () -> underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), TARGET_VERSION, true));

        verify(reactorFlowManager).triggerRdsUpgrade(eq(STACK_ID), eq(TARGET_VERSION), eq(BACKUP_LOCATION), eq(BACKUP_INSTANCE_PROFILE), eq(true));
        assertThat(response.getFlowIdentifier().getType()).isEqualTo(FlowType.FLOW_CHAIN);
        assertThat(response.getFlowIdentifier().getPollableId()).isEqualTo(FLOW_ID);
    }

    @Test
    void testWhenRdsAlreadyUpgradedWithForceThenTargetVersionAvailabilityIsNotValidated() {
        Stack stack = createStack(Status.AVAILABLE);
        stack.setCloudPlatform("AZURE");
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.HA);
        when(databaseService.getDatabaseServer(eq(STACK_NAME_OR_CRN), any())).thenReturn(createDatabaseServerResponse(MajorVersion.VERSION_11));
        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        lenient().when(databaseUpgradeRuntimeValidator.validateTargetMajorVersionAvailability(any(), any(), any()))
                .thenReturn(Optional.of("The DB target major version 11 is not supported in region"));
        FlowIdentifier flowId = new FlowIdentifier(FlowType.FLOW_CHAIN, FLOW_ID);
        when(reactorFlowManager.triggerRdsUpgrade(eq(STACK_ID), eq(TARGET_VERSION), eq(BACKUP_LOCATION), eq(BACKUP_INSTANCE_PROFILE), eq(true)))
                .thenReturn(flowId);
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(TARGET_VERSION.getMajorVersion());

        RdsUpgradeV4Response response = doAs(USER_CRN, () -> underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), TARGET_VERSION, true));

        verify(databaseUpgradeRuntimeValidator, never()).validateTargetMajorVersionAvailability(any(), any(), any());
        verify(reactorFlowManager).triggerRdsUpgrade(eq(STACK_ID), eq(TARGET_VERSION), eq(BACKUP_LOCATION), eq(BACKUP_INSTANCE_PROFILE), eq(true));
        assertThat(response.getFlowIdentifier().getPollableId()).isEqualTo(FLOW_ID);
    }

    @Test
    void testWhenRdsNotUpgradedWithForceThenTargetVersionAvailabilityIsValidated() {
        Stack stack = createStack(Status.AVAILABLE);
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.HA);
        when(databaseService.getDatabaseServer(eq(STACK_NAME_OR_CRN), any())).thenReturn(createDatabaseServerResponse(MajorVersion.VERSION_10));
        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        when(databaseUpgradeRuntimeValidator.validateRuntimeVersionForUpgrade(STACK_VERSION, TARGET_VERSION.getMajorVersion(), ACCOUNT_ID))
                .thenReturn(Optional.empty());
        when(databaseUpgradeRuntimeValidator.validateTargetMajorVersionAvailability(TARGET_VERSION.getMajorVersion(),
                MajorVersion.VERSION_10.getMajorVersion(), stack)).thenReturn(Optional.of(ERROR_REASON));
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(TARGET_VERSION.getMajorVersion());

        Assertions.assertThatCode(() -> doAs(USER_CRN, () -> underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), TARGET_VERSION, true)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage(ERROR_REASON);

        verifyNoInteractions(reactorFlowManager);
    }

    @Test
    void testUpgradeRdsWithInvalidRuntimeVersionThenError() {
        Stack stack = createStack(Status.AVAILABLE);
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.HA);
        when(databaseService.getDatabaseServer(eq(STACK_NAME_OR_CRN), any())).thenReturn(createDatabaseServerResponse(MajorVersion.VERSION_10));
        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        String errorMessage = "Runtime version is not valid.";
        when(databaseUpgradeRuntimeValidator.validateRuntimeVersionForUpgrade(STACK_VERSION, TARGET_VERSION.getMajorVersion(), ACCOUNT_ID))
                .thenReturn(Optional.of(errorMessage));
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(TARGET_VERSION.getMajorVersion());

        Assertions.assertThatCode(() -> doAs(
                        USER_CRN, () -> underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), TARGET_VERSION, false)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Runtime version is not valid.");

        verifyNoInteractions(reactorFlowManager);
    }

    @Test
    void testCheckUpgradeRdsOnDatahubWithValidSetup() {
        Stack stack = createStack(Status.AVAILABLE);
        when(stackDtoService.getStackViewByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stack);
        when(entitlementService.isPostgresUpgradeAttachedDatahubsCheckSkipped(ACCOUNT_ID)).thenReturn(false);

        doAs(USER_CRN, () -> underTest.checkUpgradeRds(NameOrCrn.ofCrn(STACK_CRN)));

        verify(stackService, never()).getByWorkspaceId(anyLong(), anyString(), anyList());
    }

    @Test
    void testCheckUpgradeRdsOnDatalakeWithRunningAttachedDatahubs() {
        Stack stack = createStack(Status.AVAILABLE);
        stack.setType(StackType.DATALAKE);
        StackListItem datahub = mock(StackListItem.class);
        when(datahub.getStackStatus()).thenReturn(Status.AVAILABLE);
        when(restRequestThreadLocalService.getRequestedWorkspaceId()).thenReturn(1L);
        when(stackDtoService.getStackViewByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stack);
        when(entitlementService.isPostgresUpgradeAttachedDatahubsCheckSkipped(ACCOUNT_ID)).thenReturn(false);
        when(stackService.getByWorkspaceId(1L, stack.getEnvironmentCrn(), List.of(StackType.WORKLOAD))).thenReturn(Set.of(datahub));

        Assertions.assertThatCode(() -> doAs(USER_CRN, () -> underTest.checkUpgradeRds(NameOrCrn.ofCrn(STACK_CRN))))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("There are attached Data Hub clusters in incorrect state");
    }

    @Test
    void testCheckUpgradeRdsOnDatalakeWithStoppedDatahubs() {
        Stack stack = createStack(Status.AVAILABLE);
        stack.setType(StackType.DATALAKE);
        StackListItem datahub = mock(StackListItem.class);
        when(datahub.getStackStatus()).thenReturn(Status.STOPPED);
        when(datahub.getClusterStatus()).thenReturn(Status.STOPPED);
        when(restRequestThreadLocalService.getRequestedWorkspaceId()).thenReturn(1L);
        when(stackDtoService.getStackViewByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stack);
        when(entitlementService.isPostgresUpgradeAttachedDatahubsCheckSkipped(ACCOUNT_ID)).thenReturn(false);
        when(stackService.getByWorkspaceId(1L, stack.getEnvironmentCrn(), List.of(StackType.WORKLOAD))).thenReturn(Set.of(datahub));

        doAs(USER_CRN, () -> underTest.checkUpgradeRds(NameOrCrn.ofCrn(STACK_CRN)));

        verify(stackService).getByWorkspaceId(1L, stack.getEnvironmentCrn(), List.of(StackType.WORKLOAD));
    }

    @Test
    void testCheckUpgradeRdsOnDatalakeWithStoppedDatahubsAndEntitlementEnabled() {
        Stack stack = createStack(Status.AVAILABLE);
        stack.setType(StackType.DATALAKE);
        when(stackDtoService.getStackViewByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stack);
        when(entitlementService.isPostgresUpgradeAttachedDatahubsCheckSkipped(ACCOUNT_ID)).thenReturn(true);

        doAs(USER_CRN, () -> underTest.checkUpgradeRds(NameOrCrn.ofCrn(STACK_CRN)));

        verify(stackService, never()).getByWorkspaceId(1L, stack.getEnvironmentCrn(), List.of(StackType.WORKLOAD));
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"AVAILABLE", "MAINTENANCE_MODE_ENABLED", "EXTERNAL_DATABASE_UPGRADE_FAILED"}, mode = EnumSource.Mode.EXCLUDE)
    void testWhenStackUnavailableThenError(Status status) {
        Stack stack = createStack(status);
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.HA);
        when(databaseService.getDatabaseServer(eq(STACK_NAME_OR_CRN), any())).thenReturn(createDatabaseServerResponse(MajorVersion.VERSION_10));
        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        when(messagesService.getMessage(CLUSTER_RDS_UPGRADE_NOT_AVAILABLE.getMessage(), List.of(status.name()))).thenReturn(ERROR_REASON);
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(TARGET_VERSION.getMajorVersion());

        Assertions.assertThatCode(() -> doAs(USER_CRN, () -> underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), TARGET_VERSION, false)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage(ERROR_REASON);

        verifyNoInteractions(reactorFlowManager);
    }

    @ParameterizedTest
    @EnumSource(value = DatabaseServerStatus.class, names = {"AVAILABLE", "UPGRADE_FAILED", "VALIDATE_UPGRADE_FAILED"})
    void testUpgradeRdsWithValidDatabaseStatusThenSuccess(DatabaseServerStatus status) {
        Stack stack = createStack(Status.AVAILABLE);
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.HA);
        when(databaseService.getDatabaseServer(eq(STACK_NAME_OR_CRN), any())).thenReturn(createDatabaseServerResponse(MajorVersion.VERSION_10, status));
        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        FlowIdentifier flowId = new FlowIdentifier(FlowType.FLOW_CHAIN, FLOW_ID);
        when(databaseUpgradeRuntimeValidator.validateRuntimeVersionForUpgrade(STACK_VERSION, TARGET_VERSION.getMajorVersion(), ACCOUNT_ID))
                .thenReturn(Optional.empty());
        when(reactorFlowManager.triggerRdsUpgrade(eq(STACK_ID), eq(TARGET_VERSION), eq(BACKUP_LOCATION), eq(BACKUP_INSTANCE_PROFILE), eq(false)))
                .thenReturn(flowId);
        when(entitlementService.isPostgresUpgradeAttachedDatahubsCheckSkipped(ACCOUNT_ID)).thenReturn(false);
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(TARGET_VERSION.getMajorVersion());

        RdsUpgradeV4Response response = doAs(USER_CRN, () -> underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), TARGET_VERSION, false));

        verify(reactorFlowManager).triggerRdsUpgrade(eq(STACK_ID), eq(TARGET_VERSION), eq(BACKUP_LOCATION), eq(BACKUP_INSTANCE_PROFILE), eq(false));
        assertThat(response.getFlowIdentifier().getType()).isEqualTo(FlowType.FLOW_CHAIN);
        assertThat(response.getFlowIdentifier().getPollableId()).isEqualTo(FLOW_ID);
    }

    @Test
    void testUpgradeRdsWithDatabaseNullStatusThenError() {
        Stack stack = createStack(Status.AVAILABLE);
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.HA);
        when(databaseService.getDatabaseServer(eq(STACK_NAME_OR_CRN), any())).thenReturn(createDatabaseServerResponse(MajorVersion.VERSION_10, null));
        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        when(databaseUpgradeRuntimeValidator.validateRuntimeVersionForUpgrade(STACK_VERSION, TARGET_VERSION.getMajorVersion(), ACCOUNT_ID))
                .thenReturn(Optional.empty());
        when(entitlementService.isPostgresUpgradeAttachedDatahubsCheckSkipped(ACCOUNT_ID)).thenReturn(false);
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(TARGET_VERSION.getMajorVersion());

        Assertions.assertThatCode(() -> doAs(USER_CRN, () -> underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), TARGET_VERSION, false)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Upgrading database server is not possible as database server is not available.");

        verifyNoInteractions(reactorFlowManager);
    }

    @ParameterizedTest
    @EnumSource(value = DatabaseServerStatus.class, names = {"AVAILABLE", "UPGRADE_FAILED", "VALIDATE_UPGRADE_FAILED"}, mode = EnumSource.Mode.EXCLUDE)
    void testUpgradeRdsWithDatabaseNotAvailableThenError(DatabaseServerStatus status) {
        Stack stack = createStack(Status.AVAILABLE);
        StackDto stackDto = createStackDto(stack, DatabaseAvailabilityType.HA);
        when(databaseService.getDatabaseServer(eq(STACK_NAME_OR_CRN), any())).thenReturn(createDatabaseServerResponse(MajorVersion.VERSION_10, status));
        when(stackDtoService.getByNameOrCrn(eq(NameOrCrn.ofCrn(STACK_CRN)), any())).thenReturn(stackDto);
        when(databaseUpgradeRuntimeValidator.validateRuntimeVersionForUpgrade(STACK_VERSION, TARGET_VERSION.getMajorVersion(), ACCOUNT_ID))
                .thenReturn(Optional.empty());
        when(entitlementService.isPostgresUpgradeAttachedDatahubsCheckSkipped(ACCOUNT_ID)).thenReturn(false);
        when(databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(any(), any())).thenReturn(TARGET_VERSION.getMajorVersion());

        Assertions.assertThatCode(() -> doAs(USER_CRN, () -> underTest.upgradeRds(NameOrCrn.ofCrn(STACK_CRN), TARGET_VERSION, false)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage(String.format("Upgrading database server is not possible as database server is not available, it is in %s state.", status));

        verifyNoInteractions(reactorFlowManager);
    }

    private StackDatabaseServerResponse createDatabaseServerResponse(MajorVersion majorVersion) {
        return createDatabaseServerResponse(majorVersion, DatabaseServerStatus.AVAILABLE);
    }

    private StackDatabaseServerResponse createDatabaseServerResponse(MajorVersion majorVersion, DatabaseServerStatus status) {
        StackDatabaseServerResponse stackDatabaseServerResponse = new StackDatabaseServerResponse();
        stackDatabaseServerResponse.setMajorVersion(majorVersion);
        stackDatabaseServerResponse.setStatus(status);
        return stackDatabaseServerResponse;
    }

    private Stack createStack(Status status) {
        Stack stack = new Stack();
        stack.setId(STACK_ID);
        stack.setEnvironmentCrn(ENV_CRN);
        stack.setResourceCrn(STACK_CRN);
        stack.setStackVersion(STACK_VERSION);
        Workspace workspace = new Workspace();
        workspace.setName(WORKSPACE_NAME);
        Tenant tenant = new Tenant();
        tenant.setName(TENANT_NAME);
        workspace.setTenant(tenant);
        stack.setWorkspace(workspace);
        stack.setStackStatus(new StackStatus(stack, status, null, null));
        Cluster cluster = new Cluster();
        cluster.setId(CLUSTER_ID);
        stack.setCluster(cluster);
        return stack;
    }

    private StackDto createStackDto(Stack stack, DatabaseAvailabilityType databaseAvailabilityType) {
        StackDto stackDto = mock(StackDto.class);
        when(stackDto.getStack()).thenReturn(stack);
        when(stackDto.getExternalDatabaseCreationType()).thenReturn(databaseAvailabilityType);
        return stackDto;
    }
}