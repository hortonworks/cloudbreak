package com.sequenceiq.it.cloudbreak.util.aws.resourcestate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.junit.jupiter.params.provider.EnumSource.Mode.EXCLUDE;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.it.cloudbreak.exception.TestFailException;
import com.sequenceiq.it.cloudbreak.util.aws.AwsClientFactory;

import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.cloudformation.CloudFormationClient;
import software.amazon.awssdk.services.cloudformation.CloudFormationClientBuilder;
import software.amazon.awssdk.services.cloudformation.model.DescribeStacksRequest;
import software.amazon.awssdk.services.cloudformation.model.DescribeStacksResponse;
import software.amazon.awssdk.services.cloudformation.model.StackStatus;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClientBuilder;
import software.amazon.awssdk.services.cloudwatch.model.DescribeAlarmsRequest;
import software.amazon.awssdk.services.cloudwatch.model.DescribeAlarmsResponse;
import software.amazon.awssdk.services.cloudwatch.model.StateValue;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.Ec2ClientBuilder;
import software.amazon.awssdk.services.ec2.model.DescribeAddressesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeAddressesResponse;
import software.amazon.awssdk.services.ec2.model.DescribeImagesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeImagesResponse;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeInstancesResponse;
import software.amazon.awssdk.services.ec2.model.DescribeSecurityGroupsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeSecurityGroupsResponse;
import software.amazon.awssdk.services.ec2.model.DescribeSubnetsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeSubnetsResponse;
import software.amazon.awssdk.services.ec2.model.DescribeVolumesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeVolumesResponse;
import software.amazon.awssdk.services.ec2.model.DescribeVpcsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeVpcsResponse;
import software.amazon.awssdk.services.ec2.model.ImageState;
import software.amazon.awssdk.services.ec2.model.InstanceStateName;
import software.amazon.awssdk.services.ec2.model.SubnetState;
import software.amazon.awssdk.services.ec2.model.VolumeState;
import software.amazon.awssdk.services.ec2.model.VpcState;
import software.amazon.awssdk.services.elasticloadbalancingv2.ElasticLoadBalancingV2Client;
import software.amazon.awssdk.services.elasticloadbalancingv2.ElasticLoadBalancingV2ClientBuilder;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.DescribeListenersRequest;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.DescribeListenersResponse;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.DescribeLoadBalancersRequest;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.DescribeLoadBalancersResponse;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.DescribeTargetGroupsRequest;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.DescribeTargetGroupsResponse;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.LoadBalancerStateEnum;
import software.amazon.awssdk.services.rds.RdsClient;
import software.amazon.awssdk.services.rds.RdsClientBuilder;
import software.amazon.awssdk.services.rds.model.DescribeDbInstancesRequest;
import software.amazon.awssdk.services.rds.model.DescribeDbInstancesResponse;
import software.amazon.awssdk.services.rds.model.DescribeDbParameterGroupsRequest;
import software.amazon.awssdk.services.rds.model.DescribeDbParameterGroupsResponse;
import software.amazon.awssdk.services.rds.model.DescribeDbSubnetGroupsRequest;
import software.amazon.awssdk.services.rds.model.DescribeDbSubnetGroupsResponse;
import software.amazon.awssdk.utils.builder.SdkBuilder;

@ExtendWith(MockitoExtension.class)
class AwsResourceStateActionsTest {

    private static final String EXISTS = "EXISTS";

    private static final String ARN_PREFIX = "arn:aws:%s:eu-central-1:123456789012:";

    private static final String INSTANCE_ID = "i-0abc";

    private static final String INSTANCE_ARN = ec2Arn("instance/" + INSTANCE_ID);

    private static final String VOLUME_ID = "vol-0abc";

    private static final String VOLUME_ARN = ec2Arn("volume/" + VOLUME_ID);

    private static final String IMAGE_ID = "ami-0abc";

    // AMI ARNs have no account id
    private static final String IMAGE_ARN = "arn:aws:ec2:eu-central-1::image/" + IMAGE_ID;

    private static final String ALLOCATION_ID = "eipalloc-0abc";

    private static final String ELASTIC_IP_ARN = ec2Arn("elastic-ip/" + ALLOCATION_ID);

    private static final String SECURITY_GROUP_ID = "sg-0abc";

    private static final String SECURITY_GROUP_ARN = ec2Arn("security-group/" + SECURITY_GROUP_ID);

    private static final String SUBNET_ID = "subnet-0abc";

    private static final String SUBNET_ARN = ec2Arn("subnet/" + SUBNET_ID);

    private static final String VPC_ID = "vpc-0abc";

    private static final String VPC_ARN = ec2Arn("vpc/" + VPC_ID);

    private static final String DB_INSTANCE_NAME = "dbsvr-0abc";

    private static final String DB_INSTANCE_ARN = rdsArn("db:" + DB_INSTANCE_NAME);

    private static final String DB_SUBNET_GROUP_NAME = "dsg-dbsvr-0abc";

    private static final String DB_SUBNET_GROUP_ARN = rdsArn("subgrp:" + DB_SUBNET_GROUP_NAME);

    private static final String DB_PARAMETER_GROUP_NAME = "dpg-dbsvr-0abc";

    private static final String DB_PARAMETER_GROUP_ARN = rdsArn("pg:" + DB_PARAMETER_GROUP_NAME);

    private static final String LOAD_BALANCER_ARN = elbArn("loadbalancer/net/my-lb/50dc6c495c0c9188");

    private static final String LISTENER_ARN = elbArn("listener/net/my-lb/50dc6c495c0c9188/f2f7dc8efc522ab2");

    private static final String TARGET_GROUP_ARN = elbArn("targetgroup/my-tg/73e2d6bc24d8a067");

    private static final String STACK_ARN = String.format(ARN_PREFIX, "cloudformation") + "stack/my-stack/1c2fa620-982a-11e3-aff7-50e2416294e0";

    private static final String ALARM_NAME = INSTANCE_ID + "-Status-Check-Failed-System";

    private static final String ALARM_ARN = String.format(ARN_PREFIX, "cloudwatch") + "alarm:" + ALARM_NAME;

    @Mock
    private AwsClientFactory awsClientFactory;

    @Mock
    private Ec2Client ec2Client;

    @Mock
    private RdsClient rdsClient;

    @Mock
    private ElasticLoadBalancingV2Client elbClient;

    @Mock
    private CloudFormationClient cfClient;

    @Mock
    private CloudWatchClient cloudWatchClient;

    @InjectMocks
    private AwsResourceStateActions underTest;

    @BeforeEach
    void setUp() {
        when(awsClientFactory.build(any(Ec2ClientBuilder.class))).thenReturn(ec2Client);
        when(awsClientFactory.build(any(RdsClientBuilder.class))).thenReturn(rdsClient);
        when(awsClientFactory.build(any(ElasticLoadBalancingV2ClientBuilder.class))).thenReturn(elbClient);
        when(awsClientFactory.build(any(CloudFormationClientBuilder.class))).thenReturn(cfClient);
        when(awsClientFactory.build(any(CloudWatchClientBuilder.class))).thenReturn(cloudWatchClient);
    }

    @ParameterizedTest
    @EnumSource(value = InstanceStateName.class, names = {"TERMINATED", "UNKNOWN_TO_SDK_VERSION"}, mode = EXCLUDE)
    void testInstanceExists(InstanceStateName state) {
        when(ec2Client.describeInstances(request(DescribeInstancesRequest::builder, DescribeInstancesRequest.builder().instanceIds(INSTANCE_ID).build())))
                .thenReturn(instancesResponse(state));

        assertThat(underTest.getStatesOfExistingResources(List.of(INSTANCE_ARN))).containsExactly(entry(INSTANCE_ARN, state.toString()));
    }

    @Test
    void testTerminatedInstanceIsGone() {
        when(ec2Client.describeInstances(anyCustomizer())).thenReturn(instancesResponse(InstanceStateName.TERMINATED));

        assertThat(underTest.getStatesOfExistingResources(List.of(INSTANCE_ARN))).isEmpty();
    }

    @Test
    void testInstanceWithoutReservationIsGone() {
        when(ec2Client.describeInstances(anyCustomizer())).thenReturn(DescribeInstancesResponse.builder().build());

        assertThat(underTest.getStatesOfExistingResources(List.of(INSTANCE_ARN))).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = VolumeState.class, names = {"DELETED", "UNKNOWN_TO_SDK_VERSION"}, mode = EXCLUDE)
    void testVolumeExists(VolumeState state) {
        when(ec2Client.describeVolumes(request(DescribeVolumesRequest::builder, DescribeVolumesRequest.builder().volumeIds(VOLUME_ID).build())))
                .thenReturn(DescribeVolumesResponse.builder().volumes(volume -> volume.state(state)).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(VOLUME_ARN))).containsExactly(entry(VOLUME_ARN, state.toString()));
    }

    @ParameterizedTest
    @EnumSource(value = VolumeState.class, names = {"DELETED"})
    void testDeletedVolumeIsGone(VolumeState state) {
        when(ec2Client.describeVolumes(anyCustomizer()))
                .thenReturn(DescribeVolumesResponse.builder().volumes(volume -> volume.state(state)).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(VOLUME_ARN))).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = ImageState.class, names = {"DEREGISTERED", "UNKNOWN_TO_SDK_VERSION"}, mode = EXCLUDE)
    void testImageExists(ImageState state) {
        when(ec2Client.describeImages(request(DescribeImagesRequest::builder, DescribeImagesRequest.builder().imageIds(IMAGE_ID).build())))
                .thenReturn(DescribeImagesResponse.builder().images(image -> image.state(state)).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(IMAGE_ARN))).containsExactly(entry(IMAGE_ARN, state.toString()));
    }

    @Test
    void testDeregisteredImageIsGone() {
        when(ec2Client.describeImages(anyCustomizer()))
                .thenReturn(DescribeImagesResponse.builder().images(image -> image.state(ImageState.DEREGISTERED)).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(IMAGE_ARN))).isEmpty();
    }

    @Test
    void testElasticIpExists() {
        when(ec2Client.describeAddresses(request(DescribeAddressesRequest::builder, DescribeAddressesRequest.builder().allocationIds(ALLOCATION_ID).build())))
                .thenReturn(DescribeAddressesResponse.builder().addresses(address -> address.allocationId(ALLOCATION_ID)).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(ELASTIC_IP_ARN))).containsExactly(entry(ELASTIC_IP_ARN, EXISTS));
    }

    @Test
    void testSecurityGroupExists() {
        when(ec2Client.describeSecurityGroups(
                request(DescribeSecurityGroupsRequest::builder, DescribeSecurityGroupsRequest.builder().groupIds(SECURITY_GROUP_ID).build())))
                .thenReturn(DescribeSecurityGroupsResponse.builder().securityGroups(securityGroup -> securityGroup.groupId(SECURITY_GROUP_ID)).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(SECURITY_GROUP_ARN))).containsExactly(entry(SECURITY_GROUP_ARN, EXISTS));
    }

    @Test
    void testSubnetExists() {
        when(ec2Client.describeSubnets(request(DescribeSubnetsRequest::builder, DescribeSubnetsRequest.builder().subnetIds(SUBNET_ID).build())))
                .thenReturn(DescribeSubnetsResponse.builder().subnets(subnet -> subnet.state(SubnetState.AVAILABLE)).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(SUBNET_ARN))).containsExactly(entry(SUBNET_ARN, "available"));
    }

    @Test
    void testVpcExists() {
        when(ec2Client.describeVpcs(request(DescribeVpcsRequest::builder, DescribeVpcsRequest.builder().vpcIds(VPC_ID).build())))
                .thenReturn(DescribeVpcsResponse.builder().vpcs(vpc -> vpc.state(VpcState.AVAILABLE)).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(VPC_ARN))).containsExactly(entry(VPC_ARN, "available"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"available", "deleting", "stopped"})
    void testDbInstanceExists(String status) {
        when(rdsClient.describeDBInstances(
                request(DescribeDbInstancesRequest::builder, DescribeDbInstancesRequest.builder().dbInstanceIdentifier(DB_INSTANCE_NAME).build())))
                .thenReturn(DescribeDbInstancesResponse.builder().dbInstances(dbInstance -> dbInstance.dbInstanceStatus(status)).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(DB_INSTANCE_ARN))).containsExactly(entry(DB_INSTANCE_ARN, status));
    }

    @ParameterizedTest
    @ValueSource(strings = {"deleted", "DELETED"})
    void testDeletedDbInstanceIsGone(String status) {
        when(rdsClient.describeDBInstances(anyCustomizer()))
                .thenReturn(DescribeDbInstancesResponse.builder().dbInstances(dbInstance -> dbInstance.dbInstanceStatus(status)).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(DB_INSTANCE_ARN))).isEmpty();
    }

    @Test
    void testDbSubnetGroupExists() {
        when(rdsClient.describeDBSubnetGroups(
                request(DescribeDbSubnetGroupsRequest::builder, DescribeDbSubnetGroupsRequest.builder().dbSubnetGroupName(DB_SUBNET_GROUP_NAME).build())))
                .thenReturn(DescribeDbSubnetGroupsResponse.builder().dbSubnetGroups(subnetGroup -> subnetGroup.subnetGroupStatus("Complete")).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(DB_SUBNET_GROUP_ARN))).containsExactly(entry(DB_SUBNET_GROUP_ARN, "Complete"));
    }

    @Test
    void testDbParameterGroupExists() {
        when(rdsClient.describeDBParameterGroups(request(DescribeDbParameterGroupsRequest::builder,
                DescribeDbParameterGroupsRequest.builder().dbParameterGroupName(DB_PARAMETER_GROUP_NAME).build())))
                .thenReturn(DescribeDbParameterGroupsResponse.builder()
                        .dbParameterGroups(parameterGroup -> parameterGroup.dbParameterGroupName(DB_PARAMETER_GROUP_NAME))
                        .build());

        assertThat(underTest.getStatesOfExistingResources(List.of(DB_PARAMETER_GROUP_ARN))).containsExactly(entry(DB_PARAMETER_GROUP_ARN, EXISTS));
    }

    @Test
    void testLoadBalancerExistsIsDescribedByTheFullArn() {
        when(elbClient.describeLoadBalancers(
                request(DescribeLoadBalancersRequest::builder, DescribeLoadBalancersRequest.builder().loadBalancerArns(LOAD_BALANCER_ARN).build())))
                .thenReturn(DescribeLoadBalancersResponse.builder()
                        .loadBalancers(loadBalancer -> loadBalancer.state(state -> state.code(LoadBalancerStateEnum.ACTIVE)))
                        .build());

        assertThat(underTest.getStatesOfExistingResources(List.of(LOAD_BALANCER_ARN))).containsExactly(entry(LOAD_BALANCER_ARN, "active"));
    }

    @Test
    void testLoadBalancerWithoutStateExists() {
        when(elbClient.describeLoadBalancers(anyCustomizer()))
                .thenReturn(DescribeLoadBalancersResponse.builder().loadBalancers(loadBalancer -> loadBalancer.loadBalancerArn(LOAD_BALANCER_ARN)).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(LOAD_BALANCER_ARN))).containsExactly(entry(LOAD_BALANCER_ARN, EXISTS));
    }

    @Test
    void testListenerExistsIsDescribedByTheFullArn() {
        when(elbClient.describeListeners(request(DescribeListenersRequest::builder, DescribeListenersRequest.builder().listenerArns(LISTENER_ARN).build())))
                .thenReturn(DescribeListenersResponse.builder().listeners(listener -> listener.listenerArn(LISTENER_ARN)).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(LISTENER_ARN))).containsExactly(entry(LISTENER_ARN, EXISTS));
    }

    @Test
    void testTargetGroupExistsIsDescribedByTheFullArn() {
        when(elbClient.describeTargetGroups(
                request(DescribeTargetGroupsRequest::builder, DescribeTargetGroupsRequest.builder().targetGroupArns(TARGET_GROUP_ARN).build())))
                .thenReturn(DescribeTargetGroupsResponse.builder().targetGroups(targetGroup -> targetGroup.targetGroupArn(TARGET_GROUP_ARN)).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(TARGET_GROUP_ARN))).containsExactly(entry(TARGET_GROUP_ARN, EXISTS));
    }

    @ParameterizedTest
    @EnumSource(value = StackStatus.class, names = {"DELETE_COMPLETE", "UNKNOWN_TO_SDK_VERSION"}, mode = EXCLUDE)
    void testStackExistsIsDescribedByTheFullArn(StackStatus status) {
        when(cfClient.describeStacks(request(DescribeStacksRequest::builder, DescribeStacksRequest.builder().stackName(STACK_ARN).build())))
                .thenReturn(DescribeStacksResponse.builder().stacks(stack -> stack.stackStatus(status)).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(STACK_ARN))).containsExactly(entry(STACK_ARN, status.toString()));
    }

    @Test
    void testDeleteCompleteStackIsGone() {
        when(cfClient.describeStacks(anyCustomizer()))
                .thenReturn(DescribeStacksResponse.builder().stacks(stack -> stack.stackStatus(StackStatus.DELETE_COMPLETE)).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(STACK_ARN))).isEmpty();
    }

    @Test
    void testAlarmExists() {
        when(cloudWatchClient.describeAlarms(request(DescribeAlarmsRequest::builder, DescribeAlarmsRequest.builder().alarmNames(ALARM_NAME).build())))
                .thenReturn(DescribeAlarmsResponse.builder().metricAlarms(alarm -> alarm.stateValue(StateValue.OK)).build());

        assertThat(underTest.getStatesOfExistingResources(List.of(ALARM_ARN))).containsExactly(entry(ALARM_ARN, "OK"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("emptyDescribeResponses")
    void testEmptyDescribeResponseMeansGone(String arn, Function<AwsResourceStateActionsTest, Object> describeCall, Object emptyResponse) {
        when(describeCall.apply(this)).thenReturn(emptyResponse);

        assertThat(underTest.getStatesOfExistingResources(List.of(arn))).isEmpty();
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("notFoundErrors")
    void testNotFoundErrorMeansGone(String arn, String errorCode, String errorMessage, Function<AwsResourceStateActionsTest, Object> describeCall) {
        when(describeCall.apply(this)).thenThrow(awsServiceException(errorCode, errorMessage));

        assertThat(underTest.getStatesOfExistingResources(List.of(arn))).isEmpty();
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("otherErrors")
    void testOtherErrorIsRethrown(String arn, String errorCode, String errorMessage, Function<AwsResourceStateActionsTest, Object> describeCall) {
        AwsServiceException exception = awsServiceException(errorCode, errorMessage);
        when(describeCall.apply(this)).thenThrow(exception);

        assertThatThrownBy(() -> underTest.getStatesOfExistingResources(List.of(arn))).isSameAs(exception);
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({
            "400, Throttling",
            "400, RequestLimitExceeded",
            "429, TooManyRequestsException",
            "500, InternalFailure",
            "503, ServiceUnavailable"
    })
    void testTransientErrorIsRethrown(int statusCode, String errorCode) {
        AwsServiceException exception = awsServiceException(statusCode, errorCode);
        when(ec2Client.describeInstances(anyCustomizer())).thenThrow(exception);

        assertThatThrownBy(() -> underTest.getStatesOfExistingResources(List.of(INSTANCE_ARN))).isSameAs(exception);
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({
            "400, InvalidParameterValue",
            "403, UnauthorizedOperation",
            "403, AccessDenied"
    })
    void testNonTransientErrorThrowsTestFailExceptionAndClosesTheClients(int statusCode, String errorCode) {
        AwsServiceException exception = awsServiceException(statusCode, errorCode);
        when(ec2Client.describeInstances(anyCustomizer())).thenThrow(exception);

        assertThatThrownBy(() -> underTest.getStatesOfExistingResources(List.of(INSTANCE_ARN)))
                .isInstanceOf(TestFailException.class)
                .hasCause(exception);
        verifyClientsClosed();
    }

    @Test
    void testErrorWithoutErrorDetailsIsRethrown() {
        AwsServiceException exception = AwsServiceException.builder().message("boom").build();
        when(ec2Client.describeInstances(anyCustomizer())).thenThrow(exception);

        assertThatThrownBy(() -> underTest.getStatesOfExistingResources(List.of(INSTANCE_ARN))).isSameAs(exception);
    }

    @Test
    void testClientErrorIsRethrown() {
        SdkException exception = SdkClientException.create("Unable to execute HTTP request");
        when(ec2Client.describeInstances(anyCustomizer())).thenThrow(exception);

        assertThatThrownBy(() -> underTest.getStatesOfExistingResources(List.of(INSTANCE_ARN))).isSameAs(exception);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "arn:aws:s3:::my-bucket",
            "arn:aws:ec2:eu-central-1:123456789012:network-interface/eni-0abc",
            "arn:aws:rds:eu-central-1:123456789012:cluster:my-cluster",
            "arn:aws:elasticloadbalancing:eu-central-1:123456789012:listener-rule/net/my-lb/50dc6c495c0c9188/f2f7dc8efc522ab2/9683b2d02a6cabee",
            "arn:aws:cloudformation:eu-central-1:123456789012:stackset/my-stack-set:1c2fa620-982a-11e3-aff7-50e2416294e0",
            "arn:aws:cloudwatch::123456789012:dashboard/my-dashboard"
    })
    void testUnsupportedResourceTypeThrowsAndClosesTheClients(String arn) {
        assertThatThrownBy(() -> underTest.getStatesOfExistingResources(List.of(arn)))
                .isInstanceOf(TestFailException.class)
                .hasMessageContaining("Unsupported AWS resource type")
                .hasMessageContaining(arn);

        verifyClientsClosed();
        verifyNoMoreInteractions(ec2Client, rdsClient, elbClient, cfClient, cloudWatchClient);
    }

    @Test
    void testOnlyTheExistingResourcesAreReturnedAndTheClientsAreClosed() {
        when(ec2Client.describeInstances(anyCustomizer())).thenReturn(instancesResponse(InstanceStateName.RUNNING));
        when(rdsClient.describeDBInstances(anyCustomizer())).thenThrow(awsServiceException("DBInstanceNotFound", "DBInstance dbsvr-0abc not found."));
        when(cfClient.describeStacks(anyCustomizer()))
                .thenReturn(DescribeStacksResponse.builder().stacks(stack -> stack.stackStatus(StackStatus.DELETE_IN_PROGRESS)).build());

        Map<String, String> result = underTest.getStatesOfExistingResources(List.of(INSTANCE_ARN, DB_INSTANCE_ARN, STACK_ARN));

        assertThat(result).containsOnly(entry(INSTANCE_ARN, "running"), entry(STACK_ARN, "DELETE_IN_PROGRESS"));
        verifyClientsClosed();
    }

    static Stream<Arguments> emptyDescribeResponses() {
        return Stream.of(
                Arguments.of(VOLUME_ARN, describeCall(t -> t.ec2Client.describeVolumes(anyCustomizer())), DescribeVolumesResponse.builder().build()),
                Arguments.of(IMAGE_ARN, describeCall(t -> t.ec2Client.describeImages(anyCustomizer())), DescribeImagesResponse.builder().build()),
                Arguments.of(ELASTIC_IP_ARN, describeCall(t -> t.ec2Client.describeAddresses(anyCustomizer())), DescribeAddressesResponse.builder().build()),
                Arguments.of(SECURITY_GROUP_ARN, describeCall(t -> t.ec2Client.describeSecurityGroups(anyCustomizer())),
                        DescribeSecurityGroupsResponse.builder().build()),
                Arguments.of(SUBNET_ARN, describeCall(t -> t.ec2Client.describeSubnets(anyCustomizer())), DescribeSubnetsResponse.builder().build()),
                Arguments.of(VPC_ARN, describeCall(t -> t.ec2Client.describeVpcs(anyCustomizer())), DescribeVpcsResponse.builder().build()),
                Arguments.of(DB_INSTANCE_ARN, describeCall(t -> t.rdsClient.describeDBInstances(anyCustomizer())),
                        DescribeDbInstancesResponse.builder().build()),
                Arguments.of(DB_SUBNET_GROUP_ARN, describeCall(t -> t.rdsClient.describeDBSubnetGroups(anyCustomizer())),
                        DescribeDbSubnetGroupsResponse.builder().build()),
                Arguments.of(DB_PARAMETER_GROUP_ARN, describeCall(t -> t.rdsClient.describeDBParameterGroups(anyCustomizer())),
                        DescribeDbParameterGroupsResponse.builder().build()),
                Arguments.of(LOAD_BALANCER_ARN, describeCall(t -> t.elbClient.describeLoadBalancers(anyCustomizer())),
                        DescribeLoadBalancersResponse.builder().build()),
                Arguments.of(LISTENER_ARN, describeCall(t -> t.elbClient.describeListeners(anyCustomizer())), DescribeListenersResponse.builder().build()),
                Arguments.of(TARGET_GROUP_ARN, describeCall(t -> t.elbClient.describeTargetGroups(anyCustomizer())),
                        DescribeTargetGroupsResponse.builder().build()),
                Arguments.of(STACK_ARN, describeCall(t -> t.cfClient.describeStacks(anyCustomizer())), DescribeStacksResponse.builder().build()),
                Arguments.of(ALARM_ARN, describeCall(t -> t.cloudWatchClient.describeAlarms(anyCustomizer())), DescribeAlarmsResponse.builder().build())
        );
    }

    static Stream<Arguments> notFoundErrors() {
        return Stream.of(
                Arguments.of(INSTANCE_ARN, "InvalidInstanceID.NotFound", "The instance ID 'i-0abc' does not exist",
                        describeCall(t -> t.ec2Client.describeInstances(anyCustomizer()))),
                Arguments.of(VOLUME_ARN, "InvalidVolume.NotFound", "The volume 'vol-0abc' does not exist.",
                        describeCall(t -> t.ec2Client.describeVolumes(anyCustomizer()))),
                Arguments.of(IMAGE_ARN, "InvalidAMIID.NotFound", "The image id '[ami-0abc]' does not exist",
                        describeCall(t -> t.ec2Client.describeImages(anyCustomizer()))),
                Arguments.of(ELASTIC_IP_ARN, "InvalidAllocationID.NotFound", "The allocation ID 'eipalloc-0abc' does not exist",
                        describeCall(t -> t.ec2Client.describeAddresses(anyCustomizer()))),
                Arguments.of(SECURITY_GROUP_ARN, "InvalidGroup.NotFound", "The security group 'sg-0abc' does not exist",
                        describeCall(t -> t.ec2Client.describeSecurityGroups(anyCustomizer()))),
                Arguments.of(SUBNET_ARN, "InvalidSubnetID.NotFound", "The subnet ID 'subnet-0abc' does not exist",
                        describeCall(t -> t.ec2Client.describeSubnets(anyCustomizer()))),
                Arguments.of(VPC_ARN, "InvalidVpcID.NotFound", "The vpc ID 'vpc-0abc' does not exist",
                        describeCall(t -> t.ec2Client.describeVpcs(anyCustomizer()))),
                Arguments.of(DB_INSTANCE_ARN, "DBInstanceNotFound", "DBInstance dbsvr-0abc not found.",
                        describeCall(t -> t.rdsClient.describeDBInstances(anyCustomizer()))),
                Arguments.of(DB_SUBNET_GROUP_ARN, "DBSubnetGroupNotFoundFault", "DB Subnet group 'dsg-dbsvr-0abc' not found.",
                        describeCall(t -> t.rdsClient.describeDBSubnetGroups(anyCustomizer()))),
                Arguments.of(DB_PARAMETER_GROUP_ARN, "DBParameterGroupNotFound", "DBParameterGroup not found: dpg-dbsvr-0abc",
                        describeCall(t -> t.rdsClient.describeDBParameterGroups(anyCustomizer()))),
                Arguments.of(LOAD_BALANCER_ARN, "LoadBalancerNotFound", "One or more load balancers not found",
                        describeCall(t -> t.elbClient.describeLoadBalancers(anyCustomizer()))),
                Arguments.of(LISTENER_ARN, "ListenerNotFound", "One or more listeners not found",
                        describeCall(t -> t.elbClient.describeListeners(anyCustomizer()))),
                Arguments.of(TARGET_GROUP_ARN, "TargetGroupNotFound", "One or more target groups not found",
                        describeCall(t -> t.elbClient.describeTargetGroups(anyCustomizer()))),
                Arguments.of(STACK_ARN, "ValidationError", "Stack with id " + STACK_ARN + " does not exist",
                        describeCall(t -> t.cfClient.describeStacks(anyCustomizer())))
        );
    }

    static Stream<Arguments> otherErrors() {
        return Stream.of(
                Arguments.of(INSTANCE_ARN, "UnauthorizedOperation", "You are not authorized to perform this operation.",
                        describeCall(t -> t.ec2Client.describeInstances(anyCustomizer()))),
                Arguments.of(DB_INSTANCE_ARN, "Throttling", "Rate exceeded",
                        describeCall(t -> t.rdsClient.describeDBInstances(anyCustomizer()))),
                Arguments.of(LOAD_BALANCER_ARN, "AccessDenied", "User is not authorized to perform: elasticloadbalancing:DescribeLoadBalancers",
                        describeCall(t -> t.elbClient.describeLoadBalancers(anyCustomizer()))),
                Arguments.of(STACK_ARN, "ValidationError", "1 validation error detected: Value 'x' at 'stackName' failed to satisfy constraint",
                        describeCall(t -> t.cfClient.describeStacks(anyCustomizer()))),
                Arguments.of(STACK_ARN, "ValidationError", null,
                        describeCall(t -> t.cfClient.describeStacks(anyCustomizer()))),
                Arguments.of(ALARM_ARN, null, "Internal failure",
                        describeCall(t -> t.cloudWatchClient.describeAlarms(anyCustomizer())))
        );
    }

    private void verifyClientsClosed() {
        verify(ec2Client).close();
        verify(rdsClient).close();
        verify(elbClient).close();
        verify(cfClient).close();
        verify(cloudWatchClient).close();
    }

    private static Function<AwsResourceStateActionsTest, Object> describeCall(Function<AwsResourceStateActionsTest, Object> describeCall) {
        return describeCall;
    }

    private static <B> Consumer<B> anyCustomizer() {
        return any();
    }

    /**
     * Matches a request customizer, e.g. {@code r -> r.instanceIds(id)}, by the request it builds.
     */
    private static <B extends SdkBuilder<B, R>, R> Consumer<B> request(Supplier<B> builderSupplier, R expectedRequest) {
        return argThat(customizer -> {
            B builder = builderSupplier.get();
            customizer.accept(builder);
            return expectedRequest.equals(builder.build());
        });
    }

    private static DescribeInstancesResponse instancesResponse(InstanceStateName state) {
        return DescribeInstancesResponse.builder()
                .reservations(reservation -> reservation.instances(instance -> instance.instanceId(INSTANCE_ID).state(s -> s.name(state))))
                .build();
    }

    private static AwsServiceException awsServiceException(String errorCode, String errorMessage) {
        return AwsServiceException.builder()
                .awsErrorDetails(AwsErrorDetails.builder().errorCode(errorCode).errorMessage(errorMessage).build())
                .build();
    }

    private static AwsServiceException awsServiceException(int statusCode, String errorCode) {
        return AwsServiceException.builder()
                .statusCode(statusCode)
                .awsErrorDetails(AwsErrorDetails.builder().errorCode(errorCode).errorMessage("boom").build())
                .build();
    }

    private static String ec2Arn(String resource) {
        return String.format(ARN_PREFIX, "ec2") + resource;
    }

    private static String rdsArn(String resource) {
        return String.format(ARN_PREFIX, "rds") + resource;
    }

    private static String elbArn(String resource) {
        return String.format(ARN_PREFIX, "elasticloadbalancing") + resource;
    }
}
