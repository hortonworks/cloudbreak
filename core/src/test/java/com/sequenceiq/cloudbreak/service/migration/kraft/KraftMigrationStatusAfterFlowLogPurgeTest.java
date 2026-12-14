package com.sequenceiq.cloudbreak.service.migration.kraft;

import static com.sequenceiq.cloudbreak.cluster.status.KraftMigrationAction.FINALIZE;
import static com.sequenceiq.cloudbreak.cluster.status.KraftMigrationAction.MIGRATE;
import static com.sequenceiq.cloudbreak.cluster.status.KraftMigrationAction.NO_ACTION;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.INSTALLING_KRAFT_SERVICE_FOR_MIGRATION_IN_PROGRESS;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.NOT_APPLICABLE;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus;
import com.sequenceiq.cloudbreak.cluster.api.ClusterApi;
import com.sequenceiq.cloudbreak.cluster.api.ClusterKraftMigrationStatusService;
import com.sequenceiq.cloudbreak.cluster.status.KraftMigrationStatus;
import com.sequenceiq.cloudbreak.core.flow2.chain.MigrateZookeeperToKraftFlowEventChainFactory;
import com.sequenceiq.cloudbreak.core.flow2.cluster.migration.kraft.config.MigrateZookeeperToKraftConfigurationFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.migration.kraft.config.MigrateZookeeperToKraftFinalizationFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.migration.kraft.config.MigrateZookeeperToKraftMigrationFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.migration.kraft.config.MigrateZookeeperToKraftRollbackFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.salt.update.SaltUpdateFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.upscale.ClusterUpscaleFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.stack.sync.StackSyncFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.stack.update.loadbalancer.StackLoadBalancerUpdateFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.validate.datalake.config.DatalakeReachabilityValidationFlowConfig;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.service.cluster.ClusterApiConnectors;
import com.sequenceiq.cloudbreak.service.validation.ZookeeperToKraftMigrationValidator;
import com.sequenceiq.cloudbreak.view.StackView;
import com.sequenceiq.distrox.api.v1.distrox.model.KraftMigrationStatusResponse;
import com.sequenceiq.flow.core.FlowConstants;
import com.sequenceiq.flow.domain.ClassValue;
import com.sequenceiq.flow.domain.FlowChainLog;
import com.sequenceiq.flow.domain.FlowLog;
import com.sequenceiq.flow.domain.FlowLogIdWithTypeAndTimestamp;
import com.sequenceiq.flow.domain.StateStatus;
import com.sequenceiq.flow.service.flowlog.FlowChainLogService;
import com.sequenceiq.flow.service.flowlog.FlowLogDBService;

/**
 * Simulates the KRaft migration status over time, including the FlowCleanupJob purge of finalized flow logs
 * (flowcleanup.retention.period.hours=24 for successful, flowcleanup.retention.period.hours.failed=336 for failed flows).
 * The flow log store is an in-memory list; the purge mirrors FlowLogRepository.purgeFinalized(Successful|Failed)FlowLogs.
 * The status must come from the cluster unless a Kraft operation is running, so it does not depend on the retention of the flow logs.
 * A failed operation can be restarted once the stack is available again, e.g. the StackStatusCheckerJob moves a healthy UPDATE_FAILED stack to AVAILABLE.
 */
@ExtendWith(MockitoExtension.class)
class KraftMigrationStatusAfterFlowLogPurgeTest {

    private static final long STACK_ID = 1L;

    private static final long T0 = 1_700_000_000_000L;

    private static final int SUCCESSFUL_RETENTION_HOURS = 24;

    private static final int FAILED_RETENTION_HOURS = 336;

    private static final String MIGRATION_CHAIN_ID = "migrationChainId";

    private static final String MIGRATION_CHAIN_TYPE = MigrateZookeeperToKraftFlowEventChainFactory.class.getSimpleName();

    private final List<FlowLog> flowLogTable = new ArrayList<>();

    private DetailedStackStatus stackStatus = DetailedStackStatus.AVAILABLE;

    private boolean migrationChainHasQueuedEvents;

    @Mock
    private FlowLogDBService flowLogDBService;

    @Mock
    private FlowChainLogService flowChainLogService;

    @Mock
    private ClusterApiConnectors clusterApiConnectors;

    @Mock
    private ZookeeperToKraftMigrationValidator zookeeperToKraftMigrationValidator;

    @Mock
    private ClusterKraftMigrationStatusService clusterKraftMigrationStatusService;

    private StackDto stack;

    private KraftMigrationService underTest;

    @BeforeEach
    void setUp() {
        KraftMigrationOperationStatusFactory statusFactory = new KraftMigrationOperationStatusFactory();
        ReflectionTestUtils.setField(statusFactory, "flowLogDBService", flowLogDBService);
        ReflectionTestUtils.setField(statusFactory, "flowChainLogService", flowChainLogService);
        underTest = new KraftMigrationService();
        ReflectionTestUtils.setField(underTest, "clusterApiConnectors", clusterApiConnectors);
        ReflectionTestUtils.setField(underTest, "zookeeperToKraftMigrationValidator", zookeeperToKraftMigrationValidator);
        ReflectionTestUtils.setField(underTest, "migrationOperationStatusFactory", statusFactory);

        stack = mock(StackDto.class);
        StackView stackView = mock(StackView.class);
        lenient().when(stack.getId()).thenReturn(STACK_ID);
        lenient().when(stack.getStatus()).thenAnswer(invocation -> stackStatus.getStatus());
        lenient().when(stack.getStack()).thenReturn(stackView);
        lenient().when(stackView.getDetailedStatus()).thenAnswer(invocation -> stackStatus);
        lenient().when(zookeeperToKraftMigrationValidator.isKraftMigrationStatusSupported(eq(stack), any())).thenReturn(true);
        lenient().when(zookeeperToKraftMigrationValidator.isZookeeperToKRaftMigrationSupportedForRuntimeVersion(stack)).thenReturn(true);
        ClusterApi clusterApi = mock(ClusterApi.class);
        lenient().when(clusterApiConnectors.getConnector(stack)).thenReturn(clusterApi);
        lenient().when(clusterApi.clusterKraftMigrationStatusService()).thenReturn(clusterKraftMigrationStatusService);

        mockFlowLogStoreQueries();
    }

    @Test
    void migrationRunningForMoreThanRetentionIsNotPurgedAndComesFromFlow() {
        stackStatus = DetailedStackStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;
        runFlow("configurationFlowId", MigrateZookeeperToKraftConfigurationFlowConfig.class, MIGRATION_CHAIN_ID, 0, hours(1), false);
        runFlow("upscaleFlowId", ClusterUpscaleFlowConfig.class, MIGRATION_CHAIN_ID, hours(1), hours(2), false);
        startFlow("migrationFlowId", MigrateZookeeperToKraftMigrationFlowConfig.class, MIGRATION_CHAIN_ID, hours(2));
        purgeFlowLogsAt(hours(48));

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(response.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS.name());
        verifyNoInteractions(clusterKraftMigrationStatusService);
    }

    // The configuration flow finishes with ZOOKEEPER_TO_KRAFT_MIGRATION_CONFIGURATION_COMPLETE, so the stack is AVAILABLE until the next flow starts
    @Test
    void migrationIsInProgressBetweenTheFlowsOfTheMigrationFlowChain() {
        migrationChainHasQueuedEvents = true;
        runFlow("configurationFlowId", MigrateZookeeperToKraftConfigurationFlowConfig.class, MIGRATION_CHAIN_ID, 0, hours(1), false);
        cmReports(KraftMigrationStatus.PRE_MIGRATION);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(response.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS.name());
        verifyNoInteractions(clusterKraftMigrationStatusService);
    }

    // The flow engine checks the trigger condition of a request before the running flows, and finalizes the rejected request right away
    @Test
    void migrationIsInProgressWhenARequestIsRejectedDuringTheStackSyncOfTheMigrationFlowChain() {
        stackStatus = DetailedStackStatus.UPSCALE_IN_PROGRESS;
        runFlow("configurationFlowId", MigrateZookeeperToKraftConfigurationFlowConfig.class, MIGRATION_CHAIN_ID, 0, hours(1), false);
        startFlow("syncFlowId", StackSyncFlowConfig.class, MIGRATION_CHAIN_ID, hours(1));
        runFlow("loadBalancerUpdateFlowId", StackLoadBalancerUpdateFlowConfig.class, null, hours(1) + 1, hours(1) + 2, true);
        cmReports(KraftMigrationStatus.PRE_MIGRATION);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(response.getKraftMigrationStatus()).isEqualTo(INSTALLING_KRAFT_SERVICE_FOR_MIGRATION_IN_PROGRESS.name());
        assertThat(response.getRecommendedAction()).isEqualTo(NO_ACTION.name());
        verifyNoInteractions(clusterKraftMigrationStatusService);
    }

    // The nested upscale flow chain of a Data Hub validates the Data Lake reachability before the upscale
    @Test
    void migrationIsInProgressDuringAndAfterTheDatalakeReachabilityValidationOfTheMigrationFlowChain() {
        runFlow("configurationFlowId", MigrateZookeeperToKraftConfigurationFlowConfig.class, MIGRATION_CHAIN_ID, 0, hours(1), false);
        startFlow("reachabilityFlowId", DatalakeReachabilityValidationFlowConfig.class, MIGRATION_CHAIN_ID, hours(1));
        cmReports(KraftMigrationStatus.PRE_MIGRATION);

        KraftMigrationStatusResponse runningResponse = underTest.getKraftMigrationStatusResponse(stack);

        flowLogTable.removeIf(flowLog -> "reachabilityFlowId".equals(flowLog.getFlowId()));
        runFlow("reachabilityFlowId", DatalakeReachabilityValidationFlowConfig.class, MIGRATION_CHAIN_ID, hours(1), hours(1) + 1, false);
        migrationChainHasQueuedEvents = true;

        KraftMigrationStatusResponse finishedResponse = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(runningResponse.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS.name());
        assertThat(finishedResponse.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS.name());
        verifyNoInteractions(clusterKraftMigrationStatusService);
    }

    // The flow engine drops the chain when its next flow loses a flow conflict, but the saved queue of the chain keeps the next events
    @Test
    void migrationFlowChainAbortedByAFlowConflictAfterTheConfigurationComesFromCm() {
        migrationChainHasQueuedEvents = true;
        runFlow("configurationFlowId", MigrateZookeeperToKraftConfigurationFlowConfig.class, MIGRATION_CHAIN_ID, 0, hours(1), false);
        runFlow("saltUpdateFlowId", SaltUpdateFlowConfig.class, null, hours(1) + 1, hours(2), false);
        cmReports(KraftMigrationStatus.PRE_MIGRATION);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(response.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE.name());
        assertThat(response.getRecommendedAction()).isEqualTo(MIGRATE.name());
    }

    @Test
    void migrationSucceededWithinRetentionComesFromCm() {
        runMigrationChain(0, false);
        purgeFlowLogsAt(hours(10));
        cmReports(KraftMigrationStatus.BROKERS_IN_KRAFT);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(flowLogTable).isNotEmpty();
        assertThat(response.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE.name());
        assertThat(response.getRecommendedAction()).isEqualTo(FINALIZE.name());
    }

    @Test
    void migrationSucceededThenManualChangeOnTheClusterIsVisibleWithinRetention() {
        runMigrationChain(0, false);
        purgeFlowLogsAt(hours(10));
        cmReports(KraftMigrationStatus.KRAFT_INSTALLED);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(flowLogTable).isNotEmpty();
        assertThat(response.getKraftMigrationStatus()).isEqualTo(FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE.name());
    }

    @Test
    void migrationFailedWhileStackIsFailedIsNotApplicable() {
        stackStatus = DetailedStackStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
        runMigrationChain(0, true);
        purgeFlowLogsAt(hours(48));

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(flowLogTable).isNotEmpty();
        assertThat(response.getKraftMigrationStatus()).isEqualTo(NOT_APPLICABLE.name());
        verifyNoInteractions(clusterKraftMigrationStatusService);
    }

    // The failed upscale sets UPSCALE_FAILED, which maps to AVAILABLE, the migration flow is not started.
    // Without failed KRaft nodes, e.g. the failed instances were removed, the migration flow chain upscales the KRaft host group again.
    @Test
    void migrationFailedAtTheKraftNodeUpscaleIsRestartableWithoutFailedKraftNodes() {
        stackStatus = DetailedStackStatus.UPSCALE_FAILED;
        runFlow("configurationFlowId", MigrateZookeeperToKraftConfigurationFlowConfig.class, MIGRATION_CHAIN_ID, 0, hours(1), false);
        runFlow("upscaleFlowId", ClusterUpscaleFlowConfig.class, MIGRATION_CHAIN_ID, hours(1), hours(2), true);
        cmReports(KraftMigrationStatus.PRE_MIGRATION);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(response.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE.name());
        assertThat(response.getRecommendedAction()).isEqualTo(MIGRATE.name());
    }

    // The migration flow chain counts the failed KRaft nodes, so it would skip the upscale and the KRaft controllers would be missing
    @Test
    void migrationFailedAtTheKraftNodeUpscaleIsFailedUntilTheFailedKraftNodesAreRepaired() {
        stackStatus = DetailedStackStatus.UPSCALE_FAILED;
        runFlow("configurationFlowId", MigrateZookeeperToKraftConfigurationFlowConfig.class, MIGRATION_CHAIN_ID, 0, hours(1), false);
        runFlow("upscaleFlowId", ClusterUpscaleFlowConfig.class, MIGRATION_CHAIN_ID, hours(1), hours(2), true);
        cmReports(KraftMigrationStatus.PRE_MIGRATION);
        when(zookeeperToKraftMigrationValidator.getFailedKraftInstances(stack)).thenReturn(List.of("kraft0.example.com"));

        KraftMigrationStatusResponse withinRetention = underTest.getKraftMigrationStatusResponse(stack);
        purgeFlowLogsAt(hours(2) + hours(FAILED_RETENTION_HOURS) + 1);
        KraftMigrationStatusResponse afterRetention = underTest.getKraftMigrationStatusResponse(stack);
        when(zookeeperToKraftMigrationValidator.getFailedKraftInstances(stack)).thenReturn(List.of());
        KraftMigrationStatusResponse afterRepair = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(withinRetention.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED.name());
        assertThat(withinRetention.getRecommendedAction()).isEqualTo(NO_ACTION.name());
        assertThat(flowLogTable).isEmpty();
        assertThat(afterRetention.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED.name());
        assertThat(afterRetention.getRecommendedAction()).isEqualTo(NO_ACTION.name());
        assertThat(afterRepair.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE.name());
        assertThat(afterRepair.getRecommendedAction()).isEqualTo(MIGRATE.name());
    }

    // No migration was started, the KRaft migration is not configured on the cluster, but the migration flow chain would count the failed KRaft nodes too
    @Test
    void failedManualKraftNodeUpscaleIsNotApplicableUntilTheFailedKraftNodesAreRepaired() {
        stackStatus = DetailedStackStatus.UPSCALE_FAILED;
        runFlow("upscaleFlowId", ClusterUpscaleFlowConfig.class, null, 0, hours(1), true);
        cmReports(KraftMigrationStatus.ZOOKEEPER_INSTALLED);
        when(zookeeperToKraftMigrationValidator.getFailedKraftInstances(stack)).thenReturn(List.of("kraft0.example.com"));

        KraftMigrationStatusResponse withFailedKraftNodes = underTest.getKraftMigrationStatusResponse(stack);
        when(zookeeperToKraftMigrationValidator.getFailedKraftInstances(stack)).thenReturn(List.of());
        KraftMigrationStatusResponse afterRepair = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(withFailedKraftNodes.getKraftMigrationStatus()).isEqualTo(NOT_APPLICABLE.name());
        assertThat(withFailedKraftNodes.getRecommendedAction()).isEqualTo(NO_ACTION.name());
        assertThat(withFailedKraftNodes.isKraftMigrationRequired()).isFalse();
        assertThat(afterRepair.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE.name());
        assertThat(afterRepair.getRecommendedAction()).isEqualTo(MIGRATE.name());
    }

    @Test
    void migrationFailedAtKraftServiceInstallationThenStackStoppedIsNotApplicable() {
        stackStatus = DetailedStackStatus.STOPPED;
        runFlow("configurationFlowId", MigrateZookeeperToKraftConfigurationFlowConfig.class, MIGRATION_CHAIN_ID, 0, hours(1), true);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(response.getKraftMigrationStatus()).isEqualTo(NOT_APPLICABLE.name());
        assertThat(response.getRecommendedAction()).isEqualTo(NO_ACTION.name());
        verifyNoInteractions(clusterKraftMigrationStatusService);
    }

    @Test
    void migrationFailedThenStackStopFailedIsNotApplicable() {
        stackStatus = DetailedStackStatus.STOP_FAILED;
        runMigrationChain(0, true);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(response.getKraftMigrationStatus()).isEqualTo(NOT_APPLICABLE.name());
        verifyNoInteractions(clusterKraftMigrationStatusService);
    }

    @Test
    void migrationFailedAndStackIsStillFailedAfterFailedRetentionIsNotApplicable() {
        stackStatus = DetailedStackStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
        runMigrationChain(0, true);
        purgeFlowLogsAt(hours(2 + FAILED_RETENTION_HOURS + 1));

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(flowLogTable).isEmpty();
        assertThat(response.getKraftMigrationStatus()).isEqualTo(NOT_APPLICABLE.name());
        verifyNoInteractions(clusterKraftMigrationStatusService);
    }

    @Test
    void migrationFailedThenStackRecoveredComesFromCm() {
        runMigrationChain(0, true);
        cmReports(KraftMigrationStatus.PRE_MIGRATION);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(response.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE.name());
        assertThat(response.getRecommendedAction()).isEqualTo(MIGRATE.name());
    }

    // The CM migration command failed after configuring the brokers in migration mode, CM accepts a new migration only after a rollback
    @Test
    void migrationFailedMidwayOnTheClusterIsFailedWithinAndAfterFailedRetention() {
        runMigrationChain(0, true);
        cmReports(KraftMigrationStatus.BROKERS_IN_MIGRATION);

        purgeFlowLogsAt(hours(48));
        KraftMigrationStatusResponse withinRetention = underTest.getKraftMigrationStatusResponse(stack);
        purgeFlowLogsAt(hours(2 + FAILED_RETENTION_HOURS + 1));
        KraftMigrationStatusResponse afterRetention = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(flowLogTable).isEmpty();
        assertThat(List.of(withinRetention, afterRetention)).allSatisfy(response -> {
            assertThat(response.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED.name());
            assertThat(response.getRecommendedAction()).isEqualTo(NO_ACTION.name());
        });
    }

    // The CM KRaftRollbackMigrationCommand only clears the broker side migration flag, the KRaft one written by CB is kept: CM reports PRE_MIGRATION
    @Test
    void migrationSucceededThenRollbackSucceededWithinRetentionComesFromCm() {
        runMigrationChain(0, false);
        runFlow("rollbackFlowId", MigrateZookeeperToKraftRollbackFlowConfig.class, null, hours(2), hours(3), false);
        purgeFlowLogsAt(hours(20));
        cmReports(KraftMigrationStatus.PRE_MIGRATION);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(flowLogTable).isNotEmpty();
        assertThat(response.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE.name());
        assertThat(response.getRecommendedAction()).isEqualTo(MIGRATE.name());
        assertThat(response.isKraftMigrationRequired()).isTrue();
    }

    @Test
    void migrationSucceededThenRollbackSucceededAfterRetentionIsTriggerableWhenCmKeepsTheKraftMigrationFlag() {
        runMigrationChain(0, false);
        runFlow("rollbackFlowId", MigrateZookeeperToKraftRollbackFlowConfig.class, null, hours(2), hours(3), false);
        purgeFlowLogsAt(hours(28));
        cmReports(KraftMigrationStatus.PRE_MIGRATION);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(flowLogTable).isEmpty();
        assertThat(response.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE.name());
        assertThat(response.getRecommendedAction()).isEqualTo(MIGRATE.name());
        assertThat(response.isKraftMigrationRequired()).isTrue();
    }

    @Test
    void migrationSucceededThenRollbackSucceededAfterRetentionIsTriggerableWhenCmCleanedUpTheMigrationFlags() {
        runMigrationChain(0, false);
        runFlow("rollbackFlowId", MigrateZookeeperToKraftRollbackFlowConfig.class, null, hours(2), hours(3), false);
        purgeFlowLogsAt(hours(28));
        cmReports(KraftMigrationStatus.ZOOKEEPER_INSTALLED);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(flowLogTable).isEmpty();
        assertThat(response.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE.name());
        assertThat(response.getRecommendedAction()).isEqualTo(MIGRATE.name());
    }

    @Test
    void migrationFailedThenRollbackSucceededWithinRetentionComesFromCm() {
        runMigrationChain(0, true);
        runFlow("rollbackFlowId", MigrateZookeeperToKraftRollbackFlowConfig.class, null, hours(2), hours(3), false);
        purgeFlowLogsAt(hours(20));
        cmReports(KraftMigrationStatus.PRE_MIGRATION);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(response.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE.name());
    }

    // The successful rollback is purged after 24h, but the failed migration flow is kept for 14 days and becomes the newest Kraft flow
    @Test
    void migrationFailedThenRollbackSucceededAfterRollbackPurgedDoesNotFlipBackToMigrationFailed() {
        runMigrationChain(0, true);
        runFlow("rollbackFlowId", MigrateZookeeperToKraftRollbackFlowConfig.class, null, hours(2), hours(3), false);
        purgeFlowLogsAt(hours(28));
        cmReports(KraftMigrationStatus.PRE_MIGRATION);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(flowLogTable).extracting(FlowLog::getFlowId).containsOnly("migrationFlowId");
        assertThat(response.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE.name());
    }

    // SALT_UPDATE_FAILED also maps to UPDATE_FAILED, but it does not belong to the failed Kraft migration
    @Test
    void migrationFailedThenRollbackSucceededThenUnrelatedFlowFailedAfterRollbackPurgedDoesNotResurrectMigrationFailure() {
        runMigrationChain(0, true);
        runFlow("rollbackFlowId", MigrateZookeeperToKraftRollbackFlowConfig.class, null, hours(2), hours(3), false);
        purgeFlowLogsAt(hours(28));
        stackStatus = DetailedStackStatus.SALT_UPDATE_FAILED;
        runFlow("saltUpdateFlowId", SaltUpdateFlowConfig.class, null, hours(29), hours(30), true);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(response.getKraftMigrationStatus()).isEqualTo(NOT_APPLICABLE.name());
        verifyNoInteractions(clusterKraftMigrationStatusService);
    }

    @Test
    void migrationFailedThenRollbackSucceededAfterFailedRetentionComesFromCm() {
        runMigrationChain(0, true);
        runFlow("rollbackFlowId", MigrateZookeeperToKraftRollbackFlowConfig.class, null, hours(2), hours(3), false);
        purgeFlowLogsAt(hours(2 + FAILED_RETENTION_HOURS + 1));
        cmReports(KraftMigrationStatus.PRE_MIGRATION);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(flowLogTable).isEmpty();
        assertThat(response.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE.name());
    }

    @Test
    void migrationFailedThenRollbackFailedWhileStackIsFailedIsNotApplicable() {
        stackStatus = DetailedStackStatus.ROLLBACK_ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
        runMigrationChain(0, true);
        runFlow("rollbackFlowId", MigrateZookeeperToKraftRollbackFlowConfig.class, null, hours(2), hours(3), true);
        purgeFlowLogsAt(hours(48));

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(response.getKraftMigrationStatus()).isEqualTo(NOT_APPLICABLE.name());
        verifyNoInteractions(clusterKraftMigrationStatusService);
    }

    @Test
    void finalizationRunningComesFromFlow() {
        stackStatus = DetailedStackStatus.FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;
        runMigrationChain(0, false);
        startFlow("finalizationFlowId", MigrateZookeeperToKraftFinalizationFlowConfig.class, null, hours(30));
        purgeFlowLogsAt(hours(31));

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(response.getKraftMigrationStatus()).isEqualTo(FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS.name());
        verifyNoInteractions(clusterKraftMigrationStatusService);
    }

    @Test
    void finalizationSucceededComesFromCm() {
        runMigrationChain(0, false);
        runFlow("finalizationFlowId", MigrateZookeeperToKraftFinalizationFlowConfig.class, null, hours(2), hours(3), false);
        purgeFlowLogsAt(hours(4));
        cmReports(KraftMigrationStatus.KRAFT_INSTALLED);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(flowLogTable).isNotEmpty();
        assertThat(response.getKraftMigrationStatus()).isEqualTo(FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE.name());
        assertThat(response.getRecommendedAction()).isEqualTo(NO_ACTION.name());
    }

    @Test
    void finalizationFailedWhileStackIsFailedIsNotApplicable() {
        stackStatus = DetailedStackStatus.FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
        runMigrationChain(0, false);
        runFlow("finalizationFlowId", MigrateZookeeperToKraftFinalizationFlowConfig.class, null, hours(2), hours(3), true);
        purgeFlowLogsAt(hours(48));

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(response.getKraftMigrationStatus()).isEqualTo(NOT_APPLICABLE.name());
        verifyNoInteractions(clusterKraftMigrationStatusService);
    }

    // The CM finalization command clears the KRaft migration flag at its end, so a failed finalization leaves BROKERS_IN_KRAFT
    @Test
    void finalizationFailedThenStackRecoveredIsRestartableWithinFailedRetention() {
        runMigrationChain(0, false);
        runFlow("finalizationFlowId", MigrateZookeeperToKraftFinalizationFlowConfig.class, null, hours(2), hours(3), true);
        purgeFlowLogsAt(hours(48));
        cmReports(KraftMigrationStatus.BROKERS_IN_KRAFT);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(flowLogTable).extracting(FlowLog::getFlowId).containsOnly("finalizationFlowId");
        assertThat(response.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE.name());
        assertThat(response.getRecommendedAction()).isEqualTo(FINALIZE.name());
    }

    @Test
    void finalizationFailedThenStackRecoveredIsRestartableAfterFailedRetention() {
        runMigrationChain(0, false);
        runFlow("finalizationFlowId", MigrateZookeeperToKraftFinalizationFlowConfig.class, null, hours(2), hours(3), true);
        purgeFlowLogsAt(hours(3 + FAILED_RETENTION_HOURS + 1));
        cmReports(KraftMigrationStatus.BROKERS_IN_KRAFT);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(flowLogTable).isEmpty();
        assertThat(response.getKraftMigrationStatus()).isEqualTo(ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE.name());
        assertThat(response.getRecommendedAction()).isEqualTo(FINALIZE.name());
    }

    @Test
    void rollbackSkippedOnFinalizedClusterComesFromCm() {
        runMigrationChain(0, false);
        runFlow("finalizationFlowId", MigrateZookeeperToKraftFinalizationFlowConfig.class, null, hours(2), hours(3), false);
        runFlow("rollbackFlowId", MigrateZookeeperToKraftRollbackFlowConfig.class, null, hours(4), hours(5), false);
        cmReports(KraftMigrationStatus.KRAFT_INSTALLED);

        KraftMigrationStatusResponse response = underTest.getKraftMigrationStatusResponse(stack);

        assertThat(response.getKraftMigrationStatus()).isEqualTo(FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE.name());
    }

    private void cmReports(KraftMigrationStatus kraftMigrationStatus) {
        lenient().when(clusterKraftMigrationStatusService.getKraftMigrationStatus()).thenReturn(kraftMigrationStatus);
    }

    private void runMigrationChain(long start, boolean migrationFails) {
        runFlow("configurationFlowId", MigrateZookeeperToKraftConfigurationFlowConfig.class, MIGRATION_CHAIN_ID, start, start + hours(1) / 2, false);
        runFlow("upscaleFlowId", ClusterUpscaleFlowConfig.class, MIGRATION_CHAIN_ID, start + hours(1) / 2, start + hours(1), false);
        runFlow("migrationFlowId", MigrateZookeeperToKraftMigrationFlowConfig.class, MIGRATION_CHAIN_ID, start + hours(1), start + hours(2),
                migrationFails);
    }

    private void startFlow(String flowId, Class<?> flowConfig, String flowChainId, long start) {
        flowLogTable.add(flowLog(flowId, flowConfig, flowChainId, start, null, "INIT_STATE", StateStatus.PENDING, false));
    }

    // A finalized flow: init row, optional FAILED row, final row; finalize sets endTime on the last row (FlowLogDBService.finalize)
    private void runFlow(String flowId, Class<?> flowConfig, String flowChainId, long start, long end, boolean failed) {
        flowLogTable.add(flowLog(flowId, flowConfig, flowChainId, start, start + 1, "INIT_STATE", StateStatus.SUCCESSFUL, true));
        if (failed) {
            flowLogTable.add(flowLog(flowId, flowConfig, flowChainId, end - 1, end, "FAILED_STATE", StateStatus.FAILED, true));
        }
        flowLogTable.add(flowLog(flowId, flowConfig, flowChainId, end, end, FlowConstants.FINISHED_STATE, StateStatus.SUCCESSFUL, true));
    }

    private FlowLog flowLog(String flowId, Class<?> flowConfig, String flowChainId, long created, Long endTime, String state, StateStatus stateStatus,
            boolean finalized) {
        FlowLog flowLog = new FlowLog();
        flowLog.setResourceId(STACK_ID);
        flowLog.setFlowId(flowId);
        flowLog.setFlowChainId(flowChainId);
        flowLog.setFlowType(ClassValue.of(flowConfig));
        flowLog.setCreated(T0 + created);
        flowLog.setEndTime(endTime == null ? null : T0 + endTime);
        flowLog.setCurrentState(state);
        flowLog.setStateStatus(stateStatus);
        flowLog.setFinalized(finalized);
        return flowLog;
    }

    // Mirrors FlowCleanupJob.purgeFinalisedFlowLogs -> FlowLogRepository.purgeFinalizedSuccessfulFlowLogs / purgeFinalizedFailedFlowLogs
    private void purgeFlowLogsAt(long now) {
        long successfulBound = T0 + now - hours(SUCCESSFUL_RETENTION_HOURS);
        Set<String> failedFlowIdsForSuccessfulPurge = failedFlowIds(successfulBound);
        flowLogTable.removeIf(purgeable(successfulBound).and(flowLog -> !failedFlowIdsForSuccessfulPurge.contains(flowLog.getFlowId())));
        long failedBound = T0 + now - hours(FAILED_RETENTION_HOURS);
        Set<String> failedFlowIdsForFailedPurge = failedFlowIds(failedBound);
        flowLogTable.removeIf(purgeable(failedBound).and(flowLog -> failedFlowIdsForFailedPurge.contains(flowLog.getFlowId())));
    }

    private Set<String> failedFlowIds(long endTimeBound) {
        return flowLogTable.stream()
                .filter(purgeable(endTimeBound))
                .filter(flowLog -> StateStatus.FAILED == flowLog.getStateStatus())
                .map(FlowLog::getFlowId)
                .collect(Collectors.toSet());
    }

    private Predicate<FlowLog> purgeable(long endTimeBound) {
        return flowLog -> Boolean.TRUE.equals(flowLog.getFinalized()) && flowLog.getEndTime() != null && flowLog.getEndTime() <= endTimeBound;
    }

    private void mockFlowLogStoreQueries() {
        FlowChainLog migrationChain = new FlowChainLog(MIGRATION_CHAIN_TYPE, MIGRATION_CHAIN_ID, null, "", "", "");
        lenient().when(flowLogDBService.getLastFlowLog(STACK_ID)).thenAnswer(invocation -> flowLogsCreatedDesc(flowLog -> true).stream().findFirst());
        // Mirrors FlowLogRepository.findAllRunningFlowLogByResourceId, which looks for the PENDING rows
        lenient().when(flowLogDBService.findAllRunningFlowsByResourceId(STACK_ID)).thenAnswer(invocation -> flowLogTable.stream()
                .filter(flowLog -> StateStatus.PENDING == flowLog.getStateStatus())
                .map(flowLog -> runningFlow(flowLog.getFlowId(), flowLog.getCreated()))
                .collect(Collectors.toSet()));
        lenient().when(flowLogDBService.findFirstByFlowIdOrderByCreatedDesc(anyString())).thenAnswer(invocation ->
                flowLogsCreatedDesc(flowLog -> invocation.getArgument(0).equals(flowLog.getFlowId())).stream().findFirst());
        lenient().when(flowChainLogService.findFirstByFlowChainIdOrderByCreatedDesc(MIGRATION_CHAIN_ID)).thenReturn(Optional.of(migrationChain));
        lenient().when(flowChainLogService.collectRelatedFlowChains(migrationChain)).thenReturn(List.of(migrationChain));
        lenient().when(flowChainLogService.hasEventInFlowChainQueue(anyList())).thenAnswer(invocation -> migrationChainHasQueuedEvents);
        lenient().when(flowLogDBService.getFlowLogsByFlowIdsCreatedDesc(anySet(), any(Pageable.class))).thenAnswer(invocation -> {
            Set<String> flowIds = invocation.getArgument(0);
            Pageable pageable = invocation.getArgument(1);
            return new PageImpl<>(flowLogsCreatedDesc(flowLog -> flowIds.contains(flowLog.getFlowId())).stream()
                    .limit(pageable.getPageSize())
                    .toList());
        });
    }

    private static FlowLogIdWithTypeAndTimestamp runningFlow(String flowId, long created) {
        return new FlowLogIdWithTypeAndTimestamp() {
            @Override
            public String getFlowId() {
                return flowId;
            }

            @Override
            public ClassValue getFlowType() {
                return null;
            }

            @Override
            public Long getCreated() {
                return created;
            }
        };
    }

    private List<FlowLog> flowLogsCreatedDesc(Predicate<FlowLog> filter) {
        return flowLogTable.stream()
                .filter(filter)
                .sorted(Comparator.comparingLong(FlowLog::getCreated).reversed())
                .toList();
    }

    private static long hours(long hours) {
        return Duration.ofHours(hours).toMillis();
    }
}
