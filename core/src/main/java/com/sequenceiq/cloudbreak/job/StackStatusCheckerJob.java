package com.sequenceiq.cloudbreak.job;

import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.STOPPED;
import static com.sequenceiq.cloudbreak.util.Benchmark.measure;
import static java.util.stream.Collectors.toSet;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import jakarta.inject.Inject;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceStatus;
import com.sequenceiq.cloudbreak.cluster.api.ClusterApi;
import com.sequenceiq.cloudbreak.cluster.status.ExtendedHostStatuses;
import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.job.statuscheck.StackObservation;
import com.sequenceiq.cloudbreak.job.statuscheck.StackObserver;
import com.sequenceiq.cloudbreak.job.statuscheck.StackStatusDecider;
import com.sequenceiq.cloudbreak.job.statuscheck.StackStatusWriter;
import com.sequenceiq.cloudbreak.logger.MdcContextInfoProvider;
import com.sequenceiq.cloudbreak.metrics.MetricsClient;
import com.sequenceiq.cloudbreak.quartz.statuschecker.job.StatusCheckerJob;
import com.sequenceiq.cloudbreak.quartz.statuschecker.service.StatusCheckerJobService;
import com.sequenceiq.cloudbreak.service.cluster.ClusterApiConnectors;
import com.sequenceiq.cloudbreak.service.cluster.ClusterService;
import com.sequenceiq.cloudbreak.service.cluster.flow.ClusterOperationService;
import com.sequenceiq.cloudbreak.service.stack.InstanceMetaDataService;
import com.sequenceiq.cloudbreak.service.stack.StackDtoService;
import com.sequenceiq.cloudbreak.service.stack.flow.InstanceSyncState;
import com.sequenceiq.cloudbreak.service.stack.flow.StackSyncService;
import com.sequenceiq.cloudbreak.service.stack.flow.SyncConfig;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;
import com.sequenceiq.cloudbreak.view.StackView;
import com.sequenceiq.flow.core.FlowLogService;
import com.sequenceiq.flow.domain.FlowLog;

@DisallowConcurrentExecution
@Component
public class StackStatusCheckerJob extends StatusCheckerJob {

    public static final EnumSet<Status> SYNCABLE_STATES = EnumSet.of(
            Status.AVAILABLE,
            Status.UPDATE_FAILED,
            Status.ENABLE_SECURITY_FAILED,
            Status.START_FAILED,
            Status.STOPPED,
            Status.STOP_FAILED,
            Status.AMBIGUOUS,
            Status.UNREACHABLE,
            Status.NODE_FAILURE,
            Status.RESTORE_FAILED,
            Status.BACKUP_FAILED,
            Status.BACKUP_FINISHED,
            Status.RESTORE_FINISHED,
            Status.DELETED_ON_PROVIDER_SIDE,
            Status.EXTERNAL_DATABASE_START_FAILED,
            Status.EXTERNAL_DATABASE_START_IN_PROGRESS,
            Status.EXTERNAL_DATABASE_START_FINISHED,
            Status.EXTERNAL_DATABASE_STOP_FAILED,
            Status.EXTERNAL_DATABASE_STOP_IN_PROGRESS,
            Status.EXTERNAL_DATABASE_STOP_FINISHED,
            Status.EXTERNAL_DATABASE_UPGRADE_FINISHED,
            Status.EXTERNAL_DATABASE_UPGRADE_FAILED,
            Status.RECOVERY_FAILED,
            Status.UPGRADE_CCM_FAILED,
            Status.UPGRADE_CCM_FINISHED,
            Status.UPGRADE_CCM_IN_PROGRESS,
            Status.DATAHUB_DISK_UPDATE_VALIDATION_FAILED,
            Status.DATAHUB_DISK_UPDATE_FAILED,
            Status.LOAD_BALANCER_UPDATE_FINISHED,
            Status.LOAD_BALANCER_UPDATE_FAILED
    );

    public static final EnumSet<Status> IGNORED_STATES = EnumSet.of(
            Status.REQUESTED,
            Status.CREATE_IN_PROGRESS,
            Status.UPDATE_IN_PROGRESS,
            Status.UPDATE_REQUESTED,
            Status.STOP_REQUESTED,
            Status.START_REQUESTED,
            Status.STOP_IN_PROGRESS,
            Status.START_IN_PROGRESS,
            Status.WAIT_FOR_SYNC,
            Status.MAINTENANCE_MODE_ENABLED,
            Status.EXTERNAL_DATABASE_CREATION_IN_PROGRESS,
            Status.EXTERNAL_DATABASE_UPGRADE_IN_PROGRESS,
            Status.BACKUP_IN_PROGRESS,
            Status.RESTORE_IN_PROGRESS,
            Status.LOAD_BALANCER_UPDATE_IN_PROGRESS,
            Status.RECOVERY_IN_PROGRESS,
            Status.RECOVERY_REQUESTED,
            Status.DETERMINE_DATALAKE_DATA_SIZES_IN_PROGRESS,
            Status.DATAHUB_DISK_UPDATE_VALIDATION_IN_PROGRESS
    );

    public static final EnumSet<Status> LONG_SYNCABLE_STATES = EnumSet.of(Status.DELETED_ON_PROVIDER_SIDE);

    private static final Logger LOGGER = LoggerFactory.getLogger(StackStatusCheckerJob.class);

    @Inject
    private StatusCheckerJobService jobService;

    @Inject
    private StackDtoService stackDtoService;

    @Inject
    private ClusterService clusterService;

    @Inject
    private ClusterOperationService clusterOperationService;

    @Inject
    private ClusterApiConnectors clusterApiConnectors;

    @Inject
    private StackSyncService syncService;

    @Inject
    private FlowLogService flowLogService;

    @Inject
    private InstanceMetaDataService instanceMetaDataService;

    @Inject
    private MetricsClient metricsClient;

    @Inject
    private Clock clock;

    @Inject
    private StackStatusCheckerConfig config;

    @Inject
    private HostHealthService hostHealthService;

    @Inject
    private ProviderInstanceStatusService providerInstanceStatusService;

    @Inject
    private StackObserver stackObserver;

    @Inject
    private StackStatusDecider stackStatusDecider;

    @Inject
    private StackStatusWriter stackStatusWriter;

    @Override
    protected Optional<MdcContextInfoProvider> getMdcContextConfigProvider() {
        return Optional.ofNullable(stackDtoService.getStackViewById(getStackId()));
    }

    @Override
    protected void executeJob(JobExecutionContext context) {
        if (shouldSkipStatusCheck()) {
            LOGGER.info("Status check skipped for stack {}", getStackId());
            return;
        }
        try {
            measure(() -> {
                StackDto stack = stackDtoService.getById(getStackId());
                Status stackStatus = stack.getStatus();
                if (Status.getUnschedulableStatuses().contains(stackStatus)) {
                    LOGGER.debug("Stack sync will be unscheduled, stack state is {}", stackStatus);
                    jobService.unschedule(getLocalId());
                } else if (shouldSwitchToLongSyncJob(stackStatus, context)) {
                    LOGGER.debug("Stack sync will be scheduled to long polling, stack state is {}", stackStatus);
                    jobService.unschedule(getLocalId());
                    jobService.scheduleLongIntervalCheck(getStackId(), StackJobAdapter.class);
                } else if (null == stackStatus || IGNORED_STATES.contains(stackStatus)) {
                    LOGGER.debug("Stack sync is skipped, stack state is {}", stackStatus);
                } else if (SYNCABLE_STATES.contains(stackStatus)) {
                    if (config.isSingleWriteEnabled()) {
                        syncWithSingleStatusWrite(stack);
                    } else {
                        doSync(stack);
                    }
                    switchToShortSyncIfNecessary(context, stack);
                } else {
                    LOGGER.warn("Unhandled stack status, {}", stackStatus);
                }
                if (stackStatus != null) {
                    metricsClient.processStackStatus(stack.getResourceCrn(), stack.getCloudPlatform(), stackStatus.name(), stackStatus.ordinal(),
                            stackDtoService.computeMonitoringEnabled(stack));
                }
            }, LOGGER, "Check status took {} ms for stack {}.", getStackId());
        } catch (Exception e) {
            LOGGER.info("Exception during cluster state check.", e);
        }
    }

    private boolean shouldSkipStatusCheck() {
        if (flowLogService.isOtherFlowRunning(getStackId())) {
            LOGGER.debug("StackStatusCheckerJob cannot run, because flow is running for stack: {}", getStackId());
            return true;
        }
        Optional<FlowLog> lastFlowLog = flowLogService.getLastFlowLogWithEndTime(getStackId());
        if (lastFlowLog.isPresent()) {
            FlowLog flowLog = lastFlowLog.get();
            Instant skipTimeInstant = clock.nowMinus(Duration.ofMinutes(config.getSkipWindow()));
            Instant lastFlowLogEndTimeInstant = Instant.ofEpochMilli(flowLog.getEndTime());
            if (lastFlowLogEndTimeInstant.isAfter(skipTimeInstant)) {
                LOGGER.debug("StackStatusCheckerJob skipped, because the last flow log was finished for stack {}. Skip window is {} minutes. " +
                                "Last flow log endtime in UTC: {}. Skip time in UTC: {}.", getStackId(), config.getSkipWindow(),
                        lastFlowLogEndTimeInstant.atZone(ZoneOffset.UTC), skipTimeInstant.atZone(ZoneOffset.UTC));
                return true;
            }
        }
        return false;
    }

    private void switchToShortSyncIfNecessary(JobExecutionContext context, StackDto stackDto) {
        if (jobService.isLongSyncJob(context)) {
            Status stackStatus = stackDto.getStatus();
            if (!LONG_SYNCABLE_STATES.contains(stackStatus)) {
                jobService.schedule(getStackId(), StackJobAdapter.class);
            }
        }
    }

    private boolean shouldSwitchToLongSyncJob(Status stackStatus, JobExecutionContext context) {
        return !jobService.isLongSyncJob(context) && LONG_SYNCABLE_STATES.contains(stackStatus);
    }

    private void syncWithSingleStatusWrite(StackDto stack) {
        try {
            Optional<Long> lastFinishedFlowLogIdBeforeObservation = getLastFinishedFlowLogId();
            StackObservation observation = stackObserver.observe(stack);
            if (!isFlowRunningOrFinishedDuringTheCheck(lastFinishedFlowLogIdBeforeObservation)) {
                stackStatusWriter.write(stack, observation, stackStatusDecider.decide(observation));
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Error during the stack status check", e);
        }
    }

    private boolean isFlowRunningOrFinishedDuringTheCheck(Optional<Long> lastFinishedFlowLogIdBeforeObservation) {
        if (flowLogService.isOtherFlowRunning(getStackId())) {
            LOGGER.info("Stack status is not written, because a flow is running");
            return true;
        }
        Optional<Long> lastFinishedFlowLogIdAfterObservation = getLastFinishedFlowLogId();
        if (!lastFinishedFlowLogIdBeforeObservation.equals(lastFinishedFlowLogIdAfterObservation)) {
            LOGGER.info("Stack status is not written, because the last finished flow log changed from {} to {} while the status was checked",
                    lastFinishedFlowLogIdBeforeObservation.orElse(null), lastFinishedFlowLogIdAfterObservation.orElse(null));
            return true;
        }
        return false;
    }

    private Optional<Long> getLastFinishedFlowLogId() {
        return flowLogService.getLastFlowLogWithEndTime(getStackId()).map(FlowLog::getId);
    }

    private void doSync(StackDto stack) {
        Set<String> hostsWithSaltFailure = hostHealthService.getHostsWithSaltFailure(stack);
        ClusterApi connector = clusterApiConnectors.getConnector(stack);
        List<InstanceMetadataView> runningInstances = instanceMetaDataService.getAllNotTerminatedInstanceMetadataViewsByStackId(stack.getId());
        try {
            if (isClusterManagerRunning(stack.getStack(), connector)) {
                ExtendedHostStatuses extendedHostStatuses = hostHealthService.getExtendedHostStatuses(stack, connector);
                Map<InstanceMetadataView, Optional<String>> failedInstancesInstanceMetadata =
                        hostHealthService.getFailedInstancesInstanceMetadata(stack, extendedHostStatuses, runningInstances);
                hostHealthService.updateFailedInstancesWithSaltCheckResult(hostsWithSaltFailure, failedInstancesInstanceMetadata, runningInstances);
                updateClusterHealth(stack, extendedHostStatuses);
                reportHealthAndSyncInstances(stack, runningInstances, failedInstancesInstanceMetadata,
                        hostHealthService.getNewHealthyHostNames(extendedHostStatuses, runningInstances, hostsWithSaltFailure));
            } else {
                syncInstances(stack, runningInstances);
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Error during sync", e);
            syncInstances(stack, runningInstances);
        }
    }

    private void updateClusterHealth(StackDto stack, ExtendedHostStatuses extendedHostStatuses) {
        runIfFlowNotRunning(() -> hostHealthService.updateCertificateAndStalenessState(stack, extendedHostStatuses));
    }

    private void reportHealthAndSyncInstances(StackDto stack, Collection<InstanceMetadataView> runningInstances,
            Map<InstanceMetadataView, Optional<String>> failedInstances, Set<String> newHealthyHostNames) {
        Map<String, Optional<String>> newFailedNodeNamesWithReason = hostHealthService.getNewFailedNodeNamesWithReason(failedInstances);
        runIfFlowNotRunning(() -> updateStates(stack, failedInstances.keySet(), newFailedNodeNamesWithReason, newHealthyHostNames));
        syncInstances(stack, runningInstances, failedInstances.keySet(), InstanceSyncState.RUNNING, true);
    }

    private void updateStates(StackDto stack, Collection<InstanceMetadataView> failedInstances, Map<String, Optional<String>> newFailedNodeNamesWithReason,
            Set<String> newHealthyHostNames) {
        LOGGER.info("Updating status: Failed instances: {} New failed node names: {} New healthy host name: {}",
                failedInstances.stream().map(s -> s.getDiscoveryFQDN()).collect(toSet()),
                newFailedNodeNamesWithReason.keySet(),
                newHealthyHostNames);
        if (!failedInstances.isEmpty()) {
            Set<InstanceMetadataView> stoppedInstances = failedInstances.stream().filter(im -> im.getInstanceStatus().equals(STOPPED)).collect(toSet());
            long stoppedInstancesCount = stoppedInstances.size();
            Set<String> computeGroups = hostHealthService.getComputeHostGroups(stack.getBlueprint());
            boolean stoppedComputeOnly = stoppedInstances.stream().map(im -> im.getInstanceGroupName()).allMatch(computeGroups::contains);
            if (stoppedInstancesCount > 0 && stoppedComputeOnly && stoppedInstancesCount == failedInstances.size()) {
                // TODO CB-15146: This may need to change depending on the final form of how we check which operations are to be allowed
                //  when there are some STOPPED instances
                clusterService.updateClusterStatusByStackId(stack.getId(), DetailedStackStatus.AVAILABLE);
            } else {
                LOGGER.debug("WithStopStartEntitlement, putting cluster into NODE_FAILURE. Counts: stoppedInstanceCount={}, failedInstanceCount={}",
                        stoppedInstancesCount, failedInstances.size());
                clusterService.updateClusterStatusByStackId(stack.getId(), DetailedStackStatus.NODE_FAILURE);
            }
        } else if (StackStatusDecider.STATES_FROM_AVAILABLE_ALLOWED.contains(stack.getStatus())) {
            clusterService.updateClusterStatusByStackId(stack.getId(), DetailedStackStatus.AVAILABLE);
        }
        clusterOperationService.reportHealthChange(stack.getResourceCrn(), newFailedNodeNamesWithReason, newHealthyHostNames);
    }

    private void runIfFlowNotRunning(Runnable function) {
        if (!flowLogService.isOtherFlowRunning(getStackId())) {
            function.run();
        }
    }

    private boolean isClusterManagerRunning(StackView stack, ClusterApi connector) {
        return hostHealthService.isClusterManagerExpectedToRun(stack) && hostHealthService.isClusterManagerResponding(connector);
    }

    private void syncInstances(StackDto stack, Collection<InstanceMetadataView> instanceMetaData) {
        syncInstances(stack, instanceMetaData, instanceMetaData, InstanceSyncState.DELETED_ON_PROVIDER_SIDE, false);
    }

    private void syncInstances(StackDto stack, Collection<InstanceMetadataView> runningInstances,
            Collection<InstanceMetadataView> instanceMetaData, InstanceSyncState defaultState, boolean cmServerRunning) {
        List<CloudVmInstanceStatus> instanceStatuses = providerInstanceStatusService.queryInstanceStatuses(stack, instanceMetaData);
        SyncConfig syncConfig = new SyncConfig(true, cmServerRunning, providerInstanceStatusService.isProviderUnreachable(instanceStatuses));
        runIfFlowNotRunning(() -> syncService.autoSync(stack.getStack(), runningInstances, instanceStatuses, defaultState, syncConfig));
    }

    private Long getStackId() {
        return Long.valueOf(getLocalId());
    }
}
