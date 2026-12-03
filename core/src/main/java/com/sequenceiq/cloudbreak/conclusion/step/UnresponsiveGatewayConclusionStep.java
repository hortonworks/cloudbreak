package com.sequenceiq.cloudbreak.conclusion.step;

import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.GATEWAY_UNRESPONSIVE;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.GATEWAY_UNRESPONSIVE_PROVIDER_IMPAIRED;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.GATEWAY_UNRESPONSIVE_PROVIDER_OK;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.GATEWAY_UNRESPONSIVE_PROVIDER_UNKNOWN;

import java.util.List;
import java.util.Optional;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.cloud.model.CloudInstance;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceProviderHealth;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceProviderHealth.ProviderHealthStatus;
import com.sequenceiq.cloudbreak.cluster.status.ClusterManagerQuickCheckResult;
import com.sequenceiq.cloudbreak.converter.spi.InstanceMetaDataToCloudInstanceConverter;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.message.CloudbreakMessagesService;
import com.sequenceiq.cloudbreak.orchestrator.salt.SaltOrchestrator;
import com.sequenceiq.cloudbreak.service.GatewayConfigService;
import com.sequenceiq.cloudbreak.service.cluster.ClusterApiConnectors;
import com.sequenceiq.cloudbreak.service.stack.StackDtoService;
import com.sequenceiq.cloudbreak.service.stack.StackInstanceStatusChecker;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;

@Component
public class UnresponsiveGatewayConclusionStep extends ConclusionStep {

    private static final Logger LOGGER = LoggerFactory.getLogger(UnresponsiveGatewayConclusionStep.class);

    @Inject
    private StackDtoService stackDtoService;

    @Inject
    private GatewayConfigService gatewayConfigService;

    @Inject
    private SaltOrchestrator saltOrchestrator;

    @Inject
    private InstanceMetaDataToCloudInstanceConverter cloudInstanceConverter;

    @Inject
    private ClusterApiConnectors clusterApiConnectors;

    @Inject
    private StackInstanceStatusChecker stackInstanceStatusChecker;

    @Inject
    private CloudbreakMessagesService cloudbreakMessagesService;

    @Override
    public Conclusion check(Long resourceId) {
        try {
            StackDto stackDto = stackDtoService.getById(resourceId);
            if (isPrimaryGatewayBootstrapApiAvailable(stackDto)) {
                return succeeded();
            }
            ClusterManagerQuickCheckResult quickCheckResult = clusterApiConnectors.getConnector(stackDto).clusterStatusService().clusterManagerQuickCheck();
            if (!quickCheckResult.isNoHttpResponse()) {
                LOGGER.info("Cloudera Manager answered (HTTP status {}) although the Salt bootstrap API of the primary gateway does not, "
                        + "the gateway is not unresponsive", quickCheckResult.failureHttpStatus());
                return succeeded();
            }
            InstanceMetadataView primaryGateway = stackDto.getPrimaryGatewayInstance();
            if (primaryGateway == null) {
                return succeeded();
            }
            return createFailedConclusion(stackDto, primaryGateway, queryProviderHealth(stackDto, primaryGateway));
        } catch (RuntimeException e) {
            LOGGER.warn("Checking the unresponsive gateway failed, skipping the step", e);
            return succeeded();
        }
    }

    private boolean isPrimaryGatewayBootstrapApiAvailable(StackDto stackDto) {
        try {
            return saltOrchestrator.isBootstrapApiAvailable(gatewayConfigService.getPrimaryGatewayConfig(stackDto));
        } catch (RuntimeException e) {
            LOGGER.info("Salt bootstrap API availability check failed, treating it as unavailable", e);
            return false;
        }
    }

    private Optional<CloudVmInstanceProviderHealth> queryProviderHealth(StackDto stackDto, InstanceMetadataView primaryGateway) {
        List<CloudInstance> cloudInstances = cloudInstanceConverter.convert(List.of(primaryGateway), stackDto.getStack());
        return stackInstanceStatusChecker.queryInstanceProviderHealth(stackDto, cloudInstances).stream().findFirst();
    }

    private Conclusion createFailedConclusion(StackDto stackDto, InstanceMetadataView primaryGateway, Optional<CloudVmInstanceProviderHealth> providerHealth) {
        String hostName = getGatewayHostName(stackDto);
        String instanceId = primaryGateway.getInstanceId();
        String details = providerHealth.map(CloudVmInstanceProviderHealth::details).orElse(null);
        String conclusion = switch (providerHealth.map(CloudVmInstanceProviderHealth::status).orElse(ProviderHealthStatus.UNKNOWN)) {
            case IMPAIRED -> cloudbreakMessagesService.getMessageWithArgs(GATEWAY_UNRESPONSIVE_PROVIDER_IMPAIRED, hostName, instanceId, details);
            case OK -> cloudbreakMessagesService.getMessageWithArgs(GATEWAY_UNRESPONSIVE_PROVIDER_OK, hostName, instanceId, details);
            case UNKNOWN -> StringUtils.isNotBlank(details)
                    ? cloudbreakMessagesService.getMessageWithArgs(GATEWAY_UNRESPONSIVE_PROVIDER_UNKNOWN, hostName, instanceId, details)
                    : cloudbreakMessagesService.getMessageWithArgs(GATEWAY_UNRESPONSIVE, hostName, instanceId);
        };
        LOGGER.warn(conclusion);
        return failed(conclusion, conclusion);
    }
}
