package com.sequenceiq.datalake.service.sdx;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.StackV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.instancegroup.instancemetadata.InstanceMetaDataV4Response;
import com.sequenceiq.datalake.entity.SdxCluster;

@Component
public class UnhealthyInstancesMessageBuilder {

    private static final Logger LOGGER = LoggerFactory.getLogger(UnhealthyInstancesMessageBuilder.class);

    private static final String NOT_AVAILABLE = "N/A";

    @Value("${sdx.stack.nodefailure.instances.max_listed:10}")
    private int maxListedInstances;

    @Value("${sdx.stack.nodefailure.instances.max_reason_length:200}")
    private int maxReasonLength;

    @Inject
    private CloudbreakStackService cloudbreakStackService;

    public Optional<String> describe(SdxCluster sdxCluster) {
        try {
            StackV4Response stack = cloudbreakStackService.getStack(sdxCluster);
            List<UnhealthyInstance> unhealthyInstances = collectUnhealthyInstances(stack);
            if (unhealthyInstances.isEmpty()) {
                LOGGER.info("No unhealthy instance found on '{}' cluster", sdxCluster.getClusterName());
                return Optional.empty();
            } else {
                return Optional.of(format(unhealthyInstances));
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Could not list the unhealthy instances of '{}', keeping the original failure message", sdxCluster.getClusterName(), e);
            return Optional.empty();
        }
    }

    private String format(List<UnhealthyInstance> unhealthyInstances) {
        String listed = unhealthyInstances.stream()
                .limit(maxListedInstances)
                .map(unhealthyInstance -> unhealthyInstance.format(maxReasonLength))
                .collect(Collectors.joining(", "));
        int total = unhealthyInstances.size();
        return "Unhealthy instances (" + total + "): " + listed + notListedSuffix(total - maxListedInstances);
    }

    private String notListedSuffix(int notListed) {
        return notListed > 0 ? " and " + notListed + " more" : "";
    }

    private List<UnhealthyInstance> collectUnhealthyInstances(StackV4Response stack) {
        return Optional.ofNullable(stack).map(StackV4Response::getInstanceGroups).orElse(List.of()).stream()
                .filter(group -> group != null && group.getMetadata() != null)
                .flatMap(group -> group.getMetadata().stream())
                .filter(Objects::nonNull)
                .filter(instance -> isUnhealthy(instance.getInstanceStatus()))
                .map(instance -> new UnhealthyInstance(hostName(instance), instance.getInstanceStatus(), instance.getStatusReason()))
                .sorted(Comparator.comparing(UnhealthyInstance::host))
                .toList();
    }

    private boolean isUnhealthy(InstanceStatus instanceStatus) {
        return instanceStatus != null && (instanceStatus.isInstanceNotificationRequired() || InstanceStatus.STOPPED == instanceStatus);
    }

    private String hostName(InstanceMetaDataV4Response instance) {
        String shortHostname = StringUtils.substringBefore(instance.getDiscoveryFQDN(), ".");
        return StringUtils.defaultIfBlank(StringUtils.firstNonBlank(shortHostname, instance.getInstanceId()), NOT_AVAILABLE);
    }

    private record UnhealthyInstance(String host, InstanceStatus status, String statusReason) {
        String format(int maxReasonLength) {
            String entry = host + ": " + status;
            return StringUtils.isNotBlank(statusReason) ? entry + " (" + StringUtils.abbreviate(statusReason, maxReasonLength) + ")" : entry;
        }
    }
}
