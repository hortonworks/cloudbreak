package com.sequenceiq.cloudbreak.cloud.aws.connector.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.dyngr.core.AttemptMaker;
import com.dyngr.core.AttemptResult;
import com.dyngr.core.AttemptState;
import com.dyngr.exception.PollerStoppedException;
import com.sequenceiq.cloudbreak.cloud.aws.AwsCloudFormationClient;
import com.sequenceiq.cloudbreak.cloud.aws.CloudFormationStackUtil;
import com.sequenceiq.cloudbreak.cloud.aws.client.AmazonCloudFormationClient;
import com.sequenceiq.cloudbreak.cloud.aws.common.client.AmazonEc2Client;
import com.sequenceiq.cloudbreak.cloud.context.AuthenticatedContext;
import com.sequenceiq.cloudbreak.cloud.context.CloudContext;
import com.sequenceiq.cloudbreak.cloud.exception.CloudConnectorException;
import com.sequenceiq.cloudbreak.cloud.model.AvailabilityZone;
import com.sequenceiq.cloudbreak.cloud.model.CloudCredential;
import com.sequenceiq.cloudbreak.cloud.model.Location;
import com.sequenceiq.cloudbreak.cloud.model.Region;
import com.sequenceiq.cloudbreak.polling.Poller;

import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.services.cloudformation.model.CloudFormationException;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.DescribeNetworkInterfacesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeNetworkInterfacesResponse;
import software.amazon.awssdk.services.ec2.model.DescribeSecurityGroupsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeSecurityGroupsResponse;
import software.amazon.awssdk.services.ec2.model.Ec2Exception;
import software.amazon.awssdk.services.ec2.model.GroupIdentifier;
import software.amazon.awssdk.services.ec2.model.IpPermission;
import software.amazon.awssdk.services.ec2.model.NetworkInterface;
import software.amazon.awssdk.services.ec2.model.NetworkInterfaceAttachment;
import software.amazon.awssdk.services.ec2.model.SecurityGroup;
import software.amazon.awssdk.services.ec2.model.UserIdGroupPair;
import software.amazon.awssdk.services.ec2.paginators.DescribeNetworkInterfacesIterable;
import software.amazon.awssdk.services.ec2.paginators.DescribeSecurityGroupsIterable;

@ExtendWith(MockitoExtension.class)
class AwsSecurityGroupDependencyServiceTest {

    private static final String SG_1 = "sg-111";

    private static final String SG_2 = "sg-222";

    private static final String CF_STACK_NAME = "cf-stack";

    private static final String VPC_1 = "vpc-111";

    private static final String VPC_2 = "vpc-222";

    @InjectMocks
    private AwsSecurityGroupDependencyService underTest;

    @Mock
    private CloudFormationStackUtil cfStackUtil;

    @Mock
    private AwsCloudFormationClient awsClient;

    @Mock
    private Poller<Boolean> poller;

    @Mock
    private AmazonEc2Client ec2Client;

    @Mock
    private AmazonCloudFormationClient cfClient;

    private AuthenticatedContext ac;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(underTest, "sleepSeconds", 10);
        ReflectionTestUtils.setField(underTest, "durationMinutes", 5);
        ac = authenticatedContext();
    }

    @Test
    void waitFinishesWhenNoDependentsRemain() throws Exception {
        mockSecurityGroupIds(SG_1);
        mockNetworkInterfaces();
        mockSecurityGroups(List.of(), List.of());

        underTest.waitUntilCloudFormationSecurityGroupsReleased(ac, CF_STACK_NAME);

        AttemptResult<Boolean> result = captureAttemptMaker().process();
        assertEquals(AttemptState.FINISH, result.getState());
        assertTrue(result.getResult());
    }

    @Test
    void waitContinuesWhileDependentsRemain() throws Exception {
        mockSecurityGroupIds(SG_1);
        mockNetworkInterfaces(networkInterface("eni-aaa", "i-bbb", "xyz", SG_1));
        mockSecurityGroups(List.of(), List.of());

        underTest.waitUntilCloudFormationSecurityGroupsReleased(ac, CF_STACK_NAME);

        assertEquals(AttemptState.CONTINUE, captureAttemptMaker().process().getState());
    }

    @Test
    void waitFailsWithDependentsWhenTimedOut() {
        mockSecurityGroupIds(SG_1);
        mockNetworkInterfaces(networkInterface("eni-aaa", "i-bbb", "xyz", SG_1));
        mockSecurityGroups(List.of(securityGroup("sg-333", "other", SG_1)), List.of());
        timeoutAfterAttempt();

        CloudConnectorException exception = assertThrows(CloudConnectorException.class,
                () -> underTest.waitUntilCloudFormationSecurityGroupsReleased(ac, CF_STACK_NAME));

        assertEquals("The CloudFormation stack's security groups are still in use by resources outside the old CloudFormation stack, "
                + "so the stack cannot be deleted. sg-111 is used by: "
                + "network interface eni-aaa (status: in-use, attached to instance i-bbb, description: 'xyz'); "
                + "inbound rule of security group sg-333 (other). "
                + "Please remove these dependencies and retry the operation.", exception.getMessage());
    }

    @Test
    void waitFailsWithLookupFailureWhenAttemptThrows() {
        mockSecurityGroupIds(SG_1);
        IllegalStateException cause = new IllegalStateException("denied");
        doThrow(new PollerStoppedException(cause)).when(poller).runPoller(eq(10L), eq(5L), any());

        CloudConnectorException exception = assertThrows(CloudConnectorException.class,
                () -> underTest.waitUntilCloudFormationSecurityGroupsReleased(ac, CF_STACK_NAME));

        assertEquals("Failed to check the dependencies of the CloudFormation stack's security groups: denied", exception.getMessage());
        assertSame(cause, exception.getCause());
    }

    @Test
    void networkInterfacesOfTheStackLoadBalancersAreIgnored() {
        mockSecurityGroupIds(SG_1);
        when(cfStackUtil.getLoadbalancersArns(CF_STACK_NAME, cfClient)).thenReturn(Arrays.asList(
                "arn:aws:elasticloadbalancing:eu-west-1:123456789012:loadbalancer/net/own/abc", null));
        mockNetworkInterfaces(
                networkInterface("eni-own", null, "ELB net/own/abc", SG_1),
                networkInterface("eni-foreign", null, "ELB net/foreign/def", SG_1));
        mockSecurityGroups(List.of(), List.of());

        String result = underTest.describeCloudFormationSecurityGroupDependencies(ac, CF_STACK_NAME);

        assertEquals("sg-111 is used by: network interface eni-foreign (status: in-use, description: 'ELB net/foreign/def')", result);
    }

    @Test
    void loadBalancersAreLookedUpOnlyOncePerWait() throws Exception {
        mockSecurityGroupIds(SG_1);
        mockNetworkInterfaces();
        mockSecurityGroups(List.of(), List.of());

        underTest.waitUntilCloudFormationSecurityGroupsReleased(ac, CF_STACK_NAME);
        AttemptMaker<Boolean> attemptMaker = captureAttemptMaker();
        attemptMaker.process();
        attemptMaker.process();

        verify(cfStackUtil).getLoadbalancersArns(CF_STACK_NAME, cfClient);
    }

    @Test
    void referencingSecurityGroupsOutsideTheStackAreReportedAndInsideAreIgnored() {
        mockSecurityGroupIds(SG_1, SG_2);
        mockNetworkInterfaces();
        SecurityGroup inbound = securityGroup("sg-333", "external-in", SG_1);
        SecurityGroup outbound = securityGroup("sg-444", "external-out", List.of(), List.of(SG_2));
        SecurityGroup own = securityGroup(SG_2, "own", SG_1);
        mockSecurityGroups(List.of(inbound, own), List.of(outbound));

        String result = underTest.describeCloudFormationSecurityGroupDependencies(ac, CF_STACK_NAME);

        assertEquals("sg-111 is used by: inbound rule of security group sg-333 (external-in). "
                + "sg-222 is used by: outbound rule of security group sg-444 (external-out)", result);
    }

    @Test
    void networkInterfaceIsAttributedOnlyToTheStackSecurityGroupsAndPaginated() {
        mockSecurityGroupIds(SG_1);
        NetworkInterface first = networkInterface("eni-1", null, null, SG_1, "sg-999");
        NetworkInterface second = networkInterface("eni-2", null, "desc", "sg-999");
        NetworkInterface third = networkInterface("eni-3", "i-3", null, SG_1);
        Ec2Client sdkClient = mock(Ec2Client.class);
        when(sdkClient.describeNetworkInterfaces(any(DescribeNetworkInterfacesRequest.class)))
                .thenReturn(DescribeNetworkInterfacesResponse.builder().networkInterfaces(first, second).nextToken("token").build())
                .thenReturn(DescribeNetworkInterfacesResponse.builder().networkInterfaces(third).build());
        when(ec2Client.describeNetworkInterfacesPaginator(any(DescribeNetworkInterfacesRequest.class)))
                .thenAnswer(invocation -> new DescribeNetworkInterfacesIterable(sdkClient, invocation.getArgument(0)));
        mockSecurityGroups(List.of(), List.of());

        String result = underTest.describeCloudFormationSecurityGroupDependencies(ac, CF_STACK_NAME);

        assertEquals("sg-111 is used by: network interface eni-1 (status: in-use); "
                + "network interface eni-3 (status: in-use, attached to instance i-3)", result);
        ArgumentCaptor<DescribeNetworkInterfacesRequest> captor = ArgumentCaptor.forClass(DescribeNetworkInterfacesRequest.class);
        verify(sdkClient, times(2)).describeNetworkInterfaces(captor.capture());
        assertEquals("token", captor.getAllValues().get(1).nextToken());
        assertEquals("group-id", captor.getAllValues().get(0).filters().get(0).name());
        assertEquals(List.of(SG_1), captor.getAllValues().get(0).filters().get(0).values());
    }

    @Test
    void blankSecurityGroupIdsAreFiltered() {
        mockSecurityGroupIds(null, " ", SG_1);
        mockNetworkInterfaces();
        mockSecurityGroups(List.of(), List.of());

        underTest.describeCloudFormationSecurityGroupDependencies(ac, CF_STACK_NAME);

        ArgumentCaptor<DescribeNetworkInterfacesRequest> captor = ArgumentCaptor.forClass(DescribeNetworkInterfacesRequest.class);
        verify(ec2Client).describeNetworkInterfacesPaginator(captor.capture());
        assertEquals(List.of(SG_1), captor.getValue().filters().get(0).values());
    }

    @Test
    void noSecurityGroupsMeansNoEc2Calls() {
        mockSecurityGroupIds();

        underTest.waitUntilCloudFormationSecurityGroupsReleased(ac, CF_STACK_NAME);
        String description = underTest.describeCloudFormationSecurityGroupDependencies(ac, CF_STACK_NAME);

        assertEquals("", description);
        verifyNoInteractions(poller, ec2Client);
    }

    @Test
    void describeReturnsEmptyStringWhenNoDependents() {
        mockSecurityGroupIds(SG_1);
        mockNetworkInterfaces();
        mockSecurityGroups(List.of(), List.of());

        assertEquals("", underTest.describeCloudFormationSecurityGroupDependencies(ac, CF_STACK_NAME));
    }

    @Test
    void describeDoesNotThrowWhenEc2Fails() {
        mockSecurityGroupIds(SG_1);
        when(ec2Client.describeNetworkInterfacesPaginator(any(DescribeNetworkInterfacesRequest.class))).thenThrow(new IllegalStateException("denied"));

        assertEquals("", underTest.describeCloudFormationSecurityGroupDependencies(ac, CF_STACK_NAME));
        verify(ec2Client, never()).describeSecurityGroupsPaginator(any(DescribeSecurityGroupsRequest.class));
    }

    @Test
    void describeDoesNotThrowWhenStackResourcesCannotBeListed() {
        when(awsClient.createCloudFormationClient(any(), anyString())).thenReturn(cfClient);
        when(cfStackUtil.getSecurityGroupIds(CF_STACK_NAME, cfClient)).thenThrow(new IllegalStateException("stack gone"));

        assertFalse(underTest.describeCloudFormationSecurityGroupDependencies(ac, CF_STACK_NAME).contains("sg-"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"UnauthorizedOperation", "AccessDenied"})
    void waitIsSkippedWhenTheNetworkInterfacesCannotBeDescribedForLackOfPermission(String errorCode) {
        mockSecurityGroupIds(SG_1);
        mockNetworkInterfacesFailure(permissionDenied(errorCode));
        runAttemptsInPoller();

        Optional<String> result = underTest.waitUntilCloudFormationSecurityGroupsReleased(ac, CF_STACK_NAME);

        assertEquals(Optional.of("ec2:DescribeNetworkInterfaces"), result);
    }

    @Test
    void waitIsSkippedWhenTheSecurityGroupsCannotBeDescribedForLackOfPermission() {
        mockSecurityGroupIds(SG_1);
        mockNetworkInterfaces();
        DescribeSecurityGroupsIterable denied = securityGroupsIterable(permissionDenied("UnauthorizedOperation"));
        when(ec2Client.describeSecurityGroupsPaginator(argThatFilter("ip-permission.group-id"))).thenReturn(denied);
        runAttemptsInPoller();

        Optional<String> result = underTest.waitUntilCloudFormationSecurityGroupsReleased(ac, CF_STACK_NAME);

        assertEquals(Optional.of("ec2:DescribeSecurityGroups"), result);
    }

    @Test
    void waitIsSkippedWhenTheStackResourcesCannotBeListedForLackOfPermission() {
        when(awsClient.createCloudFormationClient(any(), anyString())).thenReturn(cfClient);
        when(cfStackUtil.getSecurityGroupIds(CF_STACK_NAME, cfClient)).thenThrow(cloudFormationAccessDenied());

        Optional<String> result = underTest.waitUntilCloudFormationSecurityGroupsReleased(ac, CF_STACK_NAME);

        assertEquals(Optional.of("cloudformation:DescribeStackResources"), result);
        verifyNoInteractions(poller, ec2Client);
    }

    @Test
    void waitReportsNoMissingPermissionWhenTheCheckCompleted() {
        mockSecurityGroupIds(SG_1);
        mockNetworkInterfaces();
        mockSecurityGroups(List.of(), List.of());
        runAttemptsInPoller();

        assertEquals(Optional.empty(), underTest.waitUntilCloudFormationSecurityGroupsReleased(ac, CF_STACK_NAME));
    }

    @Test
    void waitStillFailsWhenTheLookupFailsForAnotherAwsReason() {
        mockSecurityGroupIds(SG_1);
        mockNetworkInterfacesFailure(Ec2Exception.builder().awsErrorDetails(AwsErrorDetails.builder().errorCode("RequestLimitExceeded").build()).build());
        runAttemptsInPoller();

        CloudConnectorException exception = assertThrows(CloudConnectorException.class,
                () -> underTest.waitUntilCloudFormationSecurityGroupsReleased(ac, CF_STACK_NAME));

        assertTrue(exception.getMessage().startsWith("Failed to check the dependencies of the CloudFormation stack's security groups: "));
    }

    @Test
    void waitStillFailsWhenTheLookupFailsWithoutErrorDetails() {
        mockSecurityGroupIds(SG_1);
        mockNetworkInterfacesFailure(Ec2Exception.builder().message("boom").build());
        runAttemptsInPoller();

        assertThrows(CloudConnectorException.class, () -> underTest.waitUntilCloudFormationSecurityGroupsReleased(ac, CF_STACK_NAME));
    }

    @Test
    void describeNamesTheMissingPermissionWhenTheNetworkInterfacesCannotBeDescribed() {
        mockSecurityGroupIds(SG_1);
        mockNetworkInterfacesFailure(permissionDenied("UnauthorizedOperation"));

        assertEquals("The resources using the stack's security groups could not be listed because the credential is missing "
                + "the ec2:DescribeNetworkInterfaces permission.", underTest.describeCloudFormationSecurityGroupDependencies(ac, CF_STACK_NAME));
    }

    @Test
    void describeNamesTheMissingPermissionWhenTheSecurityGroupsCannotBeDescribed() {
        mockSecurityGroupIds(SG_1);
        mockNetworkInterfaces();
        DescribeSecurityGroupsIterable denied = securityGroupsIterable(permissionDenied("AccessDenied"));
        when(ec2Client.describeSecurityGroupsPaginator(argThatFilter("ip-permission.group-id"))).thenReturn(denied);

        assertEquals("The resources using the stack's security groups could not be listed because the credential is missing "
                + "the ec2:DescribeSecurityGroups permission.", underTest.describeCloudFormationSecurityGroupDependencies(ac, CF_STACK_NAME));
    }

    @Test
    void sameVpcReferencesAreReportedAsBlocking() {
        mockSecurityGroupIds(SG_1);
        mockNetworkInterfaces();
        SecurityGroup withoutVpcId = securityGroupWithReference("sg-333", "no-vpc-id", VPC_1, UserIdGroupPair.builder().groupId(SG_1).build());
        SecurityGroup withSameVpcId = securityGroupWithReference("sg-444", "same-vpc", VPC_1, UserIdGroupPair.builder().groupId(SG_1).vpcId(VPC_1).build());
        mockSecurityGroups(List.of(withoutVpcId, withSameVpcId), List.of());

        String result = underTest.describeCloudFormationSecurityGroupDependencies(ac, CF_STACK_NAME);

        assertEquals("sg-111 is used by: inbound rule of security group sg-333 (no-vpc-id); inbound rule of security group sg-444 (same-vpc)", result);
    }

    @Test
    void peerVpcReferencesAreNotReportedAsBlocking() {
        mockSecurityGroupIds(SG_1);
        mockNetworkInterfaces();
        SecurityGroup peered = securityGroupWithReference("sg-333", "peered", VPC_1,
                UserIdGroupPair.builder().groupId(SG_1).vpcId(VPC_2).vpcPeeringConnectionId("pcx-123").build());
        SecurityGroup peeredWithoutVpcId = securityGroupWithReference("sg-444", "peered-no-vpc-id", VPC_1,
                UserIdGroupPair.builder().groupId(SG_1).vpcPeeringConnectionId("pcx-123").build());
        SecurityGroup otherVpc = securityGroupWithReference("sg-555", "other-vpc", VPC_1, UserIdGroupPair.builder().groupId(SG_1).vpcId(VPC_2).build());
        mockSecurityGroups(List.of(peered, peeredWithoutVpcId, otherVpc), List.of());

        assertEquals("", underTest.describeCloudFormationSecurityGroupDependencies(ac, CF_STACK_NAME));
    }

    @Test
    void waitReturnsWithoutPollingWhenTheStackNoLongerExists() {
        when(awsClient.createCloudFormationClient(any(), anyString())).thenReturn(cfClient);
        when(cfStackUtil.getSecurityGroupIds(CF_STACK_NAME, cfClient))
                .thenThrow(cloudFormationException("Stack with id " + CF_STACK_NAME + " does not exist"));

        underTest.waitUntilCloudFormationSecurityGroupsReleased(ac, CF_STACK_NAME);

        verifyNoInteractions(poller, ec2Client);
    }

    @Test
    void waitFailsWhenTheStackResourcesCannotBeListedForAnotherReason() {
        when(awsClient.createCloudFormationClient(any(), anyString())).thenReturn(cfClient);
        CloudFormationException exception = cloudFormationException("User is not authorized to perform: cloudformation:ListStackResources");
        when(cfStackUtil.getSecurityGroupIds(CF_STACK_NAME, cfClient)).thenThrow(exception);

        assertSame(exception, assertThrows(CloudFormationException.class, () -> underTest.waitUntilCloudFormationSecurityGroupsReleased(ac, CF_STACK_NAME)));
        verifyNoInteractions(poller, ec2Client);
    }

    @SuppressWarnings("unchecked")
    private AttemptMaker<Boolean> captureAttemptMaker() {
        ArgumentCaptor<AttemptMaker<Boolean>> captor = ArgumentCaptor.forClass(AttemptMaker.class);
        verify(poller).runPoller(eq(10L), eq(5L), captor.capture());
        return captor.getValue();
    }

    private void timeoutAfterAttempt() {
        doAnswer(invocation -> {
            AttemptMaker<Boolean> attemptMaker = invocation.getArgument(2);
            attemptMaker.process();
            throw new PollerStoppedException();
        }).when(poller).runPoller(eq(10L), eq(5L), any());
    }

    private void runAttemptsInPoller() {
        doAnswer(invocation -> {
            AttemptMaker<Boolean> attemptMaker = invocation.getArgument(2);
            try {
                attemptMaker.process();
            } catch (Exception e) {
                throw new PollerStoppedException(e);
            }
            return null;
        }).when(poller).runPoller(eq(10L), eq(5L), any());
    }

    private void mockNetworkInterfacesFailure(AwsServiceException failure) {
        Ec2Client sdkClient = mock(Ec2Client.class);
        when(sdkClient.describeNetworkInterfaces(any(DescribeNetworkInterfacesRequest.class))).thenThrow(failure);
        when(ec2Client.describeNetworkInterfacesPaginator(any(DescribeNetworkInterfacesRequest.class)))
                .thenAnswer(invocation -> new DescribeNetworkInterfacesIterable(sdkClient, invocation.getArgument(0)));
    }

    private DescribeSecurityGroupsIterable securityGroupsIterable(AwsServiceException failure) {
        Ec2Client sdkClient = mock(Ec2Client.class);
        when(sdkClient.describeSecurityGroups(any(DescribeSecurityGroupsRequest.class))).thenThrow(failure);
        return new DescribeSecurityGroupsIterable(sdkClient, DescribeSecurityGroupsRequest.builder().build());
    }

    private Ec2Exception permissionDenied(String errorCode) {
        return (Ec2Exception) Ec2Exception.builder().awsErrorDetails(AwsErrorDetails.builder().errorCode(errorCode).build()).build();
    }

    private CloudFormationException cloudFormationAccessDenied() {
        return (CloudFormationException) CloudFormationException.builder()
                .awsErrorDetails(AwsErrorDetails.builder()
                        .errorCode("AccessDenied")
                        .errorMessage("not authorized to perform cloudformation:DescribeStackResources")
                        .build())
                .build();
    }

    private void mockSecurityGroupIds(String... securityGroupIds) {
        when(awsClient.createCloudFormationClient(any(), anyString())).thenReturn(cfClient);
        when(cfStackUtil.getSecurityGroupIds(CF_STACK_NAME, cfClient)).thenReturn(Arrays.asList(securityGroupIds));
    }

    private void mockNetworkInterfaces(NetworkInterface... networkInterfaces) {
        Ec2Client sdkClient = mock(Ec2Client.class);
        when(sdkClient.describeNetworkInterfaces(any(DescribeNetworkInterfacesRequest.class)))
                .thenReturn(DescribeNetworkInterfacesResponse.builder().networkInterfaces(networkInterfaces).build());
        when(ec2Client.describeNetworkInterfacesPaginator(any(DescribeNetworkInterfacesRequest.class)))
                .thenAnswer(invocation -> new DescribeNetworkInterfacesIterable(sdkClient, invocation.getArgument(0)));
    }

    private void mockSecurityGroups(List<SecurityGroup> inbound, List<SecurityGroup> outbound) {
        DescribeSecurityGroupsIterable inboundIterable = securityGroupsIterable(inbound);
        DescribeSecurityGroupsIterable outboundIterable = securityGroupsIterable(outbound);
        when(ec2Client.describeSecurityGroupsPaginator(argThatFilter("ip-permission.group-id"))).thenReturn(inboundIterable);
        when(ec2Client.describeSecurityGroupsPaginator(argThatFilter("egress.ip-permission.group-id"))).thenReturn(outboundIterable);
    }

    private DescribeSecurityGroupsIterable securityGroupsIterable(List<SecurityGroup> securityGroups) {
        Ec2Client sdkClient = mock(Ec2Client.class);
        when(sdkClient.describeSecurityGroups(any(DescribeSecurityGroupsRequest.class)))
                .thenReturn(DescribeSecurityGroupsResponse.builder().securityGroups(securityGroups).build());
        return new DescribeSecurityGroupsIterable(sdkClient, DescribeSecurityGroupsRequest.builder().build());
    }

    private DescribeSecurityGroupsRequest argThatFilter(String filterName) {
        return argThat(request -> request != null && request.filters().get(0).name().equals(filterName));
    }

    private NetworkInterface networkInterface(String id, String instanceId, String description, String... groupIds) {
        NetworkInterfaceAttachment attachment = instanceId == null ? null : NetworkInterfaceAttachment.builder().instanceId(instanceId).build();
        return NetworkInterface.builder()
                .networkInterfaceId(id)
                .status("in-use")
                .description(description)
                .attachment(attachment)
                .groups(Arrays.stream(groupIds).map(groupId -> GroupIdentifier.builder().groupId(groupId).build()).toList())
                .build();
    }

    private SecurityGroup securityGroup(String id, String name, String inboundReferencedGroupId) {
        return securityGroup(id, name, List.of(inboundReferencedGroupId), List.of());
    }

    private SecurityGroup securityGroup(String id, String name, List<String> inboundReferences, List<String> outboundReferences) {
        return SecurityGroup.builder()
                .groupId(id)
                .groupName(name)
                .ipPermissions(permission(inboundReferences))
                .ipPermissionsEgress(permission(outboundReferences))
                .build();
    }

    private SecurityGroup securityGroupWithReference(String id, String name, String vpcId, UserIdGroupPair reference) {
        return SecurityGroup.builder()
                .groupId(id)
                .groupName(name)
                .vpcId(vpcId)
                .ipPermissions(IpPermission.builder().userIdGroupPairs(reference).build())
                .build();
    }

    private CloudFormationException cloudFormationException(String errorMessage) {
        return (CloudFormationException) CloudFormationException.builder()
                .awsErrorDetails(AwsErrorDetails.builder().errorMessage(errorMessage).build())
                .build();
    }

    private IpPermission permission(List<String> referencedGroupIds) {
        return IpPermission.builder()
                .userIdGroupPairs(referencedGroupIds.stream().map(groupId -> UserIdGroupPair.builder().groupId(groupId).build()).toList())
                .build();
    }

    private AuthenticatedContext authenticatedContext() {
        Location location = Location.location(Region.region("region"), AvailabilityZone.availabilityZone("az"));
        CloudContext cloudContext = CloudContext.Builder.builder()
                .withId(5L)
                .withName("name")
                .withCrn("crn")
                .withPlatform("platform")
                .withVariant("variant")
                .withLocation(location)
                .build();
        AuthenticatedContext authenticatedContext = new AuthenticatedContext(cloudContext, new CloudCredential("crn", null, "account"));
        authenticatedContext.putParameter(AmazonEc2Client.class, ec2Client);
        return authenticatedContext;
    }
}
