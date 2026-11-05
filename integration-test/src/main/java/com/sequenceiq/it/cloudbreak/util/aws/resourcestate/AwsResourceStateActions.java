package com.sequenceiq.it.cloudbreak.util.aws.resourcestate;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.it.cloudbreak.exception.TestFailException;
import com.sequenceiq.it.cloudbreak.util.aws.AwsClientFactory;

import software.amazon.awssdk.arns.Arn;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.services.cloudformation.CloudFormationClient;
import software.amazon.awssdk.services.cloudformation.model.Stack;
import software.amazon.awssdk.services.cloudformation.model.StackStatus;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.cloudwatch.model.MetricAlarm;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.Image;
import software.amazon.awssdk.services.ec2.model.ImageState;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.InstanceState;
import software.amazon.awssdk.services.ec2.model.InstanceStateName;
import software.amazon.awssdk.services.ec2.model.Reservation;
import software.amazon.awssdk.services.ec2.model.Subnet;
import software.amazon.awssdk.services.ec2.model.Volume;
import software.amazon.awssdk.services.ec2.model.VolumeState;
import software.amazon.awssdk.services.ec2.model.Vpc;
import software.amazon.awssdk.services.elasticloadbalancingv2.ElasticLoadBalancingV2Client;
import software.amazon.awssdk.services.rds.RdsClient;
import software.amazon.awssdk.services.rds.model.DBInstance;
import software.amazon.awssdk.services.rds.model.DBSubnetGroup;

/**
 * Describes resources one by one through their own service APIs to tell whether they still exist and in which state.
 * The Resource Groups Tagging API is not used for this, because it can return already deleted resources for a while.
 */
@Component
public class AwsResourceStateActions {

    private static final Logger LOGGER = LoggerFactory.getLogger(AwsResourceStateActions.class);

    private static final String EXISTS = "EXISTS";

    private static final String RDS_DELETED_STATUS = "deleted";

    private static final Set<String> NOT_FOUND_ERROR_CODE_SUFFIXES = Set.of("NotFound", "NotFoundFault");

    private static final String CLOUDFORMATION_VALIDATION_ERROR_CODE = "ValidationError";

    private static final int BAD_REQUEST_STATUS_CODE = 400;

    private static final int INTERNAL_SERVER_ERROR_STATUS_CODE = 500;

    @Inject
    private AwsClientFactory awsClientFactory;

    /**
     * @param arns ARNs of the resources, as returned by the Resource Groups Tagging API
     * @return the state of every resource that still exists by ARN; the deleted resources are not part of the result
     */
    public Map<String, String> getStatesOfExistingResources(Collection<String> arns) {
        Map<String, String> existingResourceStates = new HashMap<>();
        try (Ec2Client ec2Client = awsClientFactory.build(Ec2Client.builder());
                RdsClient rdsClient = awsClientFactory.build(RdsClient.builder());
                ElasticLoadBalancingV2Client elbClient = awsClientFactory.build(ElasticLoadBalancingV2Client.builder());
                CloudFormationClient cfClient = awsClientFactory.build(CloudFormationClient.builder());
                CloudWatchClient cloudWatchClient = awsClientFactory.build(CloudWatchClient.builder())) {
            for (String arn : arns) {
                Arn parsedArn = Arn.fromString(arn);
                Optional<String> state = switch (parsedArn.service()) {
                    case "ec2" -> getEc2ResourceState(ec2Client, parsedArn);
                    case "rds" -> getRdsResourceState(rdsClient, parsedArn);
                    case "elasticloadbalancing" -> getLoadBalancingResourceState(elbClient, parsedArn);
                    case "cloudformation" -> getCloudFormationStackState(cfClient, parsedArn);
                    case "cloudwatch" -> getCloudWatchAlarmState(cloudWatchClient, parsedArn);
                    default -> unsupportedResourceType(parsedArn);
                };
                LOGGER.info("RESOURCE LEAK CHECK: AWS resource {} state: {}", arn, state.orElse("NOT FOUND"));
                state.ifPresent(s -> existingResourceStates.put(arn, s));
            }
        }
        return existingResourceStates;
    }

    private Optional<String> getEc2ResourceState(Ec2Client ec2Client, Arn arn) {
        String id = arn.resource().resource();
        return switch (resourceType(arn)) {
            case "instance" -> describeIfFound(() -> ec2Client.describeInstances(r -> r.instanceIds(id)).reservations().stream()
                    .map(Reservation::instances)
                    .flatMap(List::stream)
                    .map(Instance::state)
                    .filter(state -> state.name() != InstanceStateName.TERMINATED)
                    .map(InstanceState::nameAsString)
                    .findFirst());
            case "volume" -> describeIfFound(() -> ec2Client.describeVolumes(r -> r.volumeIds(id)).volumes().stream()
                    .map(Volume::state)
                    .filter(state -> state != VolumeState.DELETED)
                    .map(VolumeState::toString)
                    .findFirst());
            case "image" -> describeIfFound(() -> ec2Client.describeImages(r -> r.imageIds(id)).images().stream()
                    .map(Image::state)
                    .filter(state -> state != ImageState.DEREGISTERED)
                    .map(ImageState::toString)
                    .findFirst());
            case "elastic-ip" -> describeIfFound(() -> ec2Client.describeAddresses(r -> r.allocationIds(id)).addresses().stream()
                    .map(address -> EXISTS)
                    .findFirst());
            case "security-group" -> describeIfFound(() -> ec2Client.describeSecurityGroups(r -> r.groupIds(id)).securityGroups().stream()
                    .map(securityGroup -> EXISTS)
                    .findFirst());
            case "subnet" -> describeIfFound(() -> ec2Client.describeSubnets(r -> r.subnetIds(id)).subnets().stream()
                    .map(Subnet::stateAsString)
                    .findFirst());
            case "vpc" -> describeIfFound(() -> ec2Client.describeVpcs(r -> r.vpcIds(id)).vpcs().stream()
                    .map(Vpc::stateAsString)
                    .findFirst());
            default -> unsupportedResourceType(arn);
        };
    }

    private Optional<String> getRdsResourceState(RdsClient rdsClient, Arn arn) {
        String name = arn.resource().resource();
        return switch (resourceType(arn)) {
            case "db" -> describeIfFound(() -> rdsClient.describeDBInstances(r -> r.dbInstanceIdentifier(name)).dbInstances().stream()
                    .map(DBInstance::dbInstanceStatus)
                    .filter(status -> !RDS_DELETED_STATUS.equalsIgnoreCase(status))
                    .findFirst());
            case "subgrp" -> describeIfFound(() -> rdsClient.describeDBSubnetGroups(r -> r.dbSubnetGroupName(name)).dbSubnetGroups().stream()
                    .map(DBSubnetGroup::subnetGroupStatus)
                    .findFirst());
            case "pg" -> describeIfFound(() -> rdsClient.describeDBParameterGroups(r -> r.dbParameterGroupName(name)).dbParameterGroups().stream()
                    .map(parameterGroup -> EXISTS)
                    .findFirst());
            default -> unsupportedResourceType(arn);
        };
    }

    private Optional<String> getLoadBalancingResourceState(ElasticLoadBalancingV2Client elbClient, Arn arn) {
        String fullArn = arn.toString();
        return switch (resourceType(arn)) {
            case "loadbalancer" -> describeIfFound(() -> elbClient.describeLoadBalancers(r -> r.loadBalancerArns(fullArn)).loadBalancers().stream()
                    .map(loadBalancer -> loadBalancer.state() == null ? EXISTS : loadBalancer.state().codeAsString())
                    .findFirst());
            case "listener" -> describeIfFound(() -> elbClient.describeListeners(r -> r.listenerArns(fullArn)).listeners().stream()
                    .map(listener -> EXISTS)
                    .findFirst());
            case "targetgroup" -> describeIfFound(() -> elbClient.describeTargetGroups(r -> r.targetGroupArns(fullArn)).targetGroups().stream()
                    .map(targetGroup -> EXISTS)
                    .findFirst());
            default -> unsupportedResourceType(arn);
        };
    }

    private Optional<String> getCloudFormationStackState(CloudFormationClient cfClient, Arn arn) {
        String fullArn = arn.toString();
        return switch (resourceType(arn)) {
            // describing by the stack id (the full ARN) returns the deleted stacks too, with DELETE_COMPLETE status
            case "stack" -> describeIfFound(() -> cfClient.describeStacks(r -> r.stackName(fullArn)).stacks().stream()
                    .map(Stack::stackStatus)
                    .filter(status -> status != StackStatus.DELETE_COMPLETE)
                    .map(StackStatus::toString)
                    .findFirst());
            default -> unsupportedResourceType(arn);
        };
    }

    private Optional<String> getCloudWatchAlarmState(CloudWatchClient cloudWatchClient, Arn arn) {
        String alarmName = arn.resource().resource();
        return switch (resourceType(arn)) {
            case "alarm" -> describeIfFound(() -> cloudWatchClient.describeAlarms(r -> r.alarmNames(alarmName)).metricAlarms().stream()
                    .map(MetricAlarm::stateValueAsString)
                    .findFirst());
            default -> unsupportedResourceType(arn);
        };
    }

    private Optional<String> describeIfFound(Supplier<Optional<String>> describe) {
        try {
            return describe.get();
        } catch (AwsServiceException e) {
            if (isNotFound(e)) {
                LOGGER.debug("RESOURCE LEAK CHECK: Resource not found: {}", e.getMessage());
                return Optional.empty();
            } else if (isNonTransientClientError(e)) {
                throw new TestFailException(String.format("RESOURCE LEAK CHECK: Cannot describe AWS resource: %s", e.getMessage()), e);
            }
            throw e;
        }
    }

    // AWS returns some of the throttling errors with 400 status code, e.g. RDS Throttling, so those must be retried
    private boolean isNonTransientClientError(AwsServiceException e) {
        int statusCode = e.statusCode();
        return statusCode >= BAD_REQUEST_STATUS_CODE && statusCode < INTERNAL_SERVER_ERROR_STATUS_CODE && !e.isThrottlingException();
    }

    private boolean isNotFound(AwsServiceException e) {
        if (e.awsErrorDetails() == null || e.awsErrorDetails().errorCode() == null) {
            return false;
        }
        String errorCode = e.awsErrorDetails().errorCode();
        if (CLOUDFORMATION_VALIDATION_ERROR_CODE.equals(errorCode)) {
            return e.awsErrorDetails().errorMessage() != null && e.awsErrorDetails().errorMessage().contains("does not exist");
        }
        return NOT_FOUND_ERROR_CODE_SUFFIXES.stream().anyMatch(errorCode::endsWith);
    }

    private String resourceType(Arn arn) {
        return arn.resource().resourceType().orElse("");
    }

    private Optional<String> unsupportedResourceType(Arn arn) {
        throw new TestFailException(String.format("RESOURCE LEAK CHECK: Unsupported AWS resource type '%s:%s' for ARN %s", arn.service(),
                resourceType(arn), arn));
    }
}
