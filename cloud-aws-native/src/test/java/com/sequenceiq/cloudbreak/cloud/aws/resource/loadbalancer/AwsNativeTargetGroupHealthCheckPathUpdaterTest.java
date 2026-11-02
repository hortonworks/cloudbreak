package com.sequenceiq.cloudbreak.cloud.aws.resource.loadbalancer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.dyngr.exception.PollerInterruptedException;
import com.sequenceiq.cloudbreak.cloud.aws.common.client.AmazonElasticLoadBalancingClient;
import com.sequenceiq.cloudbreak.cloud.aws.common.loadbalancer.AwsLoadBalancerScheme;
import com.sequenceiq.cloudbreak.cloud.aws.common.loadbalancer.AwsTargetGroup;
import com.sequenceiq.cloudbreak.cloud.exception.CloudConnectorException;
import com.sequenceiq.cloudbreak.service.retry.Retry.ActionFailedException;

import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.DescribeTargetGroupsResponse;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.DescribeTargetHealthResponse;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.ModifyTargetGroupRequest;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.ProtocolEnum;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.TargetGroup;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.TargetHealth;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.TargetHealthDescription;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.TargetHealthStateEnum;

@ExtendWith(MockitoExtension.class)
class AwsNativeTargetGroupHealthCheckPathUpdaterTest {

    private static final String ARN = "aTargetGroupArn";

    private static final String SCOPED_PATH = "/lb-health-check?scope=dns";

    @Mock
    private AmazonElasticLoadBalancingClient client;

    @InjectMocks
    private AwsNativeTargetGroupHealthCheckPathUpdater underTest;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(underTest, "settleSeconds", 0);
        ReflectionTestUtils.setField(underTest, "maxWaitSeconds", 0);
        ReflectionTestUtils.setField(underTest, "pollSeconds", 0);
    }

    @AfterEach
    void clearInterruptFlag() {
        Thread.interrupted();
    }

    @Test
    void testChangesPathWhenAllowedAndDifferent() {
        currentPath("/lb-health-check");
        targetStates(TargetHealthStateEnum.HEALTHY, TargetHealthStateEnum.HEALTHY);

        underTest.updateIfNeeded(client, targetGroup(SCOPED_PATH, true), ARN);

        ArgumentCaptor<ModifyTargetGroupRequest> request = ArgumentCaptor.forClass(ModifyTargetGroupRequest.class);
        verify(client).modifyTargetGroup(request.capture());
        assertThat(request.getValue().targetGroupArn()).isEqualTo(ARN);
        assertThat(request.getValue().healthCheckPath()).isEqualTo(SCOPED_PATH);
        assertThat(request.getValue().healthCheckIntervalSeconds()).isNull();
        assertThat(request.getValue().healthyThresholdCount()).isNull();
        verify(client).describeTargetHealth(any());
    }

    @Test
    void testDoesNothingWhenNotAllowed() {
        underTest.updateIfNeeded(client, targetGroup(SCOPED_PATH, false), ARN);

        verifyNoInteractions(client);
    }

    @Test
    void testDoesNothingWithoutDesiredPath() {
        underTest.updateIfNeeded(client, targetGroup(null, true), ARN);

        verifyNoInteractions(client);
    }

    @Test
    void testDoesNotModifyWhenPathAlreadyMatches() {
        currentPath(SCOPED_PATH);

        underTest.updateIfNeeded(client, targetGroup(SCOPED_PATH, true), ARN);

        verify(client, never()).modifyTargetGroup(any());
        verify(client, never()).describeTargetHealth(any());
    }

    @Test
    void testAccessDeniedIsLoggedNotThrown() {
        currentPath("/lb-health-check");
        when(client.modifyTargetGroup(any())).thenThrow(AwsServiceException.builder()
                .awsErrorDetails(AwsErrorDetails.builder().errorCode("AccessDenied").build())
                .message("not authorized to perform: elasticloadbalancing:ModifyTargetGroup")
                .build());

        underTest.updateIfNeeded(client, targetGroup(SCOPED_PATH, true), ARN);

        verify(client, never()).describeTargetHealth(any());
    }

    @Test
    void testDescribeFailureIsLoggedNotThrown() {
        when(client.describeTargetGroup(any())).thenThrow(AwsServiceException.builder().message("throttled").build());

        underTest.updateIfNeeded(client, targetGroup(SCOPED_PATH, true), ARN);

        verify(client, never()).modifyTargetGroup(any());
    }

    @Test
    void testWaitsUntilTargetsAreHealthyAgain() {
        ReflectionTestUtils.setField(underTest, "maxWaitSeconds", 60);
        currentPath("/lb-health-check");
        when(client.describeTargetHealth(any()))
                .thenReturn(health(TargetHealthStateEnum.INITIAL, TargetHealthStateEnum.HEALTHY))
                .thenReturn(health(TargetHealthStateEnum.UNHEALTHY, TargetHealthStateEnum.HEALTHY))
                .thenReturn(health(TargetHealthStateEnum.HEALTHY, TargetHealthStateEnum.UNUSED));

        underTest.updateIfNeeded(client, targetGroup(SCOPED_PATH, true), ARN);

        verify(client, times(3)).describeTargetHealth(any());
    }

    @Test
    void testStopsWaitingAfterMaxWait() {
        currentPath("/lb-health-check");
        targetStates(TargetHealthStateEnum.UNHEALTHY);

        underTest.updateIfNeeded(client, targetGroup(SCOPED_PATH, true), ARN);

        verify(client, times(1)).describeTargetHealth(any());
    }

    @Test
    void testThrottledDescribeIsLoggedNotThrown() {
        when(client.describeTargetGroup(any())).thenThrow(new ActionFailedException("Rate exceeded"));

        underTest.updateIfNeeded(client, targetGroup(SCOPED_PATH, true), ARN);

        verify(client, never()).modifyTargetGroup(any());
    }

    @Test
    void testConnectionErrorOnModifyIsLoggedNotThrown() {
        currentPath("/lb-health-check");
        when(client.modifyTargetGroup(any())).thenThrow(SdkClientException.create("Unable to execute HTTP request"));

        underTest.updateIfNeeded(client, targetGroup(SCOPED_PATH, true), ARN);

        verify(client, never()).describeTargetHealth(any());
    }

    @Test
    void testDecodedAuthorizationFailureOnModifyIsLoggedNotThrown() {
        currentPath("/lb-health-check");
        when(client.modifyTargetGroup(any())).thenThrow(new CloudConnectorException("not authorized to perform: elasticloadbalancing:ModifyTargetGroup"));

        underTest.updateIfNeeded(client, targetGroup(SCOPED_PATH, true), ARN);

        verify(client, never()).describeTargetHealth(any());
    }

    @Test
    void testThrottledTargetHealthDoesNotEndTheWait() {
        ReflectionTestUtils.setField(underTest, "maxWaitSeconds", 60);
        currentPath("/lb-health-check");
        when(client.describeTargetHealth(any()))
                .thenThrow(new ActionFailedException("Rate exceeded"))
                .thenReturn(health(TargetHealthStateEnum.HEALTHY));

        underTest.updateIfNeeded(client, targetGroup(SCOPED_PATH, true), ARN);

        verify(client, times(2)).describeTargetHealth(any());
    }

    @Test
    void testInterruptWhileWaitingIsRethrown() {
        ReflectionTestUtils.setField(underTest, "maxWaitSeconds", 60);
        ReflectionTestUtils.setField(underTest, "pollSeconds", 1);
        currentPath("/lb-health-check");
        when(client.modifyTargetGroup(any())).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            return null;
        });
        targetStates(TargetHealthStateEnum.INITIAL);

        assertThatThrownBy(() -> underTest.updateIfNeeded(client, targetGroup(SCOPED_PATH, true), ARN))
                .isInstanceOf(PollerInterruptedException.class);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    @Test
    void testInterruptedAwsCallIsRethrown() {
        currentPath("/lb-health-check");
        when(client.modifyTargetGroup(any())).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            throw SdkClientException.create("Thread was interrupted");
        });

        assertThatThrownBy(() -> underTest.updateIfNeeded(client, targetGroup(SCOPED_PATH, true), ARN))
                .isInstanceOf(SdkClientException.class);
        verify(client, never()).describeTargetHealth(any());
    }

    private void currentPath(String path) {
        when(client.describeTargetGroup(any())).thenReturn(DescribeTargetGroupsResponse.builder()
                .targetGroups(TargetGroup.builder().targetGroupArn(ARN).healthCheckPath(path).build()).build());
    }

    private void targetStates(TargetHealthStateEnum... states) {
        when(client.describeTargetHealth(any())).thenReturn(health(states));
    }

    private DescribeTargetHealthResponse health(TargetHealthStateEnum... states) {
        return DescribeTargetHealthResponse.builder()
                .targetHealthDescriptions(Arrays.stream(states)
                        .map(state -> TargetHealthDescription.builder().targetHealth(TargetHealth.builder().state(state).build()).build())
                        .toList())
                .build();
    }

    private AwsTargetGroup targetGroup(String healthCheckPath, boolean updateAllowed) {
        AwsTargetGroup targetGroup = new AwsTargetGroup(AwsLoadBalancerScheme.INTERNAL, 53, ProtocolEnum.TCP_UDP, healthCheckPath, 5080,
                ProtocolEnum.HTTPS, false, 10, 2);
        targetGroup.setHealthCheckPathUpdateAllowed(updateAllowed);
        return targetGroup;
    }
}
