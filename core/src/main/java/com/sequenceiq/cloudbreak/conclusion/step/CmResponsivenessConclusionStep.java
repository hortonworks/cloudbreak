package com.sequenceiq.cloudbreak.conclusion.step;

import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_SERVER_NOT_RUNNING;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_SERVER_RUNNING_UNRESPONSIVE;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_SERVER_UNREACHABLE;

import java.util.Optional;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.cluster.api.ClusterStatusService;
import com.sequenceiq.cloudbreak.cluster.status.ClusterManagerQuickCheckResult;
import com.sequenceiq.cloudbreak.cluster.status.ClusterManagerServerProcessState;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.message.CloudbreakMessagesService;
import com.sequenceiq.cloudbreak.service.cluster.ClusterApiConnectors;
import com.sequenceiq.cloudbreak.service.stack.StackDtoService;

@Component
public class CmResponsivenessConclusionStep extends ConclusionStep {

    private static final Logger LOGGER = LoggerFactory.getLogger(CmResponsivenessConclusionStep.class);

    @Inject
    private StackDtoService stackDtoService;

    @Inject
    private ClusterApiConnectors clusterApiConnectors;

    @Inject
    private CloudbreakMessagesService cloudbreakMessagesService;

    @Override
    public Conclusion check(Long resourceId) {
        try {
            StackDto stackDto = stackDtoService.getById(resourceId);
            if (stackDto.getStack().isStopped()) {
                return succeeded();
            }
            ClusterStatusService clusterStatusService = clusterApiConnectors.getConnector(stackDto).clusterStatusService();
            ClusterManagerQuickCheckResult quickCheckResult = clusterStatusService.clusterManagerQuickCheck();
            if (quickCheckResult.isReachable()) {
                return succeeded();
            }
            return createFailedConclusion(stackDto, quickCheckResult, clusterStatusService.getClusterManagerServerProcessState());
        } catch (RuntimeException e) {
            LOGGER.warn("Checking the responsiveness of Cloudera Manager failed, continuing with the next conclusion step", e);
            return succeeded();
        }
    }

    private Conclusion createFailedConclusion(StackDto stackDto, ClusterManagerQuickCheckResult quickCheckResult,
            Optional<ClusterManagerServerProcessState> processState) {
        String conclusion;
        if (processState.isEmpty()) {
            conclusion = cloudbreakMessagesService.getMessage(CM_SERVER_UNREACHABLE);
        } else if (!processState.get().isRunning()) {
            conclusion = cloudbreakMessagesService.getMessageWithArgs(CM_SERVER_NOT_RUNNING, getGatewayHostName(stackDto), processState.get().activeState());
        } else if (quickCheckResult.isTimeout()) {
            conclusion = cloudbreakMessagesService.getMessageWithArgs(CM_SERVER_RUNNING_UNRESPONSIVE, getGatewayHostName(stackDto),
                    processState.get().mainPid());
        } else {
            conclusion = cloudbreakMessagesService.getMessage(CM_SERVER_UNREACHABLE);
        }
        LOGGER.warn(conclusion);
        return failed(conclusion, conclusion);
    }
}
