package com.sequenceiq.cloudbreak.cloud.aws.connector.resource;

import static com.sequenceiq.cloudbreak.cloud.aws.common.AwsSdkErrorCodes.ACCESS_DENIED;
import static com.sequenceiq.cloudbreak.cloud.aws.common.AwsSdkErrorCodes.UNAUTHORIZED_OPERATION;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.dyngr.core.AttemptMaker;
import com.dyngr.core.AttemptResults;
import com.dyngr.exception.PollerStoppedException;
import com.sequenceiq.cloudbreak.cloud.aws.AwsCloudFormationClient;
import com.sequenceiq.cloudbreak.cloud.aws.CloudFormationStackUtil;
import com.sequenceiq.cloudbreak.cloud.aws.client.AmazonCloudFormationClient;
import com.sequenceiq.cloudbreak.cloud.aws.common.client.AmazonEc2Client;
import com.sequenceiq.cloudbreak.cloud.aws.common.view.AuthenticatedContextView;
import com.sequenceiq.cloudbreak.cloud.aws.common.view.AwsCredentialView;
import com.sequenceiq.cloudbreak.cloud.context.AuthenticatedContext;
import com.sequenceiq.cloudbreak.cloud.exception.CloudConnectorException;
import com.sequenceiq.cloudbreak.polling.Poller;

import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.services.cloudformation.model.CloudFormationException;
import software.amazon.awssdk.services.ec2.model.DescribeNetworkInterfacesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeSecurityGroupsRequest;
import software.amazon.awssdk.services.ec2.model.Filter;
import software.amazon.awssdk.services.ec2.model.GroupIdentifier;
import software.amazon.awssdk.services.ec2.model.IpPermission;
import software.amazon.awssdk.services.ec2.model.NetworkInterface;
import software.amazon.awssdk.services.ec2.model.SecurityGroup;
import software.amazon.awssdk.services.ec2.model.UserIdGroupPair;

/**
 * Looks up the resources outside of the CloudFormation stack that still use the security groups of the stack and therefore block the stack deletion.
 * Only read-only calls are made, customer resources are never modified.
 * If the credential is not allowed to make one of the lookups, the check is skipped instead of failing the operation, because the permission
 * may be missing from older customer policies.
 */
@Service
public class AwsSecurityGroupDependencyService {

    private static final int DESCRIBE_PAGE_SIZE = 100;

    private static final String DESCRIBE_STACK_RESOURCES_PERMISSION = "cloudformation:DescribeStackResources";

    private static final String DESCRIBE_NETWORK_INTERFACES_PERMISSION = "ec2:DescribeNetworkInterfaces";

    private static final String DESCRIBE_SECURITY_GROUPS_PERMISSION = "ec2:DescribeSecurityGroups";

    private static final Logger LOGGER = LoggerFactory.getLogger(AwsSecurityGroupDependencyService.class);

    @Value("${cb.aws.securitygroup.dependency.wait.sleep:10}")
    private int sleepSeconds;

    @Value("${cb.aws.securitygroup.dependency.wait.duration:5}")
    private int durationMinutes;

    @Inject
    private CloudFormationStackUtil cfStackUtil;

    @Inject
    private AwsCloudFormationClient awsClient;

    @Inject
    private Poller<Boolean> poller;

    /**
     * Waits until no resource outside of the stack uses the security groups of the stack.
     *
     * @return the name of the missing permission if the check was skipped because the credential is not allowed to make a lookup, empty if the check completed
     */
    public Optional<String> waitUntilCloudFormationSecurityGroupsReleased(AuthenticatedContext ac, String cfStackName) {
        try {
            waitUntilReleased(ac, cfStackName);
            return Optional.empty();
        } catch (MissingPermissionException e) {
            LOGGER.warn("The security groups of the CloudFormation stack {} cannot be checked because the {} permission is missing, "
                    + "the stack deletion is attempted anyway", cfStackName, e.getPermission(), e);
            return Optional.of(e.getPermission());
        }
    }

    private void waitUntilReleased(AuthenticatedContext ac, String cfStackName) {
        AmazonCloudFormationClient cfClient = cloudFormationClient(ac);
        Set<String> securityGroupIds = getCloudFormationSecurityGroupIds(cfStackName, cfClient);
        if (securityGroupIds.isEmpty()) {
            LOGGER.debug("The CloudFormation stack has no security groups, nothing to wait for");
        } else {
            Set<String> ownLoadBalancerEniDescriptions = getLoadBalancerEniDescriptions(cfStackName, cfClient);
            AmazonEc2Client ec2Client = new AuthenticatedContextView(ac).getAmazonEC2Client();
            AtomicReference<Map<String, List<String>>> lastObserved = new AtomicReference<>(Map.of());
            AttemptMaker<Boolean> attemptMaker = () -> {
                Map<String, List<String>> dependents = findDependents(ec2Client, securityGroupIds, ownLoadBalancerEniDescriptions);
                lastObserved.set(dependents);
                if (dependents.isEmpty()) {
                    LOGGER.info("The security groups {} of the CloudFormation stack are not used by any other resource", securityGroupIds);
                    return AttemptResults.finishWith(Boolean.TRUE);
                } else {
                    LOGGER.info("The security groups of the CloudFormation stack are still in use: {}", describe(dependents));
                    return AttemptResults.justContinue();
                }
            };
            try {
                poller.runPoller(sleepSeconds, durationMinutes, attemptMaker);
            } catch (PollerStoppedException e) {
                if (e.getCause() instanceof MissingPermissionException missingPermission) {
                    throw missingPermission;
                } else if (e.getCause() != null) {
                    throw new CloudConnectorException("Failed to check the dependencies of the CloudFormation stack's security groups: "
                            + e.getCause().getMessage(), e.getCause());
                }
                String message = "The CloudFormation stack's security groups are still in use by resources outside the old CloudFormation stack, "
                        + "so the stack cannot be deleted. %s. Please remove these dependencies and retry the operation.";
                throw new CloudConnectorException(String.format(message, describe(lastObserved.get())), e);
            }
        }
    }

    public String describeCloudFormationSecurityGroupDependencies(AuthenticatedContext ac, String cfStackName) {
        try {
            AmazonCloudFormationClient cfClient = cloudFormationClient(ac);
            Set<String> securityGroupIds = getCloudFormationSecurityGroupIds(cfStackName, cfClient);
            String description = "";
            if (!securityGroupIds.isEmpty()) {
                AmazonEc2Client ec2Client = new AuthenticatedContextView(ac).getAmazonEC2Client();
                description = describe(findDependents(ec2Client, securityGroupIds, getLoadBalancerEniDescriptions(cfStackName, cfClient)));
            }
            return description;
        } catch (MissingPermissionException e) {
            LOGGER.warn("Cannot look up the dependencies of the CloudFormation stack's security groups, the {} permission is missing", e.getPermission(), e);
            return String.format("The resources using the stack's security groups could not be listed because the credential is missing the %s permission.",
                    e.getPermission());
        } catch (Exception e) {
            LOGGER.warn("Failed to look up the dependencies of the CloudFormation stack's security groups", e);
            return "";
        }
    }

    private AmazonCloudFormationClient cloudFormationClient(AuthenticatedContext ac) {
        return awsClient.createCloudFormationClient(new AwsCredentialView(ac.getCloudCredential()), new AuthenticatedContextView(ac).getRegion());
    }

    private Set<String> getLoadBalancerEniDescriptions(String cfStackName, AmazonCloudFormationClient cfClient) {
        return lookup(DESCRIBE_STACK_RESOURCES_PERMISSION, () -> cfStackUtil.getLoadbalancersArns(cfStackName, cfClient)).stream()
                .filter(StringUtils::isNotBlank)
                .map(arn -> "ELB " + StringUtils.substringAfter(arn, "loadbalancer/"))
                .collect(Collectors.toSet());
    }

    private Set<String> getCloudFormationSecurityGroupIds(String cfStackName, AmazonCloudFormationClient cfClient) {
        try {
            return lookup(DESCRIBE_STACK_RESOURCES_PERMISSION, () -> cfStackUtil.getSecurityGroupIds(cfStackName, cfClient)).stream()
                    .filter(StringUtils::isNotBlank)
                    .collect(Collectors.toSet());
        } catch (CloudFormationException e) {
            if (stackDoesNotExist(e, cfStackName)) {
                LOGGER.info("The CloudFormation stack {} does not exist anymore, so nothing can hold its security groups", cfStackName);
                return Set.of();
            } else {
                throw e;
            }
        }
    }

    private boolean stackDoesNotExist(CloudFormationException e, String cfStackName) {
        String errorMessage = e.awsErrorDetails() == null ? null : e.awsErrorDetails().errorMessage();
        return StringUtils.contains(errorMessage, cfStackName) && StringUtils.contains(errorMessage, "does not exist");
    }

    private String describe(Map<String, List<String>> dependents) {
        return dependents.entrySet().stream()
                .map(entry -> String.format("%s is used by: %s", entry.getKey(), String.join("; ", entry.getValue())))
                .collect(Collectors.joining(". "));
    }

    private Map<String, List<String>> findDependents(AmazonEc2Client ec2Client, Set<String> securityGroupIds, Set<String> ownLoadBalancerEniDescriptions) {
        Map<String, List<String>> dependents = new TreeMap<>();
        findNetworkInterfaces(ec2Client, securityGroupIds).stream()
                .filter(networkInterface -> !ownLoadBalancerEniDescriptions.contains(networkInterface.description()))
                .forEach(networkInterface -> networkInterface.groups().stream()
                        .map(GroupIdentifier::groupId)
                        .filter(securityGroupIds::contains)
                        .forEach(groupId -> dependents.computeIfAbsent(groupId, key -> new ArrayList<>()).add(describe(networkInterface))));
        addReferencingRules(ec2Client, securityGroupIds, dependents, "ip-permission.group-id", "inbound", SecurityGroup::ipPermissions);
        addReferencingRules(ec2Client, securityGroupIds, dependents, "egress.ip-permission.group-id", "outbound", SecurityGroup::ipPermissionsEgress);
        return dependents;
    }

    private List<NetworkInterface> findNetworkInterfaces(AmazonEc2Client ec2Client, Set<String> securityGroupIds) {
        return lookup(DESCRIBE_NETWORK_INTERFACES_PERMISSION, () -> ec2Client.describeNetworkInterfacesPaginator(DescribeNetworkInterfacesRequest.builder()
                        .filters(Filter.builder().name("group-id").values(securityGroupIds).build())
                        .maxResults(DESCRIBE_PAGE_SIZE)
                        .build())
                .networkInterfaces().stream()
                .toList());
    }

    private void addReferencingRules(AmazonEc2Client ec2Client, Set<String> securityGroupIds, Map<String, List<String>> dependents, String filterName,
            String direction, Function<SecurityGroup, List<IpPermission>> permissions) {
        lookup(DESCRIBE_SECURITY_GROUPS_PERMISSION, () -> ec2Client.describeSecurityGroupsPaginator(DescribeSecurityGroupsRequest.builder()
                        .filters(Filter.builder().name(filterName).values(securityGroupIds).build())
                        .maxResults(DESCRIBE_PAGE_SIZE)
                        .build())
                .securityGroups().stream()
                .toList()).stream()
                .filter(referencingGroup -> !securityGroupIds.contains(referencingGroup.groupId()))
                .forEach(referencingGroup -> permissions.apply(referencingGroup).stream()
                        .flatMap(permission -> permission.userIdGroupPairs().stream())
                        .filter(pair -> securityGroupIds.contains(pair.groupId()))
                        .filter(pair -> !peerVpcReference(pair, referencingGroup))
                        .map(UserIdGroupPair::groupId)
                        .distinct()
                        .forEach(groupId -> dependents.computeIfAbsent(groupId, key -> new ArrayList<>())
                                .add(String.format("%s rule of security group %s (%s)", direction, referencingGroup.groupId(),
                                        referencingGroup.groupName()))));
    }

    private <T> T lookup(String permission, Supplier<T> lookup) {
        try {
            return lookup.get();
        } catch (AwsServiceException e) {
            if (e.awsErrorDetails() != null && StringUtils.equalsAny(e.awsErrorDetails().errorCode(), UNAUTHORIZED_OPERATION, ACCESS_DENIED)) {
                throw new MissingPermissionException(permission, e);
            } else {
                throw e;
            }
        }
    }

    private boolean peerVpcReference(UserIdGroupPair pair, SecurityGroup referencingGroup) {
        boolean peerVpcReference = StringUtils.isNotBlank(pair.vpcPeeringConnectionId())
                || (StringUtils.isNotBlank(pair.vpcId()) && !pair.vpcId().equals(referencingGroup.vpcId()));
        if (peerVpcReference) {
            LOGGER.debug("Security group {} references {} from the peer VPC {} (peering connection: {}), it does not block the stack deletion",
                    referencingGroup.groupId(), pair.groupId(), pair.vpcId(), pair.vpcPeeringConnectionId());
        }
        return peerVpcReference;
    }

    private String describe(NetworkInterface networkInterface) {
        List<String> details = new ArrayList<>();
        details.add("status: " + networkInterface.statusAsString());
        if (networkInterface.attachment() != null) {
            if (StringUtils.isNotBlank(networkInterface.attachment().instanceId())) {
                details.add("attached to instance " + networkInterface.attachment().instanceId());
            } else if (StringUtils.isNotBlank(networkInterface.attachment().instanceOwnerId())) {
                details.add("attached to a resource owned by " + networkInterface.attachment().instanceOwnerId());
            }
        }
        if (StringUtils.isNotBlank(networkInterface.description())) {
            details.add("description: '" + networkInterface.description() + "'");
        }
        return String.format("network interface %s (%s)", networkInterface.networkInterfaceId(), String.join(", ", details));
    }

    private static final class MissingPermissionException extends RuntimeException {

        private final String permission;

        private MissingPermissionException(String permission, Throwable cause) {
            super("The credential is missing the " + permission + " permission", cause);
            this.permission = permission;
        }

        private String getPermission() {
            return permission;
        }
    }
}
