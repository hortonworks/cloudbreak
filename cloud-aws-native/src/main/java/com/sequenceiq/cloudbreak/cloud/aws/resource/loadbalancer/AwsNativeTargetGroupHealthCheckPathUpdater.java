package com.sequenceiq.cloudbreak.cloud.aws.resource.loadbalancer;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.dyngr.Polling;
import com.dyngr.core.AttemptResult;
import com.dyngr.core.AttemptResults;
import com.dyngr.exception.PollerStoppedException;
import com.sequenceiq.cloudbreak.cloud.aws.common.client.AmazonElasticLoadBalancingClient;
import com.sequenceiq.cloudbreak.cloud.aws.common.loadbalancer.AwsTargetGroup;

import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.DescribeTargetGroupsRequest;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.DescribeTargetHealthRequest;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.ModifyTargetGroupRequest;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.TargetGroup;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.TargetHealthStateEnum;

/**
 * Moves an existing target group to the health check path it would be created with today, for target groups that allow it
 * (see {@link AwsTargetGroup#isHealthCheckPathUpdateAllowed()}).
 * <p>
 * Changing the path makes the load balancer re-check its targets; for one to four seconds, about 15 to 20 seconds after the change,
 * new connections to that target group can fail. Each change is therefore followed by a wait until the targets are healthy again,
 * so target groups are switched one service at a time.
 * <p>
 * The update is best effort and never fails the calling flow: if it fails (for example, because the credential does not allow
 * {@code elasticloadbalancing:ModifyTargetGroup}, or the AWS API is throttled), the target group keeps its current health check.
 * The only exception is an interrupted thread, which is rethrown so that no further target group is changed without the wait.
 */
@Service
public class AwsNativeTargetGroupHealthCheckPathUpdater {

    private static final Logger LOGGER = LoggerFactory.getLogger(AwsNativeTargetGroupHealthCheckPathUpdater.class);

    private static final String ACCESS_DENIED_ERROR_CODE = "AccessDenied";

    private static final Set<TargetHealthStateEnum> SETTLED_STATES = Set.of(TargetHealthStateEnum.HEALTHY, TargetHealthStateEnum.UNUSED,
            TargetHealthStateEnum.DRAINING);

    @Value("${cb.aws.loadbalancer.healthcheck.path-update.settle-seconds:25}")
    private int settleSeconds;

    @Value("${cb.aws.loadbalancer.healthcheck.path-update.max-wait-seconds:90}")
    private int maxWaitSeconds;

    @Value("${cb.aws.loadbalancer.healthcheck.path-update.poll-seconds:5}")
    private int pollSeconds;

    public void updateIfNeeded(AmazonElasticLoadBalancingClient client, AwsTargetGroup targetGroup, String targetGroupArn) {
        String desiredPath = targetGroup.getHealthCheckPath();
        if (targetGroup.isHealthCheckPathUpdateAllowed() && StringUtils.isNotBlank(desiredPath)) {
            try {
                updatePath(client, targetGroupArn, desiredPath);
            } catch (RuntimeException e) {
                if (Thread.currentThread().isInterrupted()) {
                    LOGGER.warn("Interrupted while changing the health check path of target group '{}'", targetGroupArn);
                    throw e;
                }
                logUpdateFailure(targetGroupArn, e);
            }
        }
    }

    private void updatePath(AmazonElasticLoadBalancingClient client, String targetGroupArn, String desiredPath) {
        String currentPath = client.describeTargetGroup(DescribeTargetGroupsRequest.builder().targetGroupArns(targetGroupArn).build())
                .targetGroups().stream()
                .findFirst()
                .map(TargetGroup::healthCheckPath)
                .orElse(null);
        if (Objects.equals(currentPath, desiredPath)) {
            LOGGER.debug("Target group '{}' already uses health check path '{}'", targetGroupArn, desiredPath);
        } else {
            LOGGER.info("Changing health check path of target group '{}' from '{}' to '{}'", targetGroupArn, currentPath, desiredPath);
            client.modifyTargetGroup(ModifyTargetGroupRequest.builder()
                    .targetGroupArn(targetGroupArn)
                    .healthCheckPath(desiredPath)
                    .build());
            waitUntilTargetsSettle(client, targetGroupArn);
        }
    }

    /**
     * Polls the target health until every target is settled, but not before {@code settleSeconds}, because the re-check starts some
     * seconds after the change. A failed describe call, for example a throttled one, does not end the wait.
     */
    private void waitUntilTargetsSettle(AmazonElasticLoadBalancingClient client, String targetGroupArn) {
        long start = System.nanoTime();
        try {
            Polling.stopAfterDelay(maxWaitSeconds, TimeUnit.SECONDS)
                    .waitPeriodly(pollSeconds, TimeUnit.SECONDS)
                    .stopIfException(false)
                    .run(() -> checkTargetsSettled(client, targetGroupArn, start));
        } catch (PollerStoppedException e) {
            LOGGER.warn("Targets of '{}' did not settle within {}s after the health check path change, continuing.", targetGroupArn, maxWaitSeconds);
        }
    }

    private AttemptResult<Void> checkTargetsSettled(AmazonElasticLoadBalancingClient client, String targetGroupArn, long start) {
        long elapsedSeconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start);
        List<TargetHealthStateEnum> states = client.describeTargetHealth(DescribeTargetHealthRequest.builder().targetGroupArn(targetGroupArn).build())
                .targetHealthDescriptions().stream()
                .map(description -> description.targetHealth().state())
                .toList();
        AttemptResult<Void> result;
        if (elapsedSeconds >= settleSeconds && SETTLED_STATES.containsAll(states)) {
            LOGGER.info("Targets of '{}' are healthy {}s after the health check path change: {}", targetGroupArn, elapsedSeconds, states);
            result = AttemptResults.justFinish();
        } else {
            LOGGER.debug("Targets of '{}' {}s after the health check path change: {}", targetGroupArn, elapsedSeconds, states);
            result = AttemptResults.justContinue();
        }
        return result;
    }

    private void logUpdateFailure(String targetGroupArn, RuntimeException e) {
        String errorCode = e instanceof AwsServiceException awsServiceException
                ? Optional.ofNullable(awsServiceException.awsErrorDetails()).map(AwsErrorDetails::errorCode).orElse(null)
                : null;
        if (ACCESS_DENIED_ERROR_CODE.equals(errorCode)) {
            LOGGER.warn("Not allowed to change the health check path of target group '{}', it keeps its current health check: {}", targetGroupArn,
                    e.getMessage());
        } else {
            LOGGER.warn("Could not change the health check path of target group '{}', it keeps its current health check. Error code: '{}'",
                    targetGroupArn, errorCode, e);
        }
    }
}
