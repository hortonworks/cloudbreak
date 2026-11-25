package com.sequenceiq.cloudbreak.service.cluster;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.cluster.service.ClusterManagerHostCommandExecutor;
import com.sequenceiq.cloudbreak.dto.StackDtoDelegate;
import com.sequenceiq.cloudbreak.orchestrator.host.HostOrchestrator;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.service.GatewayConfigService;
import com.sequenceiq.cloudbreak.service.retry.RetryType;

@Service
public class SaltClusterManagerHostCommandExecutor implements ClusterManagerHostCommandExecutor {

    private static final Logger LOGGER = LoggerFactory.getLogger(SaltClusterManagerHostCommandExecutor.class);

    @Inject
    private GatewayConfigService gatewayConfigService;

    @Inject
    private HostOrchestrator hostOrchestrator;

    @Override
    public Optional<String> runOnClusterManagerHost(StackDtoDelegate stack, String command) {
        try {
            GatewayConfig primaryGatewayConfig = gatewayConfigService.getPrimaryGatewayConfig(stack);
            String clusterManagerHost = primaryGatewayConfig.getHostname();
            Map<String, String> result = hostOrchestrator.runCommandOnHosts(List.of(primaryGatewayConfig), Set.of(clusterManagerHost), command,
                    RetryType.NO_RETRY);
            Optional<String> output = Optional.ofNullable(result.get(clusterManagerHost)).filter(StringUtils::isNotBlank);
            if (output.isEmpty()) {
                LOGGER.info("The command '{}' did not return any output on the cluster manager host {}.", command, clusterManagerHost);
            }
            return output;
        } catch (Exception e) {
            LOGGER.warn("Failed to run the command '{}' on the cluster manager host through Salt.", command, e);
            return Optional.empty();
        }
    }
}
