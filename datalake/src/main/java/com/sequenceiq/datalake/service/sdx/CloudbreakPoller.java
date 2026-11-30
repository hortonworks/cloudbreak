package com.sequenceiq.datalake.service.sdx;

import static com.sequenceiq.datalake.service.sdx.flowcheck.FlowState.FAILED;
import static com.sequenceiq.datalake.service.sdx.flowcheck.FlowState.FINISHED;
import static com.sequenceiq.datalake.service.sdx.flowcheck.FlowState.RUNNING;

import java.util.Optional;
import java.util.Set;

import jakarta.inject.Inject;
import jakarta.ws.rs.NotFoundException;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.dyngr.Polling;
import com.dyngr.core.AttemptResult;
import com.dyngr.core.AttemptResults;
import com.google.common.collect.Sets;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.StackV4Endpoint;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.StackStatusV4Response;
import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.cloud.scheduler.PollGroup;
import com.sequenceiq.datalake.entity.SdxCluster;
import com.sequenceiq.datalake.flow.statestore.DatalakeInMemoryStateStore;
import com.sequenceiq.datalake.service.sdx.flowcheck.CloudbreakFlowService;
import com.sequenceiq.datalake.service.sdx.flowcheck.FlowCheckResult;
import com.sequenceiq.datalake.service.sdx.status.SdxStatusService;
import com.sequenceiq.flow.api.FlowEndpoint;

@Component
public class CloudbreakPoller extends AbstractFlowPoller {

    private static final Logger LOGGER = LoggerFactory.getLogger(CloudbreakPoller.class);

    @Inject
    private CloudbreakFlowService cloudbreakFlowService;

    @Inject
    private StackV4Endpoint stackV4Endpoint;

    @Inject
    private SdxStatusService sdxStatusService;

    @Inject
    private FlowEndpoint flowEndpoint;

    @Inject
    private UnhealthyInstancesMessageBuilder unhealthyInstancesMessageBuilder;

    public void pollCreateUntilAvailable(SdxCluster sdxCluster, PollingConfig pollingConfig) {
        waitForState("Data Lake creation", sdxCluster, pollingConfig,
                Status.getAvailableStatuses(), Sets.immutableEnumSet(Status.CREATE_FAILED));
    }

    public void pollUpdateUntilAvailable(String process, SdxCluster sdxCluster, PollingConfig pollingConfig) {
        waitForState(process, sdxCluster, pollingConfig,
                Status.getAvailableStatuses(), Sets.immutableEnumSet(Status.UPDATE_FAILED));
    }

    public void pollStartUntilAvailable(SdxCluster sdxCluster, PollingConfig pollingConfig) {
        waitForState("Start", sdxCluster, pollingConfig,
                Status.getAvailableStatuses(), Sets.immutableEnumSet(Status.START_FAILED));
    }

    public void pollStopUntilStopped(SdxCluster sdxCluster, PollingConfig pollingConfig) {
        waitForState("Stop", sdxCluster, pollingConfig,
                Sets.immutableEnumSet(Status.STOPPED), Sets.immutableEnumSet(Status.STOP_FAILED));
    }

    public void pollCcmUpgradeUntilAvailable(SdxCluster sdxCluster, PollingConfig pollingConfig) {
        waitForState("CCM upgrade", sdxCluster, pollingConfig,
                Status.getAvailableStatuses(), Sets.immutableEnumSet(Status.UPGRADE_CCM_FAILED));
    }

    public void pollCertificateRotationUntilAvailable(SdxCluster sdxCluster, PollingConfig pollingConfig) {
        waitForState("Database certificate rotation", sdxCluster, pollingConfig,
                Status.getAvailableStatuses(), Sets.immutableEnumSet(Status.UPDATE_FAILED));
    }

    public void pollDatabaseServerUpgradeUntilAvailable(SdxCluster sdxCluster, PollingConfig pollingConfig) {
        waitForState("Database server upgrade", sdxCluster, pollingConfig,
                Status.getAvailableStatuses(), Sets.immutableEnumSet(Status.UPDATE_FAILED));
    }

    public void pollServiceRestartUntilAvailable(SdxCluster sdxCluster, PollingConfig pollingConfig) {
        waitForState("Cluster service restart", sdxCluster, pollingConfig,
                Status.getAvailableStatuses(), Sets.immutableEnumSet(Status.UPDATE_FAILED));
    }

    private void waitForState(
            String process,
            SdxCluster sdxCluster,
            PollingConfig pollingConfig,
            Set<Status> targetStatuses,
            Set<Status> failedStatuses) {
        NodeFailureGrace nodeFailureGrace = new NodeFailureGrace(pollingConfig.getNodeFailureGraceSec());
        Polling.waitPeriodly(pollingConfig.getSleepTime(), pollingConfig.getSleepTimeUnit())
                .stopIfException(pollingConfig.getStopPollingIfExceptionOccurred())
                .stopAfterDelay(pollingConfig.getDuration(), pollingConfig.getDurationTimeUnit())
                .run(() -> checkClusterStatus(process, sdxCluster, targetStatuses, failedStatuses, nodeFailureGrace));
    }

    private AttemptResult<StackStatusV4Response> checkClusterStatus(
            String process,
            SdxCluster sdxCluster,
            Set<Status> targetStatuses,
            Set<Status> failedStatuses,
            NodeFailureGrace nodeFailureGrace) {
        LOGGER.info("{} polling Cloudbreak for stack status: '{}' in '{}' env", process, sdxCluster.getClusterName(), sdxCluster.getEnvName());
        try {
            if (PollGroup.CANCELLED.equals(DatalakeInMemoryStateStore.get(sdxCluster.getId()))) {
                LOGGER.info("{} polling cancelled in inmemory store, id: {}", process, sdxCluster.getId());
                return AttemptResults.breakFor(process + " polling cancelled on '" + sdxCluster.getClusterName() + "' cluster.");
            }
            FlowCheckResult flowCheckResult = cloudbreakFlowService.getLastKnownFlowCheckResult(sdxCluster);
            if (RUNNING.equals(flowCheckResult.flowState())) {
                LOGGER.info("{} polling will continue, cluster has an active flow in Cloudbreak.", process);
                return AttemptResults.justContinue();
            } else {
                return getStackResponseAttemptResult(process, sdxCluster, flowCheckResult, targetStatuses, failedStatuses, nodeFailureGrace);
            }
        } catch (NotFoundException e) {
            LOGGER.debug("Stack not found on CB side {}", sdxCluster.getClusterName(), e);
            return AttemptResults.breakFor("Stack not found on CB side " + sdxCluster.getClusterName());
        }
    }

    private AttemptResult<StackStatusV4Response> getStackResponseAttemptResult(
            String process,
            SdxCluster sdxCluster,
            FlowCheckResult flowCheckResult,
            Set<Status> targetStatuses,
            Set<Status> failedStatuses,
            NodeFailureGrace nodeFailureGrace) {
        StackStatusV4Response statusResponse = getStackAndClusterStatusWithInternalActor(sdxCluster);
        LOGGER.info("Response from cloudbreak: {}", statusResponse);
        if (FAILED.equals(flowCheckResult.flowState())) {
            String message = flowFailureReasonBuilder().build(flowCheckResult.flowCheckResponse(),
                    getFailedStatusReason(statusResponse, failedStatuses));
            LOGGER.info("{} Cloudbreak flow (flow chain id: {}, flow id: {}) finished, but failed.", process, sdxCluster.getLastCbFlowChainId(),
                    sdxCluster.getLastCbFlowId());
            return failedPolling(process, sdxCluster, message);
        } else if (oneOf(statusResponse.getStatus(), targetStatuses)
                && oneOf(statusResponse.getClusterStatus(), targetStatuses)) {
            return AttemptResults.finishWith(statusResponse);
        } else if (oneOf(statusResponse.getStatus(), failedStatuses)) {
            LOGGER.info("{} failed. Stack is in {} status.", process, statusResponse.getStatus());
            return failedPolling(process, sdxCluster, statusResponse.getStatusReason());
        } else if (oneOf(statusResponse.getClusterStatus(), failedStatuses)) {
            LOGGER.info("{} failed. Cluster is in {} status.", process, statusResponse.getClusterStatus());
            return failedPolling(process, sdxCluster, statusResponse.getClusterStatusReason());
        } else if (FINISHED.equals(flowCheckResult.flowState())) {
            if (hasNodeFailure(statusResponse)) {
                Optional<AttemptResult<StackStatusV4Response>> graceResult = nodeFailureGrace.maybeContinue(process, sdxCluster);
                if (graceResult.isPresent()) {
                    return graceResult.get();
                }
            }
            String message = getNotAvailableMessage(sdxCluster, statusResponse);
            LOGGER.info("{} flow finished, but stack or cluster is not available. {}", process, message);
            return failedPolling(process, sdxCluster, message);
        } else {
            if (!hasNodeFailure(statusResponse)) {
                nodeFailureGrace.reset();
            }
            return AttemptResults.justContinue();
        }
    }

    /**
     * The stack or cluster status reason belongs to the failed flow only if that status is one of the operation's failed statuses,
     * otherwise it is a leftover from an earlier step (e.g. "Salt update finished.").
     */
    private String getFailedStatusReason(StackStatusV4Response statusResponse, Set<Status> failedStatuses) {
        if (oneOf(statusResponse.getStatus(), failedStatuses) && StringUtils.isNotBlank(statusResponse.getStatusReason())) {
            return statusResponse.getStatusReason();
        } else if (oneOf(statusResponse.getClusterStatus(), failedStatuses) && StringUtils.isNotBlank(statusResponse.getClusterStatusReason())) {
            return statusResponse.getClusterStatusReason();
        } else {
            return null;
        }
    }

    private String getNotAvailableMessage(SdxCluster sdxCluster, StackStatusV4Response statusResponse) {
        String shortStatusMessage = sdxStatusService.getShortStatusMessage(statusResponse);
        if (!hasNodeFailure(statusResponse)) {
            return shortStatusMessage;
        } else {
            String separator = shortStatusMessage.endsWith("reason: ") ? "" : ". ";
            return unhealthyInstancesMessageBuilder.describe(sdxCluster)
                    .map(unhealthyInstances -> shortStatusMessage + separator + unhealthyInstances)
                    .orElse(shortStatusMessage);
        }
    }

    private boolean hasNodeFailure(StackStatusV4Response statusResponse) {
        return Status.NODE_FAILURE.equals(statusResponse.getStatus()) || Status.NODE_FAILURE.equals(statusResponse.getClusterStatus());
    }

    private StackStatusV4Response getStackAndClusterStatusWithInternalActor(SdxCluster sdxCluster) {
        return ThreadBasedUserCrnProvider.doAsInternalActor(
                () -> stackV4Endpoint.getStatusByName(0L, sdxCluster.getClusterName(), sdxCluster.getAccountId()));
    }

    private boolean oneOf(Status status, Set<Status> statuses) {
        return status != null && statuses.contains(status);
    }

    private AttemptResult<StackStatusV4Response> failedPolling(String processDescription, SdxCluster sdxCluster, String statusReason) {
        LOGGER.info("{} failed: {}, ", processDescription, statusReason);
        return AttemptResults.breakFor(processDescription + " failed on '" + sdxCluster.getClusterName() + "' cluster. Reason: " + statusReason);
    }

    @Override
    protected FlowEndpoint flowEndpoint() {
        return flowEndpoint;
    }
}
