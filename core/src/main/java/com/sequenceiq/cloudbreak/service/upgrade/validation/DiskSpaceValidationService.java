package com.sequenceiq.cloudbreak.service.upgrade.validation;

import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.REQUESTED;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.STOPPED;

import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.common.exception.UpgradeValidationFailedException;
import com.sequenceiq.cloudbreak.common.orchestration.Node;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.orchestrator.host.HostOrchestrator;
import com.sequenceiq.cloudbreak.orchestrator.host.OrchestratorRunParams;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.service.GatewayConfigService;
import com.sequenceiq.cloudbreak.service.resource.ResourceService;
import com.sequenceiq.cloudbreak.service.retry.Retry;
import com.sequenceiq.cloudbreak.service.stack.InstanceMetaDataService;
import com.sequenceiq.cloudbreak.util.StackUtil;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;

@Component
public class DiskSpaceValidationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(DiskSpaceValidationService.class);

    private static final long DIVIDER_TO_MB = 1024L;

    private static final long GB_IN_KB = 1048576;

    private static final double GATEWAY_NODE_PARCEL_SIZE_MULTIPLIER = 3.5;

    private static final double PARCEL_SIZE_MULTIPLIER = 2.5;

    private static final String MSG_BASE = "Failed to get free disk space from nodes";

    private static final String NO_RESPONSE = "<no response>";

    private static final String SALT_NO_RETURN = "false";

    private static final int MAX_OUTPUT_LENGTH = 100;

    private static final String DISK_FREE_SPACE_COMMAND = "df -k / | tail -1 | awk '{print $4}'";

    @Inject
    private GatewayConfigService gatewayConfigService;

    @Inject
    private StackUtil stackUtil;

    @Inject
    private HostOrchestrator hostOrchestrator;

    @Inject
    private ResourceService resourceService;

    @Inject
    private InstanceMetaDataService instanceMetaDataService;

    @Inject
    private Retry retry;

    public void validateFreeSpaceForUpgrade(Stack stack, long requiredFreeSpace) {
        Map<String, Double> freeDiskSpaceByNodes = getFreeDiskSpaceByNodes(stack);
        LOGGER.debug("Required free space for parcels {} KB. Free space by nodes in KB: {}", requiredFreeSpace, freeDiskSpaceByNodes);
        Map<String, String> notEligibleNodes = getNotEligibleNodes(freeDiskSpaceByNodes, requiredFreeSpace,
                stack.getNotTerminatedAndNotZombieGatewayInstanceMetadata());
        if (!notEligibleNodes.isEmpty()) {
            throw new UpgradeValidationFailedException(String.format(
                    "There is not enough free space on the nodes to perform upgrade operation. The required and the available free space by nodes: %s",
                    formatValidationFailureMessage(notEligibleNodes, freeDiskSpaceByNodes)));
        }
    }

    private Map<String, Double> getFreeDiskSpaceByNodes(Stack stack) {
        stack.setResources(new HashSet<>(resourceService.getAllByStackId(stack.getId())));
        List<InstanceMetadataView> instanceMetadata = instanceMetaDataService.getAllNotTerminatedInstanceMetadataViewsByStackId(stack.getId());
        List<String> stoppedInstances = instanceMetadata.stream()
                .filter(metadata -> metadata.getInstanceStatus() == STOPPED)
                .map(InstanceMetadataView::getInstanceId)
                .toList();
        Set<Node> nodes = getReachableNodes(stack, instanceMetadata);
        List<GatewayConfig> gatewayConfigs = gatewayConfigService.getAllGatewayConfigs(stack);
        Map<String, Double> freeDiskSpaceByNodes = new HashMap<>();
        Map<String, String> failedNodes = new HashMap<>();
        RuntimeException orchestratorFailure = queryWithoutRetryingOrchestratorFailures(nodes, gatewayConfigs, freeDiskSpaceByNodes, failedNodes);
        if (orchestratorFailure != null) {
            if (failedNodes.isEmpty() && stoppedInstances.isEmpty()) {
                throw orchestratorFailure;
            }
            LOGGER.warn("Free disk space query failed with an orchestrator error, reporting the already known problems instead", orchestratorFailure);
        }
        verifyFreeDiskSpaceCheckResultAndInstanceState(stoppedInstances, failedNodes);
        return freeDiskSpaceByNodes;
    }

    private Set<Node> getReachableNodes(Stack stack, List<InstanceMetadataView> instanceMetadata) {
        List<InstanceMetadataView> skippedInstances = instanceMetadata.stream()
                .filter(metadata -> !metadata.isReachable() || metadata.getInstanceStatus() == REQUESTED)
                .toList();
        List<String> skippedNonStoppedInstances = skippedInstances.stream()
                .filter(metadata -> metadata.getInstanceStatus() != STOPPED)
                .map(metadata -> (metadata.getInstanceId() != null ? metadata.getInstanceId() : metadata.getDiscoveryFQDN())
                        + " (" + metadata.getInstanceStatus() + ")")
                .toList();
        if (!skippedNonStoppedInstances.isEmpty()) {
            LOGGER.warn("Skipping unreachable or not yet provisioned instances from the free disk space check: {}", skippedNonStoppedInstances);
        }
        Set<String> skippedHostnames = skippedInstances.stream()
                .map(InstanceMetadataView::getDiscoveryFQDN)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return stackUtil.collectNodesWithDiskData(stack).stream()
                .filter(node -> !skippedHostnames.contains(node.getHostname()))
                .collect(Collectors.toSet());
    }

    /**
     * Orchestrator failures are captured and returned instead of thrown from the retried action, because Spring Retry also matches
     * {@link Retry.ActionFailedException} among the causes of the thrown exception, so throwing would repeat the whole Salt retry cycle 5 times.
     *
     * @return the captured orchestrator failure or null if there was none
     */
    private RuntimeException queryWithoutRetryingOrchestratorFailures(Set<Node> nodes, List<GatewayConfig> gatewayConfigs,
            Map<String, Double> freeDiskSpaceByNodes, Map<String, String> failedNodes) {
        AtomicReference<RuntimeException> orchestratorFailure = new AtomicReference<>();
        try {
            retry.testWith2SecDelayMax5Times(() -> {
                try {
                    return collectFreeDiskSpace(nodes, gatewayConfigs, freeDiskSpaceByNodes, failedNodes);
                } catch (Retry.ActionFailedException e) {
                    throw e;
                } catch (RuntimeException e) {
                    orchestratorFailure.set(e);
                    return freeDiskSpaceByNodes;
                }
            });
        } catch (Retry.ActionFailedException e) {
            LOGGER.warn("Free disk space query still failing on nodes {} after retries", failedNodes.keySet());
        }
        return orchestratorFailure.get();
    }

    private Map<String, Double> collectFreeDiskSpace(Set<Node> nodes, List<GatewayConfig> gatewayConfigs,
            Map<String, Double> freeDiskSpaceByNodes, Map<String, String> failedNodes) {
        Set<Node> pendingNodes = nodes.stream()
                .filter(node -> !freeDiskSpaceByNodes.containsKey(node.getHostname()))
                .collect(Collectors.toSet());
        if (pendingNodes.isEmpty()) {
            return freeDiskSpaceByNodes;
        }
        OrchestratorRunParams runParams = new OrchestratorRunParams(pendingNodes, gatewayConfigs,
                DISK_FREE_SPACE_COMMAND, "Failed to get free disk space on hosts.");
        Map<String, String> result = hostOrchestrator.runShellCommandOnNodes(runParams);
        failedNodes.clear();
        for (Node node : pendingNodes) {
            String hostname = node.getHostname();
            String output = result.get(hostname);
            try {
                if (output == null) {
                    failedNodes.put(hostname, NO_RESPONSE);
                } else {
                    freeDiskSpaceByNodes.put(hostname, Double.parseDouble(output));
                }
            } catch (NumberFormatException e) {
                failedNodes.put(hostname, output);
            }
        }
        if (!failedNodes.isEmpty()) {
            LOGGER.warn("{}, raw outputs: {}", MSG_BASE, failedNodes);
            throw new Retry.ActionFailedException(MSG_BASE + ": " + failedNodes.keySet());
        }
        return freeDiskSpaceByNodes;
    }

    private void verifyFreeDiskSpaceCheckResultAndInstanceState(List<String> stoppedInstances, Map<String, String> failedNodes) {
        List<String> messages = new ArrayList<>();
        if (!stoppedInstances.isEmpty()) {
            messages.add(String.format("%s due to their stopped state: %s. Please start these instances and retry this operation.",
                    MSG_BASE, stoppedInstances));
        }
        if (!failedNodes.isEmpty()) {
            messages.add(getFailedNodesMessage(failedNodes));
        }
        if (!messages.isEmpty()) {
            throw new UpgradeValidationFailedException(String.join(" ", messages));
        }
    }

    private String getFailedNodesMessage(Map<String, String> failedNodes) {
        Set<String> unresponsiveHosts = new TreeSet<>();
        Map<String, String> badOutputs = new TreeMap<>();
        failedNodes.forEach((hostname, output) -> {
            if (NO_RESPONSE.equals(output) || SALT_NO_RETURN.equals(output)) {
                unresponsiveHosts.add(hostname);
            } else {
                badOutputs.put(hostname, StringUtils.abbreviate(output, MAX_OUTPUT_LENGTH));
            }
        });
        List<String> messages = new ArrayList<>();
        if (!unresponsiveHosts.isEmpty()) {
            messages.add(String.format("%s because their Salt minion is not responding: %s. Please make sure these nodes are running and " +
                    "the salt-minion service is healthy on them, or repair the nodes, then retry the operation.", MSG_BASE, unresponsiveHosts));
        }
        if (!badOutputs.isEmpty()) {
            messages.add(String.format("%s due to unexpected command output: %s", MSG_BASE, badOutputs));
        }
        return String.join(" ", messages);
    }

    private Map<String, String> getNotEligibleNodes(Map<String, Double> freeDiskSpaceByNodes, long parcelSize, List<InstanceMetadataView> gatewayInstances) {
        Map<String, Long> nodesByRequiredFreeSpace = getNodesByRequiredFreeSpace(freeDiskSpaceByNodes, parcelSize, gatewayInstances);
        return nodesByRequiredFreeSpace.entrySet().stream()
                .filter(node -> node.getValue() > freeDiskSpaceByNodes.get(node.getKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, node -> formatDiskSpace(node.getValue())));
    }

    private Map<String, Long> getNodesByRequiredFreeSpace(Map<String, Double> freeDiskSpaceByNodes, long parcelSize,
            List<InstanceMetadataView> gatewayInstances) {
        return freeDiskSpaceByNodes.entrySet()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, map -> getRequiredFreeSpace(parcelSize, gatewayInstances, map.getKey())));
    }

    private long getRequiredFreeSpace(long parcelSize, List<InstanceMetadataView> gatewayInstances, String hostname) {
        return (long) (parcelSize * (isGatewayInstance(hostname, gatewayInstances) ? GATEWAY_NODE_PARCEL_SIZE_MULTIPLIER : PARCEL_SIZE_MULTIPLIER));
    }

    private boolean isGatewayInstance(String hostname, List<InstanceMetadataView> gatewayInstances) {
        return gatewayInstances.stream()
                .anyMatch(instanceMetaData -> instanceMetaData.getDiscoveryFQDN() != null && instanceMetaData.getDiscoveryFQDN().equals(hostname));
    }

    private String formatDiskSpace(double diskSpace) {
        return diskSpace >= GB_IN_KB ? new DecimalFormat("#.#").format(diskSpace / (double) GB_IN_KB) + " GB"
                :  new DecimalFormat("#").format(diskSpace / DIVIDER_TO_MB) + " MB";
    }

    private String formatValidationFailureMessage(Map<String, String> requiredDiskSpaceByNodes, Map<String, Double> freeDiskSpaceByNodes) {
        return requiredDiskSpaceByNodes.entrySet().stream()
                .map(map ->
                        map.getKey()
                                .concat(": required free space is: ")
                                .concat(map.getValue())
                                .concat(" and the available free space is: ")
                                .concat(formatDiskSpace(freeDiskSpaceByNodes.get(map.getKey()))))
                .collect(Collectors.joining(", "));
    }
}
