package com.sequenceiq.datalake.service.sdx.flowwait.task.factory;

import jakarta.inject.Inject;

import org.springframework.stereotype.Component;

import com.sequenceiq.datalake.entity.SdxCluster;
import com.sequenceiq.datalake.service.sdx.PollingConfig;
import com.sequenceiq.datalake.service.sdx.flowcheck.CloudbreakFlowService;
import com.sequenceiq.datalake.service.sdx.flowwait.task.SdxWaitTaskForCloudbreakFlow;
import com.sequenceiq.flow.service.FlowFailureReasonBuilder;

@Component
public class SdxWaitTaskForCloudbreakFactory {

    @Inject
    private CloudbreakFlowService cloudbreakFlowService;

    @Inject
    private FlowFailureReasonBuilder flowFailureReasonBuilder;

    public SdxWaitTaskForCloudbreakFlow createCloudbreakFlowWaitTask(SdxCluster sdxCluster, PollingConfig pollingConfig, String pollingMessage) {
        return new SdxWaitTaskForCloudbreakFlow(cloudbreakFlowService, flowFailureReasonBuilder, sdxCluster, pollingConfig, pollingMessage);
    }

}
