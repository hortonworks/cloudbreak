package com.sequenceiq.cloudbreak.service.migration.kraft;

import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.INSTALLING_KRAFT_SERVICE_FOR_MIGRATION_IN_PROGRESS;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.NOT_APPLICABLE;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ROLLBACK_ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ROLLBACK_ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus;
import com.sequenceiq.cloudbreak.cluster.status.KraftMigrationStatus;
import com.sequenceiq.cloudbreak.core.flow2.chain.MigrateZookeeperToKraftFlowEventChainFactory;
import com.sequenceiq.cloudbreak.core.flow2.chain.UpscaleFlowEventChainFactory;
import com.sequenceiq.cloudbreak.core.flow2.cluster.downscale.ClusterDownscaleFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.java.SetDefaultJavaVersionFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.migration.kraft.config.MigrateZookeeperToKraftConfigurationFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.migration.kraft.config.MigrateZookeeperToKraftFinalizationFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.migration.kraft.config.MigrateZookeeperToKraftMigrationFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.migration.kraft.config.MigrateZookeeperToKraftRollbackFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.skumigration.SkuMigrationFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.upscale.ClusterUpscaleFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.stack.downscale.StackDownscaleConfig;
import com.sequenceiq.cloudbreak.core.flow2.stack.sync.StackSyncFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.stack.termination.StackTerminationFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.stack.update.loadbalancer.StackLoadBalancerUpdateFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.stack.upscale.StackUpscaleConfig;
import com.sequenceiq.cloudbreak.core.flow2.validate.datalake.config.DatalakeReachabilityValidationFlowConfig;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus;
import com.sequenceiq.flow.core.FlowConstants;
import com.sequenceiq.flow.domain.ClassValue;
import com.sequenceiq.flow.domain.FlowChainLog;
import com.sequenceiq.flow.domain.FlowLog;
import com.sequenceiq.flow.domain.FlowLogIdWithTypeAndTimestamp;
import com.sequenceiq.flow.domain.StateStatus;
import com.sequenceiq.flow.service.flowlog.FlowChainLogService;
import com.sequenceiq.flow.service.flowlog.FlowLogDBService;

@ExtendWith(MockitoExtension.class)
class KraftMigrationOperationStatusFactoryTest {

    private static final long STACK_ID = 1L;

    private static final String FLOW_ID = "flowId";

    private static final String MIGRATION_CHAIN_ID = "migrationChainId";

    private static final String UPSCALE_CHAIN_ID = "upscaleChainId";

    private static final FlowChainLog MIGRATION_CHAIN = new FlowChainLog(MigrateZookeeperToKraftFlowEventChainFactory.class.getSimpleName(),
            MIGRATION_CHAIN_ID, null, "", "", "");

    private static final FlowChainLog NESTED_UPSCALE_CHAIN = new FlowChainLog("MigrateZookeeperToKraftFlowEventChainFactory/UpscaleFlowEventChainFactory",
            UPSCALE_CHAIN_ID, MIGRATION_CHAIN_ID, "", "", "");

    @Mock
    private FlowLogDBService flowLogDBService;

    @Mock
    private FlowChainLogService flowChainLogService;

    @Mock
    private StackDto stackDto;

    @InjectMocks
    private KraftMigrationOperationStatusFactory underTest;

    @BeforeEach
    void setUp() {
        lenient().when(stackDto.getId()).thenReturn(STACK_ID);
    }

    @ParameterizedTest
    @EnumSource(KraftMigrationStatus.class)
    void testGetStatusFromClusterKRaftMigrationStatus(KraftMigrationStatus kraftMigrationStatus) {
        KraftMigrationOperationStatus result = underTest.getStatusFromClusterKRaftMigrationStatus(kraftMigrationStatus);

        KraftMigrationOperationStatus expected = switch (kraftMigrationStatus) {
            case ZOOKEEPER_INSTALLED, PRE_MIGRATION -> ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE;
            case BROKERS_IN_MIGRATION -> ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
            case KRAFT_INSTALLED -> FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE;
            case BROKERS_IN_KRAFT -> ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE;
            default -> NOT_APPLICABLE;
        };
        assertEquals(expected, result);
    }

    @Test
    void testMigrationOperationStatusValuesShouldBeInDetailedStackStatusExceptExtremalStatuses() {
        Set<KraftMigrationOperationStatus> nonStackStatusRelevantStatues = Set.of(NOT_APPLICABLE, ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE);
        Arrays.stream(KraftMigrationOperationStatus.values())
                .filter(status -> !nonStackStatusRelevantStatues.contains(status))
                .forEach(status ->
                        assertEquals(status.name(), DetailedStackStatus.valueOf(status.name()).name()));
    }

    @Test
    void testNoFlowLogComesFromTheCluster() {
        when(flowLogDBService.getLastFlowLog(STACK_ID)).thenReturn(Optional.empty());

        assertThat(underTest.getStatusFromFlowInformation(stackDto)).isEmpty();
        verifyNoInteractions(flowChainLogService);
    }

    @ParameterizedTest(name = "{0} with finalized={1} and failed={2} should result in {3}")
    @MethodSource("standaloneFlowStatusParameters")
    void testGetStatusFromStandaloneKraftFlow(Class<?> flowConfigClass, boolean finalized, boolean failed, KraftMigrationOperationStatus expectedStatus) {
        mockLastFlow(lastFlowLog(flowConfigClass, null, finalized, failed));

        assertEquals(expectedStatus, underTest.getStatusFromFlowInformation(stackDto).orElse(null));
        verifyNoInteractions(flowChainLogService);
    }

    @ParameterizedTest(name = "{0} with finalized={1} and failed={2} should result in {3}")
    @MethodSource("migrationFlowChainStatusParameters")
    void testGetStatusFromFlowOfTheMigrationFlowChain(Class<?> flowConfigClass, boolean finalized, boolean failed,
            KraftMigrationOperationStatus expectedStatus) {
        mockLastFlow(lastFlowLog(flowConfigClass, MIGRATION_CHAIN_ID, finalized, failed));
        mockRelatedFlowChains(MIGRATION_CHAIN_ID, MIGRATION_CHAIN, NESTED_UPSCALE_CHAIN);

        assertEquals(expectedStatus, underTest.getStatusFromFlowInformation(stackDto).orElse(null));
    }

    // The FAILED row is followed by the rows of the failure state, so the last row of a failing flow is not the FAILED one
    @ParameterizedTest(name = "Last log {0} but previous log failed should result in {1}")
    @MethodSource("previousLogFailedParameters")
    void testGetStatusFromFlowInformationWhenPreviousLogFailed(Class<?> flowConfigClass, KraftMigrationOperationStatus expectedStatus) {
        FlowLog lastLog = flowLog(flowConfigClass, FLOW_ID, MIGRATION_CHAIN_ID, false, "FAILURE_HANDLING_STATE", StateStatus.PENDING, 200L);
        FlowLog previousLog = flowLog(flowConfigClass, FLOW_ID, MIGRATION_CHAIN_ID, false, "FAILED_STATE", StateStatus.SUCCESSFUL, 100L);
        FlowLog failedLog = flowLog(flowConfigClass, FLOW_ID, MIGRATION_CHAIN_ID, false, "RUNNING_STATE", StateStatus.FAILED, 90L);
        mockLastFlow(lastLog, previousLog, failedLog);
        mockRelatedFlowChains(MIGRATION_CHAIN_ID, MIGRATION_CHAIN, NESTED_UPSCALE_CHAIN);

        assertThat(underTest.getStatusFromFlowInformation(stackDto)).contains(expectedStatus);
    }

    @Test
    void testFinalizedFlowOutsideOfAFlowChainNeedsNoFurtherLookup() {
        mockLastFlow(lastFlowLog(MigrateZookeeperToKraftFinalizationFlowConfig.class, null, true, false));

        assertThat(underTest.getStatusFromFlowInformation(stackDto)).isEmpty();
        verify(flowLogDBService).findAllRunningFlowsByResourceId(STACK_ID);
        verify(flowLogDBService).getLastFlowLog(STACK_ID);
        verifyNoMoreInteractions(flowLogDBService);
        verifyNoInteractions(flowChainLogService);
    }

    // The flow engine checks the trigger condition before the running flows, and finalizes the rejected request right away
    @Test
    void testRunningFlowIsUsedWhenARejectedRequestWroteANewerFlowLog() {
        FlowLog runningSyncLog = flowLog(StackSyncFlowConfig.class, FLOW_ID, UPSCALE_CHAIN_ID, false, "SYNC_STATE", StateStatus.PENDING, 100L);
        FlowLog rejectedRequestLog = flowLog(StackLoadBalancerUpdateFlowConfig.class, "rejectedFlowId", null, true, FlowConstants.FINISHED_STATE,
                StateStatus.SUCCESSFUL, 200L);
        mockLastFlow(runningSyncLog);
        lenient().when(flowLogDBService.getLastFlowLog(STACK_ID)).thenReturn(Optional.of(rejectedRequestLog));
        mockRelatedFlowChains(UPSCALE_CHAIN_ID, MIGRATION_CHAIN, NESTED_UPSCALE_CHAIN);

        assertThat(underTest.getStatusFromFlowInformation(stackDto)).contains(INSTALLING_KRAFT_SERVICE_FOR_MIGRATION_IN_PROGRESS);
        verify(flowLogDBService, never()).getLastFlowLog(STACK_ID);
    }

    // Only the termination flows can run in parallel with other flows
    @Test
    void testNewestRunningFlowIsUsed() {
        FlowLog rollbackLog = flowLog(MigrateZookeeperToKraftRollbackFlowConfig.class, FLOW_ID, null, false, "ROLLBACK_STATE", StateStatus.PENDING, 100L);
        FlowLog terminationLog = flowLog(StackTerminationFlowConfig.class, "terminationFlowId", null, false, "TERMINATION_STATE", StateStatus.PENDING,
                200L);
        when(flowLogDBService.findAllRunningFlowsByResourceId(STACK_ID))
                .thenReturn(Set.of(runningFlow(FLOW_ID, 100L), runningFlow("terminationFlowId", 200L)));
        lenient().when(flowLogDBService.findFirstByFlowIdOrderByCreatedDesc(FLOW_ID)).thenReturn(Optional.of(rollbackLog));
        when(flowLogDBService.findFirstByFlowIdOrderByCreatedDesc("terminationFlowId")).thenReturn(Optional.of(terminationLog));

        assertThat(underTest.getStatusFromFlowInformation(stackDto)).isEmpty();
    }

    @Test
    void testRunningFlowOutsideOfAFlowChainIsIgnored() {
        mockLastFlow(lastFlowLog(SetDefaultJavaVersionFlowConfig.class, null, false, false));

        assertThat(underTest.getStatusFromFlowInformation(stackDto)).isEmpty();
        verifyNoInteractions(flowChainLogService);
    }

    @Test
    void testRunningUpscaleOutsideOfTheMigrationFlowChainIsIgnored() {
        FlowChainLog upscaleChain = new FlowChainLog(UpscaleFlowEventChainFactory.class.getSimpleName(), UPSCALE_CHAIN_ID, null, "", "", "");
        mockLastFlow(lastFlowLog(StackUpscaleConfig.class, UPSCALE_CHAIN_ID, false, false));
        mockRelatedFlowChains(UPSCALE_CHAIN_ID, upscaleChain);

        assertThat(underTest.getStatusFromFlowInformation(stackDto)).isEmpty();
    }

    @Test
    void testRunningUpscaleOfTheNestedUpscaleFlowChainIsInstallingKraft() {
        mockLastFlow(lastFlowLog(StackUpscaleConfig.class, UPSCALE_CHAIN_ID, false, false));
        mockRelatedFlowChains(UPSCALE_CHAIN_ID, MIGRATION_CHAIN, NESTED_UPSCALE_CHAIN);

        assertThat(underTest.getStatusFromFlowInformation(stackDto)).contains(INSTALLING_KRAFT_SERVICE_FOR_MIGRATION_IN_PROGRESS);
    }

    @Test
    void testMigrationIsInProgressBetweenTheFlowsOfTheMigrationFlowChain() {
        mockLastFlow(lastFlowLog(MigrateZookeeperToKraftConfigurationFlowConfig.class, MIGRATION_CHAIN_ID, true, false));
        mockRelatedFlowChains(MIGRATION_CHAIN_ID, MIGRATION_CHAIN, NESTED_UPSCALE_CHAIN);
        when(flowChainLogService.hasEventInFlowChainQueue(List.of(MIGRATION_CHAIN, NESTED_UPSCALE_CHAIN))).thenReturn(true);

        assertThat(underTest.getStatusFromFlowInformation(stackDto)).contains(ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS);
    }

    @Test
    void testMigrationIsInProgressBetweenTheFlowsOfTheNestedUpscaleFlowChain() {
        mockLastFlow(lastFlowLog(StackUpscaleConfig.class, UPSCALE_CHAIN_ID, true, false));
        mockRelatedFlowChains(UPSCALE_CHAIN_ID, MIGRATION_CHAIN, NESTED_UPSCALE_CHAIN);
        when(flowChainLogService.hasEventInFlowChainQueue(List.of(MIGRATION_CHAIN, NESTED_UPSCALE_CHAIN))).thenReturn(true);

        assertThat(underTest.getStatusFromFlowInformation(stackDto)).contains(ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS);
    }

    @Test
    void testMigrationIsInProgressAfterTheDatalakeReachabilityValidationOfTheNestedUpscaleFlowChain() {
        mockLastFlow(lastFlowLog(DatalakeReachabilityValidationFlowConfig.class, UPSCALE_CHAIN_ID, true, false));
        mockRelatedFlowChains(UPSCALE_CHAIN_ID, MIGRATION_CHAIN, NESTED_UPSCALE_CHAIN);
        when(flowChainLogService.hasEventInFlowChainQueue(List.of(MIGRATION_CHAIN, NESTED_UPSCALE_CHAIN))).thenReturn(true);

        assertThat(underTest.getStatusFromFlowInformation(stackDto)).contains(ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS);
    }

    // The failed flow is finalized with a FINISHED row, and the dropped chain keeps its saved queue
    @Test
    void testFailedNestedUpscaleIsIgnoredAfterFlowFinalization() {
        FlowLog finishedLog = flowLog(StackUpscaleConfig.class, FLOW_ID, UPSCALE_CHAIN_ID, true, FlowConstants.FINISHED_STATE, StateStatus.SUCCESSFUL,
                200L);
        FlowLog failedLog = flowLog(StackUpscaleConfig.class, FLOW_ID, UPSCALE_CHAIN_ID, true, "UPSCALE_STATE", StateStatus.FAILED, 100L);
        mockLastFlow(finishedLog, failedLog);
        mockRelatedFlowChains(UPSCALE_CHAIN_ID, MIGRATION_CHAIN, NESTED_UPSCALE_CHAIN);
        when(flowChainLogService.hasEventInFlowChainQueue(anyList())).thenReturn(true);

        assertThat(underTest.getStatusFromFlowInformation(stackDto)).isEmpty();
    }

    @Test
    void testFinishedMigrationFlowChainIsIgnored() {
        mockLastFlow(lastFlowLog(MigrateZookeeperToKraftMigrationFlowConfig.class, MIGRATION_CHAIN_ID, true, false));
        mockRelatedFlowChains(MIGRATION_CHAIN_ID, MIGRATION_CHAIN, NESTED_UPSCALE_CHAIN);
        when(flowChainLogService.hasEventInFlowChainQueue(anyList())).thenReturn(false);

        assertThat(underTest.getStatusFromFlowInformation(stackDto)).isEmpty();
    }

    @Test
    void testCancelledFlowOfTheMigrationFlowChainIsIgnored() {
        mockLastFlow(flowLog(MigrateZookeeperToKraftConfigurationFlowConfig.class, FLOW_ID, MIGRATION_CHAIN_ID, true, FlowConstants.CANCELLED_STATE,
                StateStatus.SUCCESSFUL, 100L));

        assertThat(underTest.getStatusFromFlowInformation(stackDto)).isEmpty();
        verifyNoInteractions(flowChainLogService);
    }

    private FlowLog lastFlowLog(Class<?> flowConfigClass, String flowChainId, boolean finalized, boolean failed) {
        return flowLog(flowConfigClass, FLOW_ID, flowChainId, finalized, finalized ? FlowConstants.FINISHED_STATE : "RUNNING_STATE",
                failed ? StateStatus.FAILED : StateStatus.SUCCESSFUL, 100L);
    }

    private FlowLog flowLog(Class<?> flowConfigClass, String flowId, String flowChainId, boolean finalized, String currentState, StateStatus stateStatus,
            long created) {
        FlowLog flowLog = new FlowLog();
        flowLog.setFlowType(ClassValue.of(flowConfigClass));
        flowLog.setFlowId(flowId);
        flowLog.setFlowChainId(flowChainId);
        flowLog.setFinalized(finalized);
        flowLog.setCurrentState(currentState);
        flowLog.setStateStatus(stateStatus);
        flowLog.setCreated(created);
        return flowLog;
    }

    // A running flow is found by its PENDING row, a finalized flow is the last flow of the stack
    private void mockLastFlow(FlowLog... flowLogsOfLastFlowCreatedDesc) {
        FlowLog lastFlowLog = flowLogsOfLastFlowCreatedDesc[0];
        if (Boolean.TRUE.equals(lastFlowLog.getFinalized())) {
            when(flowLogDBService.getLastFlowLog(STACK_ID)).thenReturn(Optional.of(lastFlowLog));
        } else {
            when(flowLogDBService.findAllRunningFlowsByResourceId(STACK_ID)).thenReturn(Set.of(runningFlow(lastFlowLog.getFlowId(), lastFlowLog.getCreated())));
            when(flowLogDBService.findFirstByFlowIdOrderByCreatedDesc(lastFlowLog.getFlowId())).thenReturn(Optional.of(lastFlowLog));
        }
        lenient().when(flowLogDBService.getFlowLogsByFlowIdsCreatedDesc(Set.of(lastFlowLog.getFlowId()), PageRequest.of(0, 3)))
                .thenReturn(new PageImpl<>(List.of(flowLogsOfLastFlowCreatedDesc)));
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

    private void mockRelatedFlowChains(String flowChainId, FlowChainLog... relatedFlowChains) {
        FlowChainLog flowChain = Arrays.stream(relatedFlowChains)
                .filter(relatedFlowChain -> flowChainId.equals(relatedFlowChain.getFlowChainId()))
                .findFirst()
                .orElseThrow();
        lenient().when(flowChainLogService.findFirstByFlowChainIdOrderByCreatedDesc(flowChainId)).thenReturn(Optional.of(flowChain));
        lenient().when(flowChainLogService.collectRelatedFlowChains(flowChain)).thenReturn(List.of(relatedFlowChains));
    }

    private static Stream<Arguments> previousLogFailedParameters() {
        return Stream.of(
                Arguments.of(MigrateZookeeperToKraftConfigurationFlowConfig.class, ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(MigrateZookeeperToKraftMigrationFlowConfig.class, ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(MigrateZookeeperToKraftFinalizationFlowConfig.class, FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(MigrateZookeeperToKraftRollbackFlowConfig.class, ROLLBACK_ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(StackSyncFlowConfig.class, ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(StackUpscaleConfig.class, ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(ClusterUpscaleFlowConfig.class, ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(ClusterDownscaleFlowConfig.class, ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(StackDownscaleConfig.class, ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED)
        );
    }

    private static Stream<Arguments> standaloneFlowStatusParameters() {
        return Stream.of(
                // Finalization Flow
                Arguments.of(MigrateZookeeperToKraftFinalizationFlowConfig.class, false, true, FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(MigrateZookeeperToKraftFinalizationFlowConfig.class, true, true, null),
                Arguments.of(MigrateZookeeperToKraftFinalizationFlowConfig.class, true, false, null),
                Arguments.of(MigrateZookeeperToKraftFinalizationFlowConfig.class, false, false, FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS),

                // Rollback Flow
                Arguments.of(MigrateZookeeperToKraftRollbackFlowConfig.class, false, true, ROLLBACK_ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(MigrateZookeeperToKraftRollbackFlowConfig.class, true, true, null),
                Arguments.of(MigrateZookeeperToKraftRollbackFlowConfig.class, true, false, null),
                Arguments.of(MigrateZookeeperToKraftRollbackFlowConfig.class, false, false, ROLLBACK_ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS)
        );
    }

    // The chain queue is empty, so the finalized flows are not in the gap between the flows of the migration flow chain
    private static Stream<Arguments> migrationFlowChainStatusParameters() {
        return Stream.of(
                // Configuration Flow
                Arguments.of(MigrateZookeeperToKraftConfigurationFlowConfig.class, false, true, ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(MigrateZookeeperToKraftConfigurationFlowConfig.class, true, true, null),
                Arguments.of(MigrateZookeeperToKraftConfigurationFlowConfig.class, true, false, null),
                Arguments.of(MigrateZookeeperToKraftConfigurationFlowConfig.class, false, false, ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS),

                // Upscale Related Flows
                Arguments.of(StackSyncFlowConfig.class, false, true, ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(StackSyncFlowConfig.class, true, false, null),
                Arguments.of(StackSyncFlowConfig.class, false, false, INSTALLING_KRAFT_SERVICE_FOR_MIGRATION_IN_PROGRESS),
                Arguments.of(StackUpscaleConfig.class, false, true, ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(StackUpscaleConfig.class, true, false, null),
                Arguments.of(StackUpscaleConfig.class, false, false, INSTALLING_KRAFT_SERVICE_FOR_MIGRATION_IN_PROGRESS),
                Arguments.of(ClusterUpscaleFlowConfig.class, false, true, ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(ClusterUpscaleFlowConfig.class, true, true, null),
                Arguments.of(ClusterUpscaleFlowConfig.class, true, false, null),
                Arguments.of(ClusterUpscaleFlowConfig.class, false, false, INSTALLING_KRAFT_SERVICE_FOR_MIGRATION_IN_PROGRESS),
                Arguments.of(ClusterDownscaleFlowConfig.class, false, true, ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(ClusterDownscaleFlowConfig.class, true, false, null),
                Arguments.of(ClusterDownscaleFlowConfig.class, false, false, INSTALLING_KRAFT_SERVICE_FOR_MIGRATION_IN_PROGRESS),
                Arguments.of(StackDownscaleConfig.class, false, true, ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(StackDownscaleConfig.class, true, false, null),
                Arguments.of(StackDownscaleConfig.class, false, false, INSTALLING_KRAFT_SERVICE_FOR_MIGRATION_IN_PROGRESS),

                // Migration Flow
                Arguments.of(MigrateZookeeperToKraftMigrationFlowConfig.class, false, true, ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(MigrateZookeeperToKraftMigrationFlowConfig.class, true, true, null),
                Arguments.of(MigrateZookeeperToKraftMigrationFlowConfig.class, true, false, null),
                Arguments.of(MigrateZookeeperToKraftMigrationFlowConfig.class, false, false, ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS),

                // Other flows of the nested upscale flow chain
                Arguments.of(DatalakeReachabilityValidationFlowConfig.class, false, true, ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(DatalakeReachabilityValidationFlowConfig.class, true, false, null),
                Arguments.of(DatalakeReachabilityValidationFlowConfig.class, false, false, ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS),
                Arguments.of(SkuMigrationFlowConfig.class, false, true, ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED),
                Arguments.of(SkuMigrationFlowConfig.class, false, false, ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS)
        );
    }
}
