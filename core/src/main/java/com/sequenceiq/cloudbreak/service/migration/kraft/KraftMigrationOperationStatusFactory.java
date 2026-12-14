package com.sequenceiq.cloudbreak.service.migration.kraft;

import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.INSTALLING_KRAFT_SERVICE_FOR_MIGRATION_IN_PROGRESS;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.NOT_APPLICABLE;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ROLLBACK_ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ROLLBACK_ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ROLLBACK_ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;
import static com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.cluster.status.KraftMigrationStatus;
import com.sequenceiq.cloudbreak.core.flow2.chain.MigrateZookeeperToKraftFlowEventChainFactory;
import com.sequenceiq.cloudbreak.core.flow2.cluster.downscale.ClusterDownscaleFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.migration.kraft.config.MigrateZookeeperToKraftConfigurationFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.migration.kraft.config.MigrateZookeeperToKraftFinalizationFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.migration.kraft.config.MigrateZookeeperToKraftMigrationFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.migration.kraft.config.MigrateZookeeperToKraftRollbackFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.cluster.upscale.ClusterUpscaleFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.stack.downscale.StackDownscaleConfig;
import com.sequenceiq.cloudbreak.core.flow2.stack.sync.StackSyncFlowConfig;
import com.sequenceiq.cloudbreak.core.flow2.stack.upscale.StackUpscaleConfig;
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

@Component
public class KraftMigrationOperationStatusFactory {
    private static final List<ClassValue> RELATED_FLOW_CONFIGS = List.of(
            ClassValue.of(MigrateZookeeperToKraftFinalizationFlowConfig.class),
            ClassValue.of(MigrateZookeeperToKraftRollbackFlowConfig.class));

    private static final List<ClassValue> UPSCALE_RELATED_FLOW_CONFIGS = List.of(
            ClassValue.of(StackSyncFlowConfig.class),
            ClassValue.of(StackUpscaleConfig.class),
            ClassValue.of(ClusterUpscaleFlowConfig.class),
            ClassValue.of(ClusterDownscaleFlowConfig.class),
            ClassValue.of(StackDownscaleConfig.class));

    private static final String MIGRATION_FLOW_CHAIN_TYPE = MigrateZookeeperToKraftFlowEventChainFactory.class.getSimpleName();

    private static final Logger LOGGER = org.slf4j.LoggerFactory.getLogger(KraftMigrationOperationStatusFactory.class);

    // The failure handling of a flow adds the rows of the failure state and the finished state after the FAILED row
    private static final int NUMBER_OF_LOGS_TO_CHECK_FOR_FAILURE = 3;

    @Inject
    private FlowLogDBService flowLogDBService;

    @Inject
    private FlowChainLogService flowChainLogService;

    /**
     * The flow information is used only while a Kraft operation is running, including the gap between the flows of the migration flow chain.
     * Otherwise the cluster side is the source of truth, so the status does not depend on the retention of the finalized flow logs,
     * a manual change on the cluster is visible right away, and a failed operation can be restarted based on the state of the cluster.
     * A running Kraft operation is the last running flow of the stack, because only the termination flows can run in parallel with other flows.
     * The last flow log of the stack can belong to a request which was rejected by its trigger condition while another flow is running,
     * so it is used only when no flow is running, to find the gap between the flows of the migration flow chain.
     */
    public Optional<KraftMigrationOperationStatus> getStatusFromFlowInformation(StackDto stack) {
        Optional<FlowLog> lastFlowLog = getLastFlowLogOfRunningFlow(stack.getId()).or(() -> flowLogDBService.getLastFlowLog(stack.getId()));
        Optional<KraftMigrationOperationStatus> migrationStatus = lastFlowLog.flatMap(this::getStatusOfRunningKraftOperation);
        if (migrationStatus.isEmpty()) {
            LOGGER.info("No Kraft operation is running, the status should be calculated based on the cluster. The last flow log: {}",
                    lastFlowLog.orElse(null));
        }
        return migrationStatus;
    }

    private Optional<FlowLog> getLastFlowLogOfRunningFlow(Long stackId) {
        return flowLogDBService.findAllRunningFlowsByResourceId(stackId).stream()
                .max(Comparator.comparing(FlowLogIdWithTypeAndTimestamp::getCreated))
                .flatMap(runningFlow -> flowLogDBService.findFirstByFlowIdOrderByCreatedDesc(runningFlow.getFlowId()));
    }

    private Optional<KraftMigrationOperationStatus> getStatusOfRunningKraftOperation(FlowLog lastFlowLog) {
        Optional<KraftMigrationOperationStatus> migrationStatus = Optional.empty();
        boolean lastFlowLogFinalized = Optional.ofNullable(lastFlowLog.getFinalized()).orElse(false);
        if (!lastFlowLogFinalized && isKraftFlow(lastFlowLog)) {
            migrationStatus = Optional.of(getStatusFromFlowInformation(lastFlowLog, isFlowFailed(lastFlowLog)));
        } else if (lastFlowLogFinalized && isMigrationFlowChainContinuing(lastFlowLog)) {
            migrationStatus = Optional.of(getStatusFromFlowInformation(lastFlowLog, false));
        }
        migrationStatus.ifPresent(status -> LOGGER.info("A Kraft operation is running, the status is {} based on the last flow log: {}", status,
                lastFlowLog));
        return migrationStatus;
    }

    // The finalization and the rollback are standalone flows, the other flows run in the migration flow chain, which nests the upscale flow chain
    private boolean isKraftFlow(FlowLog flowLog) {
        return RELATED_FLOW_CONFIGS.contains(flowLog.getFlowType()) || !getMigrationFlowChains(flowLog).isEmpty();
    }

    // Between two flows of the migration flow chain the finished flow is finalized while the chain still has events in its queue.
    // The stack status does not tell it, e.g. the configuration flow sets AVAILABLE before the next flow starts.
    // A failed flow drops the chain, but the saved queue of the chain is kept.
    private boolean isMigrationFlowChainContinuing(FlowLog lastFlowLog) {
        if (FlowConstants.FINISHED_STATE.equals(lastFlowLog.getCurrentState())) {
            List<FlowChainLog> migrationFlowChains = getMigrationFlowChains(lastFlowLog);
            return !migrationFlowChains.isEmpty() && flowChainLogService.hasEventInFlowChainQueue(migrationFlowChains) && !isFlowFailed(lastFlowLog);
        }
        return false;
    }

    private List<FlowChainLog> getMigrationFlowChains(FlowLog flowLog) {
        List<FlowChainLog> relatedFlowChains = Optional.ofNullable(flowLog.getFlowChainId())
                .flatMap(flowChainLogService::findFirstByFlowChainIdOrderByCreatedDesc)
                .map(flowChainLogService::collectRelatedFlowChains)
                .orElse(List.of());
        boolean migrationFlowChain = relatedFlowChains.stream().anyMatch(flowChain -> MIGRATION_FLOW_CHAIN_TYPE.equals(flowChain.getFlowChainType()));
        return migrationFlowChain ? relatedFlowChains : List.of();
    }

    private boolean isFlowFailed(FlowLog lastFlowLog) {
        return flowLogDBService.getFlowLogsByFlowIdsCreatedDesc(Set.of(lastFlowLog.getFlowId()), PageRequest.of(0, NUMBER_OF_LOGS_TO_CHECK_FOR_FAILURE))
                .getContent()
                .stream()
                .anyMatch(log -> StateStatus.FAILED.equals(log.getStateStatus()));
    }

    @SuppressWarnings("checkstyle:CyclomaticComplexity")
    private KraftMigrationOperationStatus getStatusFromFlowInformation(FlowLog lastKnownFlowLog, boolean lastFlowFailed) {
        Class<?> flowType = Optional.ofNullable(lastKnownFlowLog.getFlowType()).map(ClassValue::getClassValue).orElse(null);
        boolean lastFlowLogFinalized = Optional.ofNullable(lastKnownFlowLog.getFinalized()).orElse(false);
        return switch (flowType) {
            case null -> NOT_APPLICABLE;

            case Class<?> c when c ==
                    MigrateZookeeperToKraftConfigurationFlowConfig.class && lastFlowFailed -> ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
            case Class<?> c when c ==
                    MigrateZookeeperToKraftConfigurationFlowConfig.class && lastFlowLogFinalized -> ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;
            case Class<?> c when c ==
                    MigrateZookeeperToKraftConfigurationFlowConfig.class -> ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;

            case Class<?> c when UPSCALE_RELATED_FLOW_CONFIGS.contains(ClassValue.of(c)) && lastFlowFailed -> ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
            case Class<?> c when UPSCALE_RELATED_FLOW_CONFIGS.contains(ClassValue.of(c)) && lastFlowLogFinalized -> ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;
            case Class<?> c when UPSCALE_RELATED_FLOW_CONFIGS.contains(ClassValue.of(c)) -> INSTALLING_KRAFT_SERVICE_FOR_MIGRATION_IN_PROGRESS;

            case Class<?> c when c ==
                    MigrateZookeeperToKraftMigrationFlowConfig.class && lastFlowFailed -> ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
            case Class<?> c when c ==
                    MigrateZookeeperToKraftMigrationFlowConfig.class && lastFlowLogFinalized -> ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE;
            case Class<?> c when c ==
                    MigrateZookeeperToKraftMigrationFlowConfig.class -> ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;

            case Class<?> c when c ==
                    MigrateZookeeperToKraftFinalizationFlowConfig.class && lastFlowFailed -> FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
            case Class<?> c when c ==
                    MigrateZookeeperToKraftFinalizationFlowConfig.class && lastFlowLogFinalized -> FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE;
            case Class<?> c when c ==
                    MigrateZookeeperToKraftFinalizationFlowConfig.class -> FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;

            case Class<?> c when c ==
                    MigrateZookeeperToKraftRollbackFlowConfig.class && lastFlowFailed -> ROLLBACK_ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
            case Class<?> c when c ==
                    MigrateZookeeperToKraftRollbackFlowConfig.class && lastFlowLogFinalized -> ROLLBACK_ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE;
            case Class<?> c when c ==
                    MigrateZookeeperToKraftRollbackFlowConfig.class -> ROLLBACK_ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;

            // Other flows of the migration flow chain, e.g. the Data Lake reachability validation of the nested upscale flow chain
            default -> lastFlowFailed ? ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED : ZOOKEEPER_TO_KRAFT_MIGRATION_IN_PROGRESS;
        };
    }

    public KraftMigrationOperationStatus getStatusFromClusterKRaftMigrationStatus(KraftMigrationStatus kraftMigrationStatus) {
        return switch (kraftMigrationStatus) {
            // Without a running migration flow PRE_MIGRATION means the migration can be (re)started, e.g. the CM rollback keeps the KRaft migration flag
            case ZOOKEEPER_INSTALLED, PRE_MIGRATION -> ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE;
            // Without a running migration flow the CM migration command failed midway, it can be continued only after a rollback
            case BROKERS_IN_MIGRATION -> ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED;
            case KRAFT_INSTALLED -> FINALIZE_ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE;
            case BROKERS_IN_KRAFT -> ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE;
            default -> NOT_APPLICABLE;
        };
    }
}
