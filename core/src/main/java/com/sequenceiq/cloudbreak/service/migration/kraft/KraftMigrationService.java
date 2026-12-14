package com.sequenceiq.cloudbreak.service.migration.kraft;

import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_VALIDATION_IN_PROGRESS;

import java.util.List;
import java.util.Optional;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.cluster.status.KraftMigrationAction;
import com.sequenceiq.cloudbreak.cluster.status.KraftMigrationStatus;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.service.cluster.ClusterApiConnectors;
import com.sequenceiq.cloudbreak.service.validation.ZookeeperToKraftMigrationValidator;
import com.sequenceiq.distrox.api.v1.distrox.model.KraftMigrationStatusResponse;
import com.sequenceiq.distrox.api.v1.distrox.model.cluster.kraft.KraftMigrationOperationStatus;

@Service
public class KraftMigrationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(KraftMigrationService.class);

    @Inject
    private ClusterApiConnectors clusterApiConnectors;

    @Inject
    private ZookeeperToKraftMigrationValidator zookeeperToKraftMigrationValidator;

    @Inject
    private KraftMigrationOperationStatusFactory migrationOperationStatusFactory;

    public KraftMigrationStatus getKraftMigrationStatus(StackDto stack) {
        String crn = stack.getResourceCrn();
        LOGGER.info("Getting KRaft migration status for stack with {} CRN", crn);
        boolean kraftMigrationSupported = zookeeperToKraftMigrationValidator.isKraftMigrationStatusSupported(stack, stack.getAccountId());
        return getKraftMigrationStatus(stack, kraftMigrationSupported);
    }

    public void alignKafkaBrokerMetadataStore(StackDto stack) {
        LOGGER.info("Aligning the Kafka broker metadata store of the role config groups for stack with {} CRN", stack.getResourceCrn());
        clusterApiConnectors.getConnector(stack).clusterModificationService().alignKafkaBrokerMetadataStore(stack);
    }

    public KraftMigrationStatusResponse getKraftMigrationStatusResponse(StackDto stack) {
        String crn = stack.getResourceCrn();
        LOGGER.info("Getting KRaft migration status response for stack with {} CRN", crn);
        boolean kraftMigrationSupported = zookeeperToKraftMigrationValidator.isKraftMigrationStatusSupported(stack, stack.getAccountId());
        KraftMigrationOperationStatus migrationOperationStatus = getKraftMigrationOperationStatus(stack, kraftMigrationSupported);

        KraftMigrationAction recommendedAction = getKraftMigrationAction(stack, kraftMigrationSupported, migrationOperationStatus);
        boolean kraftMigrationRequired = recommendedAction == KraftMigrationAction.MIGRATE;
        if (migrationOperationStatus == KraftMigrationOperationStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE && !kraftMigrationRequired) {
            migrationOperationStatus = KraftMigrationOperationStatus.NOT_APPLICABLE;
        }
        LOGGER.debug("kraftMigrationSupported: {}, kraftMigrationOperationStatus based on cluster configs: {}, recommendedAction: {}",
                kraftMigrationSupported, migrationOperationStatus, recommendedAction);
        return new KraftMigrationStatusResponse(migrationOperationStatus.name(), recommendedAction.name(), kraftMigrationRequired);
    }

    private KraftMigrationOperationStatus getKraftMigrationOperationStatus(StackDto stack, boolean kraftMigrationSupported) {
        Optional<KraftMigrationOperationStatus> migrationOperationStatusOpt = migrationOperationStatusFactory.getStatusFromFlowInformation(stack);
        KraftMigrationOperationStatus migrationOperationStatus;
        if (migrationOperationStatusOpt.isPresent()) {
            migrationOperationStatus = migrationOperationStatusOpt.get();
        } else {
            LOGGER.debug("There is no Kraft migration flow information, getting info from the cluster.");
            KraftMigrationStatus kraftMigrationStatus = getKraftMigrationStatus(stack, kraftMigrationSupported);
            LOGGER.info("Calculating status based on cluster configs migration status: {}", kraftMigrationStatus);
            migrationOperationStatus = migrationOperationStatusFactory.getStatusFromClusterKRaftMigrationStatus(kraftMigrationStatus);
            migrationOperationStatus = getStatusIfKraftInstancesFailed(stack, kraftMigrationStatus, migrationOperationStatus);
        }
        return migrationOperationStatus;
    }

    // A failed KRaft upscale leaves the stack available, but the migration can be started only after the failed KRaft nodes are repaired or removed.
    // The migration flow chain configures the KRaft migration before it upscales the KRaft nodes, so the migration failed only in PRE_MIGRATION.
    // In ZOOKEEPER_INSTALLED no migration was started, e.g. a manual KRaft upscale failed, so the migration is not applicable until the repair.
    private KraftMigrationOperationStatus getStatusIfKraftInstancesFailed(StackDto stack, KraftMigrationStatus kraftMigrationStatus,
            KraftMigrationOperationStatus migrationOperationStatus) {
        if (migrationOperationStatus == KraftMigrationOperationStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE) {
            List<String> failedKraftInstances = zookeeperToKraftMigrationValidator.getFailedKraftInstances(stack);
            if (!failedKraftInstances.isEmpty()) {
                KraftMigrationOperationStatus statusWithFailedKraftInstances = kraftMigrationStatus == KraftMigrationStatus.PRE_MIGRATION
                        ? KraftMigrationOperationStatus.ZOOKEEPER_TO_KRAFT_MIGRATION_FAILED
                        : KraftMigrationOperationStatus.NOT_APPLICABLE;
                LOGGER.info("The Kraft migration is not triggerable, because the following KRaft nodes have failed: {}. Cluster migration status: {}, "
                        + "operation status: {}", failedKraftInstances, kraftMigrationStatus, statusWithFailedKraftInstances);
                return statusWithFailedKraftInstances;
            }
        }
        return migrationOperationStatus;
    }

    private KraftMigrationStatus getKraftMigrationStatus(StackDto stack, boolean kraftMigrationSupported) {
        KraftMigrationStatus kraftMigrationStatus = KraftMigrationStatus.NOT_APPLICABLE;
        boolean clusterSideMigrationStatusCheckTriggerable = stack.getStatus().isAvailable() || isKraftMigrationValidationInProgress(stack);
        if (kraftMigrationSupported && clusterSideMigrationStatusCheckTriggerable) {
            kraftMigrationStatus = clusterApiConnectors.getConnector(stack).clusterKraftMigrationStatusService().getKraftMigrationStatus();
            LOGGER.info("Kraft migration status based on the actual Cluster configs: {}", kraftMigrationStatus);
        }
        return kraftMigrationStatus;
    }

    // The migration flow sets this in progress status before it validates the KRaft migration status of the cluster
    private boolean isKraftMigrationValidationInProgress(StackDto stack) {
        return ZOOKEEPER_TO_KRAFT_MIGRATION_VALIDATION_IN_PROGRESS == stack.getStack().getDetailedStatus();
    }

    private KraftMigrationAction getKraftMigrationAction(StackDto stack, boolean kraftMigrationSupported,
            KraftMigrationOperationStatus kraftMigrationStatus) {
        if (!kraftMigrationSupported) {
            return KraftMigrationAction.NO_ACTION;
        }

        return switch (kraftMigrationStatus) {
            case ZOOKEEPER_TO_KRAFT_MIGRATION_TRIGGERABLE ->
                    zookeeperToKraftMigrationValidator.isZookeeperToKRaftMigrationSupportedForRuntimeVersion(stack)
                            ? KraftMigrationAction.MIGRATE : KraftMigrationAction.NO_ACTION;
            case ZOOKEEPER_TO_KRAFT_MIGRATION_COMPLETE -> KraftMigrationAction.FINALIZE;
            default -> KraftMigrationAction.NO_ACTION;
        };
    }

}
