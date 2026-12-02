package com.sequenceiq.datalake.service.sdx;

import java.util.Optional;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.cloud.scheduler.PollGroup;
import com.sequenceiq.datalake.entity.SdxCluster;
import com.sequenceiq.datalake.entity.SdxStatusEntity;
import com.sequenceiq.datalake.flow.statestore.DatalakeInMemoryStateStore;
import com.sequenceiq.datalake.repository.SdxClusterRepository;
import com.sequenceiq.datalake.service.sdx.status.SdxStatusService;

/**
 * Tells pollers whether the Data Lake's in-memory state was set to {@link PollGroup#CANCELLED}, and builds the message saying why.
 * The in-memory state does not record the cause, so the message is derived from the Data Lake's current status: a delete status means the
 * deletion cancelled the polling; DELETED_ON_PROVIDER_SIDE means the cloud provider sync reported the instances deleted, without any
 * deletion request; any other status means a flow-cancel request or a lost node heartbeat did.
 */
@Service
public class DatalakePollingCancellationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(DatalakePollingCancellationService.class);

    @Inject
    private SdxStatusService sdxStatusService;

    @Inject
    private SdxClusterRepository sdxClusterRepository;

    public boolean isCancelled(Long sdxId) {
        return PollGroup.CANCELLED.equals(DatalakeInMemoryStateStore.get(sdxId));
    }

    public String cancelledMessage(String process, SdxCluster sdxCluster) {
        return cancelledMessage(process, sdxCluster.getId(), Optional.of(sdxCluster));
    }

    public String cancelledMessage(String process, Long sdxId) {
        return cancelledMessage(process, sdxId, findSdxCluster(sdxId));
    }

    private String cancelledMessage(String process, Long sdxId, Optional<SdxCluster> sdxCluster) {
        String target = sdxCluster.map(SdxCluster::getClusterName)
                .map(name -> String.format("'%s' cluster", name))
                .orElse(String.format("Data Lake with id %s", sdxId));
        StringBuilder message = new StringBuilder(String.format("%s polling cancelled on %s", process, target));
        appendCause(message, sdxId);
        sdxCluster.ifPresent(cluster -> appendLastCloudbreakFlow(message, cluster));
        LOGGER.info("Polling cancelled in in-memory store, id: {}. {}", sdxId, message);
        return message.toString();
    }

    private void appendCause(StringBuilder message, Long sdxId) {
        try {
            SdxStatusEntity actualStatus = sdxStatusService.getActualStatusForSdx(sdxId);
            if (actualStatus == null || actualStatus.getStatus() == null) {
                message.append(". No Data Lake status was found, so the cause is unknown.");
            } else if (actualStatus.getStatus().isDeletedOnProviderSide()) {
                message.append(String.format(" because the Data Lake is in %s status: its instances were reported deleted on the cloud provider, "
                        + "and no Data Lake deletion was requested.", actualStatus.getStatus().name()));
            } else if (actualStatus.getStatus().isDeleteInProgressOrCompleted()) {
                message.append(String.format(" because Data Lake deletion is in %s status.", actualStatus.getStatus().name()));
            } else {
                message.append(String.format(" by a flow-cancel request or a lost node heartbeat; no Data Lake deletion is in progress (status: %s).",
                        actualStatus.getStatus().name()));
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Could not read the status of Data Lake {} to describe the polling cancellation", sdxId, e);
            message.append(". The Data Lake status could not be read, so the cause is unknown.");
        }
    }

    private void appendLastCloudbreakFlow(StringBuilder message, SdxCluster sdxCluster) {
        if (StringUtils.isNotEmpty(sdxCluster.getLastCbFlowChainId())) {
            message.append(String.format(" Data Lake's last Cloudbreak flow chain id: %s.", sdxCluster.getLastCbFlowChainId()));
        } else if (StringUtils.isNotEmpty(sdxCluster.getLastCbFlowId())) {
            message.append(String.format(" Data Lake's last Cloudbreak flow id: %s.", sdxCluster.getLastCbFlowId()));
        }
    }

    private Optional<SdxCluster> findSdxCluster(Long sdxId) {
        try {
            return sdxClusterRepository.findById(sdxId);
        } catch (RuntimeException e) {
            LOGGER.warn("Could not read Data Lake {} to describe the polling cancellation", sdxId, e);
            return Optional.empty();
        }
    }
}
