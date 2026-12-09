package com.sequenceiq.cloudbreak.cloud.aws.resource.loadbalancer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.dyngr.Polling;
import com.dyngr.core.AttemptResults;
import com.dyngr.exception.PollerStoppedException;
import com.dyngr.exception.UserBreakException;
import com.sequenceiq.cloudbreak.cloud.aws.common.CommonAwsClient;
import com.sequenceiq.cloudbreak.cloud.aws.common.client.AmazonEc2Client;
import com.sequenceiq.cloudbreak.cloud.aws.common.client.AmazonElasticLoadBalancingClient;
import com.sequenceiq.cloudbreak.cloud.aws.common.view.AwsCredentialView;
import com.sequenceiq.cloudbreak.cloud.context.AuthenticatedContext;
import com.sequenceiq.cloudbreak.cloud.exception.CloudConnectorException;
import com.sequenceiq.cloudbreak.cloud.model.CloudResource;
import com.sequenceiq.cloudbreak.cloud.model.CloudStack;
import com.sequenceiq.cloudbreak.cloud.model.Group;
import com.sequenceiq.cloudbreak.cloud.model.GroupNetwork;
import com.sequenceiq.cloudbreak.cloud.model.GroupSubnet;
import com.sequenceiq.cloudbreak.cloud.service.ResourceRetriever;
import com.sequenceiq.cloudbreak.common.exception.NotFoundException;
import com.sequenceiq.cloudbreak.service.retry.Retry.ActionFailedException;
import com.sequenceiq.common.api.type.CommonStatus;
import com.sequenceiq.common.api.type.ResourceType;

import software.amazon.awssdk.core.exception.ApiCallAttemptTimeoutException;
import software.amazon.awssdk.core.exception.ApiCallTimeoutException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.exception.SdkServiceException;
import software.amazon.awssdk.services.ec2.model.DescribeNetworkInterfacesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeSubnetsRequest;
import software.amazon.awssdk.services.ec2.model.Filter;
import software.amazon.awssdk.services.ec2.model.NetworkInterface;
import software.amazon.awssdk.services.ec2.model.Subnet;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.AvailabilityZone;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.DescribeLoadBalancerAttributesRequest;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.DescribeLoadBalancerAttributesResponse;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.DescribeLoadBalancersRequest;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.DescribeLoadBalancersResponse;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.LoadBalancer;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.LoadBalancerAttribute;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.ModifyLoadBalancerAttributesRequest;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.SetSubnetsRequest;

@Service
public class AwsNativeLoadBalancerService {

    public static final String CROSS_ZONE_LOAD_BALANCING_ENABLED = "load_balancing.cross_zone.enabled";

    private static final Logger LOGGER = LoggerFactory.getLogger(AwsNativeLoadBalancerService.class);

    private static final int HTTP_INTERNAL_SERVER_ERROR = 500;

    @Inject
    private CommonAwsClient awsClient;

    @Inject
    private ResourceRetriever resourceRetriever;

    @Value("${cb.aws.native.loadbalancer.eni.polling.timeout.seconds:300}")
    private long eniPollingTimeoutSeconds;

    @Value("${cb.aws.native.loadbalancer.eni.polling.interval.seconds:5}")
    private long eniPollingIntervalSeconds;

    public List<String> waitForLoadBalancerIps(AmazonEc2Client ec2Client, LoadBalancer loadBalancer) {
        String loadBalancerName = loadBalancer.loadBalancerName();
        Set<String> expectedSubnets = extractSubnetIds(loadBalancer);
        if (expectedSubnets.isEmpty()) {
            LOGGER.warn("Subnets of load balancer {} are unknown, accepting its private IP addresses as soon as there is at least one", loadBalancerName);
        }
        LOGGER.info("Waiting for the private IP addresses of load balancer {} on subnets {}", loadBalancerName, expectedSubnets);
        long startTime = System.currentTimeMillis();
        AtomicReference<Set<String>> lastSubnetsWithIp = new AtomicReference<>(Set.of());
        AtomicReference<RuntimeException> lastRetryableFailure = new AtomicReference<>();
        try {
            List<String> ips = pollLoadBalancerEnis(ec2Client, loadBalancerName,
                    networkInterfaces -> getIpsIfPresentOnAllSubnets(loadBalancerName, networkInterfaces, expectedSubnets, lastSubnetsWithIp),
                    lastRetryableFailure);
            LOGGER.info("Load balancer {} private IP addresses {} were available after {} ms", loadBalancerName, ips, System.currentTimeMillis() - startTime);
            return ips;
        } catch (PollerStoppedException e) {
            if (e.getCause() != null) {
                LOGGER.error("Unexpected error while waiting for the private IP addresses of load balancer {}", loadBalancerName, e.getCause());
                throw new CloudConnectorException(String.format("Failed to get the IP address for load balancer %s: %s",
                        loadBalancerName, e.getCause().getMessage()), e.getCause());
            }
            String errorMessage = String.format("Failed to get the IP address for load balancer: %s", loadBalancerName);
            RuntimeException lastFailure = lastRetryableFailure.get();
            LOGGER.warn("{}. Its network interfaces did not get a private IP address on all subnets {} in {} ms, only on {}. Last AWS error: {}",
                    errorMessage, expectedSubnets, System.currentTimeMillis() - startTime, lastSubnetsWithIp.get(),
                    lastFailure != null ? lastFailure.toString() : "none");
            throw new NotFoundException(errorMessage, lastFailure);
        } catch (UserBreakException e) {
            LOGGER.error("Failed to retrieve AWS network interfaces for load balancer {}", loadBalancerName, e.getCause());
            throw new CloudConnectorException(String.format("Failed to retrieve AWS network interfaces for load balancer %s: %s",
                    loadBalancerName, e.getMessage()), e.getCause());
        }
    }

    public void updateMultiAzLoadBalancers(AuthenticatedContext authenticatedContext, CloudStack stack) {
        LOGGER.info("Stack is multi-AZ, updating load balancer subnets and enabling cross-zone load balancing");
        try {
            AwsCredentialView awsCredentialView = new AwsCredentialView(authenticatedContext.getCloudCredential());
            String region = authenticatedContext.getCloudContext().getLocation().getRegion().value();
            AmazonElasticLoadBalancingClient elasticLoadBalancingClient = awsClient.createElasticLoadBalancingClient(awsCredentialView, region);
            AmazonEc2Client ec2Client = awsClient.createEc2Client(awsCredentialView, region);

            Set<String> environmentSubnets = getMultiAzSubnetsForLoadBalancer(stack);
            List<CloudResource> loadbalancerResources = resourceRetriever.findAllByStatusAndTypeAndStack(
                    CommonStatus.CREATED, ResourceType.ELASTIC_LOAD_BALANCER, authenticatedContext.getCloudContext().getId());
            for (CloudResource loadBalancer : loadbalancerResources) {
                String loadBalancerArn = loadBalancer.getReference();
                LOGGER.info("Updating load balancer {}", loadBalancerArn);

                if (!isCrossZoneLoadBalancingEnabled(elasticLoadBalancingClient, loadBalancerArn)) {
                    LOGGER.info("Enabling cross-zone load balancing for {}", loadBalancerArn);
                    modifyLoadBalancerAttributes(elasticLoadBalancingClient, loadBalancerArn,
                            Map.of(CROSS_ZONE_LOAD_BALANCING_ENABLED, Boolean.TRUE.toString()));
                }

                if (!environmentSubnets.isEmpty()) {
                    LoadBalancer describedLoadBalancer = describeLoadBalancer(elasticLoadBalancingClient, loadBalancerArn);
                    Set<String> currentSubnets = extractSubnetIds(describedLoadBalancer);
                    Set<String> targetSubnets = resolveTargetSubnets(ec2Client, describedLoadBalancer, environmentSubnets);

                    if (!targetSubnets.equals(currentSubnets)) {
                        LOGGER.info("Load balancer {} subnets changing from {} to {}",
                                loadBalancerArn, String.join(",", currentSubnets), String.join(",", targetSubnets));
                        setLoadBalancerSubnets(elasticLoadBalancingClient, loadBalancerArn, targetSubnets);
                    } else {
                        LOGGER.info("Load balancer {} subnets already up to date", loadBalancerArn);
                    }
                }
            }
        } catch (SdkException e) {
            LOGGER.error("Failed to update load balancer for multi-AZ stack", e);
            throw new CloudConnectorException("Failed to update load balancer: " + e.getMessage(), e);
        }
    }

    public void waitForLoadBalancers(AuthenticatedContext authenticatedContext, CloudStack stack) {
        AwsCredentialView awsCredentialView = new AwsCredentialView(authenticatedContext.getCloudCredential());
        String region = authenticatedContext.getCloudContext().getLocation().getRegion().value();
        AmazonElasticLoadBalancingClient elasticLoadBalancingClient = awsClient.createElasticLoadBalancingClient(awsCredentialView, region);
        AmazonEc2Client ec2Client = awsClient.createEc2Client(awsCredentialView, region);
        long stackId = authenticatedContext.getCloudContext().getId();

        Set<String> environmentSubnets = getMultiAzSubnetsForLoadBalancer(stack);
        if (environmentSubnets.isEmpty()) {
            LOGGER.info("No multi-AZ subnets configured on stack {}, skipping wait for load balancer network interfaces", stackId);
        } else {
            List<CloudResource> loadbalancerResources =
                    resourceRetriever.findAllByStatusAndTypeAndStack(CommonStatus.CREATED, ResourceType.ELASTIC_LOAD_BALANCER, stackId);
            for (CloudResource loadBalancer : loadbalancerResources) {
                String loadBalancerArn = loadBalancer.getReference();
                LoadBalancer describedLoadBalancer = describeLoadBalancer(elasticLoadBalancingClient, loadBalancerArn);
                Set<String> expectedSubnets = resolveTargetSubnets(ec2Client, describedLoadBalancer, environmentSubnets);

                LOGGER.info("Waiting for load balancer {} network interfaces to be provisioned on subnets {}", loadBalancerArn, expectedSubnets);
                try {
                    waitForLoadBalancerEnisOnSubnets(ec2Client, describedLoadBalancer.loadBalancerName(), expectedSubnets);
                } catch (RuntimeException e) {
                    throw new CloudConnectorException(String.format(
                            "Failed while waiting for load balancer %s network interfaces to be provisioned on subnets %s: %s",
                            describedLoadBalancer.loadBalancerName(), expectedSubnets, e.getMessage()), e);
                }
            }
        }
    }

    private boolean isCrossZoneLoadBalancingEnabled(AmazonElasticLoadBalancingClient client, String loadBalancerArn) {
        try {
            DescribeLoadBalancerAttributesResponse response = client.describeLoadBalancerAttributes(
                    DescribeLoadBalancerAttributesRequest.builder()
                            .loadBalancerArn(loadBalancerArn)
                            .build());
            return response.attributes().stream()
                    .filter(attr -> CROSS_ZONE_LOAD_BALANCING_ENABLED.equals(attr.key()))
                    .map(LoadBalancerAttribute::value)
                    .map(Boolean::parseBoolean)
                    .findFirst()
                    .orElse(false);
        } catch (Exception e) {
            LOGGER.error("Failed to describe load balancer attributes for {}", loadBalancerArn, e);
            throw e;
        }
    }

    private LoadBalancer describeLoadBalancer(AmazonElasticLoadBalancingClient client, String loadBalancerArn) {
        try {
            DescribeLoadBalancersResponse response = client.describeLoadBalancers(
                    DescribeLoadBalancersRequest.builder()
                            .loadBalancerArns(loadBalancerArn)
                            .build());
            return response.loadBalancers().stream()
                    .findFirst()
                    .orElseThrow(() -> new CloudConnectorException("Load balancer not found: " + loadBalancerArn));
        } catch (Exception e) {
            LOGGER.error("Failed to describe load balancer {}", loadBalancerArn, e);
            throw e;
        }
    }

    private Set<String> extractSubnetIds(LoadBalancer loadBalancer) {
        return loadBalancer.availabilityZones().stream()
                .map(AvailabilityZone::subnetId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    /**
     * Collects the subnets the load balancer should span: the ones it already has, plus one candidate subnet for every availability zone it does not
     * serve yet. A load balancer can have at most one subnet per availability zone, so candidates in an already served zone are dropped, and where
     * several candidates share a zone only one of them is kept.
     */
    private Set<String> resolveTargetSubnets(AmazonEc2Client ec2Client, LoadBalancer loadBalancer, Set<String> candidateSubnetIds) {
        Set<String> targetSubnets = new HashSet<>();
        Set<String> servedZones = new HashSet<>();
        for (AvailabilityZone availabilityZone : loadBalancer.availabilityZones()) {
            targetSubnets.add(availabilityZone.subnetId());
            servedZones.add(availabilityZone.zoneName());
        }

        Set<String> newCandidates = candidateSubnetIds.stream()
                .filter(subnetId -> !targetSubnets.contains(subnetId))
                .collect(Collectors.toSet());
        Map<String, List<String>> candidatesByZone = getCandidateSubnetIdsByZone(ec2Client, newCandidates);
        Set<String> resolvedSubnetIds = candidatesByZone.values().stream()
                .flatMap(List::stream)
                .collect(Collectors.toSet());
        if (resolvedSubnetIds.size() < newCandidates.size()) {
            LOGGER.warn("Could not determine the availability zone of subnets {}, they are not added to load balancer {}",
                    newCandidates.stream().filter(subnetId -> !resolvedSubnetIds.contains(subnetId)).collect(Collectors.toSet()),
                    loadBalancer.loadBalancerArn());
        }

        Set<String> skippedZones = candidatesByZone.keySet().stream()
                .filter(servedZones::contains)
                .collect(Collectors.toSet());
        if (!skippedZones.isEmpty()) {
            LOGGER.debug("Availability zones {} are already served by load balancer {}, skipping their candidate subnets",
                    skippedZones, loadBalancer.loadBalancerArn());
        }

        candidatesByZone.entrySet().stream()
                .filter(zoneCandidates -> !servedZones.contains(zoneCandidates.getKey()))
                .map(zoneCandidates -> Collections.min(zoneCandidates.getValue()))
                .forEach(targetSubnets::add);
        return targetSubnets;
    }

    private Map<String, List<String>> getCandidateSubnetIdsByZone(AmazonEc2Client ec2Client, Set<String> subnetIds) {
        if (subnetIds.isEmpty()) {
            return Map.of();
        }
        return ec2Client.describeSubnets(DescribeSubnetsRequest.builder().subnetIds(subnetIds).build()).subnets().stream()
                .collect(Collectors.groupingBy(Subnet::availabilityZone, Collectors.mapping(Subnet::subnetId, Collectors.toList())));
    }

    private void waitForLoadBalancerEnisOnSubnets(AmazonEc2Client ec2Client, String loadBalancerName, Set<String> expectedSubnets) {
        pollLoadBalancerEnis(ec2Client, loadBalancerName, networkInterfaces -> {
            Set<String> eniSubnets = networkInterfaces.stream()
                    .map(NetworkInterface::subnetId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            if (eniSubnets.containsAll(expectedSubnets)) {
                LOGGER.info("Load balancer {} network interfaces are provisioned on all expected subnets: {}", loadBalancerName, eniSubnets);
                return Optional.of(eniSubnets);
            } else {
                LOGGER.debug("Load balancer {} network interfaces on subnets {}, waiting for {}", loadBalancerName, eniSubnets, expectedSubnets);
                return Optional.empty();
            }
        }, new AtomicReference<>());
    }

    private Optional<List<String>> getIpsIfPresentOnAllSubnets(String loadBalancerName, List<NetworkInterface> networkInterfaces,
            Set<String> expectedSubnets, AtomicReference<Set<String>> lastSubnetsWithIp) {
        List<NetworkInterface> interfacesWithIp = networkInterfaces.stream()
                .filter(networkInterface -> networkInterface.privateIpAddress() != null)
                .filter(networkInterface -> expectedSubnets.isEmpty() || expectedSubnets.contains(networkInterface.subnetId()))
                .toList();
        Set<String> subnetsWithIp = interfacesWithIp.stream()
                .map(NetworkInterface::subnetId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        lastSubnetsWithIp.set(subnetsWithIp);
        boolean complete = expectedSubnets.isEmpty() ? !interfacesWithIp.isEmpty() : subnetsWithIp.containsAll(expectedSubnets);
        if (complete) {
            return Optional.of(interfacesWithIp.stream().map(NetworkInterface::privateIpAddress).toList());
        } else {
            LOGGER.debug("Load balancer {} has network interfaces with a private IP address on subnets {}, waiting for {}",
                    loadBalancerName, subnetsWithIp, expectedSubnets);
            return Optional.empty();
        }
    }

    /**
     * Polls the network interfaces of the load balancer until {@code resultIfReady} returns a value. Retryable AWS errors are logged and polling goes on,
     * including the {@link ActionFailedException} the EC2 client throws once its own retries of transient error codes run out; any other AWS error ends
     * polling with a {@link UserBreakException}, and running out of time with a {@link PollerStoppedException}. The retryable error of the last attempt,
     * if it failed, is kept in {@code lastRetryableFailure}.
     */
    private <T> T pollLoadBalancerEnis(AmazonEc2Client ec2Client, String loadBalancerName,
            Function<List<NetworkInterface>, Optional<T>> resultIfReady, AtomicReference<RuntimeException> lastRetryableFailure) {
        return Polling.stopAfterDelay(eniPollingTimeoutSeconds, TimeUnit.SECONDS)
                .waitPeriodly(eniPollingIntervalSeconds, TimeUnit.SECONDS)
                .stopIfException(true)
                .run(() -> {
                    try {
                        List<NetworkInterface> networkInterfaces = describeLoadBalancerEnis(ec2Client, loadBalancerName);
                        lastRetryableFailure.set(null);
                        return resultIfReady.apply(networkInterfaces)
                                .map(AttemptResults::finishWith)
                                .orElseGet(AttemptResults::justContinue);
                    } catch (ActionFailedException e) {
                        LOGGER.warn("Describing the network interfaces of load balancer {} kept failing with a retryable error, polling goes on: {}",
                                loadBalancerName, e.getCause() != null ? e.getCause().toString() : e.toString());
                        lastRetryableFailure.set(e);
                        return AttemptResults.justContinue();
                    } catch (SdkException e) {
                        if (isRetryable(e)) {
                            LOGGER.warn("Retryable error while describing the network interfaces of load balancer {}, polling goes on: {}",
                                    loadBalancerName, e.toString());
                            lastRetryableFailure.set(e);
                            return AttemptResults.justContinue();
                        }
                        return AttemptResults.breakFor(e);
                    }
                });
    }

    private boolean isRetryable(SdkException e) {
        if (e.retryable()) {
            return true;
        } else if (e instanceof SdkServiceException serviceException) {
            return serviceException.isRetryableException()
                    || serviceException.isThrottlingException()
                    || serviceException.isClockSkewException()
                    || serviceException.statusCode() >= HTTP_INTERNAL_SERVER_ERROR;
        } else {
            return e instanceof ApiCallAttemptTimeoutException
                    || e instanceof ApiCallTimeoutException
                    || ExceptionUtils.indexOfType(e, IOException.class) != -1
                    || ExceptionUtils.indexOfType(e, UncheckedIOException.class) != -1;
        }
    }

    private List<NetworkInterface> describeLoadBalancerEnis(AmazonEc2Client ec2Client, String loadBalancerName) {
        DescribeNetworkInterfacesRequest request = DescribeNetworkInterfacesRequest.builder()
                .filters(Filter.builder()
                        .name("description")
                        .values("ELB net/" + loadBalancerName + "/*")
                        .build())
                .build();
        return ec2Client.describeNetworkInterfaces(request).networkInterfaces();
    }

    private void setLoadBalancerSubnets(AmazonElasticLoadBalancingClient client, String loadBalancerArn, Set<String> subnetIds) {
        LOGGER.info("Setting subnets for load balancer {}: {}", loadBalancerArn, String.join(",", subnetIds));
        try {
            SetSubnetsRequest request = SetSubnetsRequest.builder()
                    .loadBalancerArn(loadBalancerArn)
                    .subnets(subnetIds)
                    .build();
            client.setSubnets(request);
            LOGGER.info("Subnets successfully set for load balancer {}", loadBalancerArn);
        } catch (Exception e) {
            LOGGER.error("Failed to set subnets for load balancer {}", loadBalancerArn, e);
            throw e;
        }
    }

    private void modifyLoadBalancerAttributes(AmazonElasticLoadBalancingClient client, String loadBalancerArn, Map<String, String> attributes) {
        LOGGER.info("Modifying attributes for load balancer '{}' to {}", loadBalancerArn, attributes);
        try {
            ModifyLoadBalancerAttributesRequest request = ModifyLoadBalancerAttributesRequest.builder()
                    .loadBalancerArn(loadBalancerArn)
                    .attributes(attributes.entrySet().stream()
                            .map(e -> LoadBalancerAttribute.builder()
                                    .key(e.getKey())
                                    .value(e.getValue())
                                    .build())
                            .toList())
                    .build();
            client.modifyLoadBalancerAttributes(request);
            LOGGER.info("Modified attributes for load balancer '{}'", loadBalancerArn);
        } catch (Exception e) {
            LOGGER.error("Failed to modify attributes for load balancer '{}'", loadBalancerArn, e);
            throw e;
        }
    }

    private Set<String> getMultiAzSubnetsForLoadBalancer(CloudStack stack) {
        return Optional.ofNullable(stack.getGroups()).orElse(List.of()).stream()
                .map(Group::getNetwork)
                .filter(Objects::nonNull)
                .map(GroupNetwork::getSubnets)
                .filter(Objects::nonNull)
                .flatMap(Set::stream)
                .filter(Objects::nonNull)
                .map(GroupSubnet::getSubnetId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }
}
