package com.sequenceiq.cloudbreak.conclusion.step;

import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_FAILED_ROLES_FOUND;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_FAILED_ROLES_FOUND_DETAILS;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_FAILED_ROLES_MORE;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_FAILED_ROLE_ENTRY;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_FAILED_ROLE_ENTRY_NO_HOST;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_FAILED_ROLE_ENTRY_NO_HOST_WITH_STDERR;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_FAILED_ROLE_ENTRY_WITH_STDERR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.cluster.api.ClusterApi;
import com.sequenceiq.cloudbreak.cluster.api.ClusterHealthService;
import com.sequenceiq.cloudbreak.cluster.model.FailedClusterRole;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.message.CloudbreakMessagesService;
import com.sequenceiq.cloudbreak.service.cluster.ClusterApiConnectors;
import com.sequenceiq.cloudbreak.service.stack.StackService;

@ExtendWith(MockitoExtension.class)
class CmRoleFailureConclusionStepTest {

    private static final Long STACK_ID = 1L;

    @Mock
    private StackService stackService;

    @Mock
    private ClusterApiConnectors clusterApiConnectors;

    @Mock
    private CloudbreakMessagesService cloudbreakMessagesService;

    @Mock
    private ClusterApi connector;

    @Mock
    private ClusterHealthService clusterHealthService;

    @Mock
    private Stack stack;

    @Captor
    private ArgumentCaptor<List<FailedClusterRole>> rolesCaptor;

    @InjectMocks
    private CmRoleFailureConclusionStep underTest;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(underTest, "stderrFetchEnabled", true);
        ReflectionTestUtils.setField(underTest, "stderrUiEnabled", true);
        ReflectionTestUtils.setField(underTest, "maxListedRoles", 3);
        lenient().when(stackService.getById(anyLong())).thenReturn(stack);
        lenient().when(clusterApiConnectors.getConnector(any(Stack.class))).thenReturn(connector);
        lenient().when(connector.clusterHealthService()).thenReturn(clusterHealthService);
        lenient().when(cloudbreakMessagesService.getMessageWithArgs(eq(CM_FAILED_ROLES_FOUND), any(Object[].class)))
                .thenAnswer(invocation -> msgArgs(invocation)[0]);
        lenient().when(cloudbreakMessagesService.getMessageWithArgs(eq(CM_FAILED_ROLES_FOUND_DETAILS), any(Object[].class)))
                .thenAnswer(invocation -> "details: " + msgArgs(invocation)[0]);
        lenient().when(cloudbreakMessagesService.getMessageWithArgs(eq(CM_FAILED_ROLE_ENTRY), any(Object[].class)))
                .thenAnswer(invocation -> {
                    Object[] args = msgArgs(invocation);
                    return args[0] + "/" + args[1] + " on " + args[2] + ": " + args[3];
                });
        lenient().when(cloudbreakMessagesService.getMessageWithArgs(eq(CM_FAILED_ROLE_ENTRY_WITH_STDERR), any(Object[].class)))
                .thenAnswer(invocation -> {
                    Object[] args = msgArgs(invocation);
                    return args[0] + "/" + args[1] + " on " + args[2] + ": " + args[3] + " stderr: " + args[4];
                });
        lenient().when(cloudbreakMessagesService.getMessageWithArgs(eq(CM_FAILED_ROLE_ENTRY_NO_HOST), any(Object[].class)))
                .thenAnswer(invocation -> {
                    Object[] args = msgArgs(invocation);
                    return args[0] + "/" + args[1] + ": " + args[2];
                });
        lenient().when(cloudbreakMessagesService.getMessageWithArgs(eq(CM_FAILED_ROLE_ENTRY_NO_HOST_WITH_STDERR), any(Object[].class)))
                .thenAnswer(invocation -> {
                    Object[] args = msgArgs(invocation);
                    return args[0] + "/" + args[1] + ": " + args[2] + " stderr: " + args[3];
                });
        lenient().when(cloudbreakMessagesService.getMessageWithArgs(eq(CM_FAILED_ROLES_MORE), any(Object[].class)))
                .thenAnswer(invocation -> "and " + msgArgs(invocation)[0] + " more");
    }

    // Mockito may expose the varargs as the raw trailing arguments or as a single Object[]; normalize both forms.
    private static Object[] msgArgs(InvocationOnMock invocation) {
        Object[] raw = invocation.getArguments();
        if (raw.length == 2 && raw[1] instanceof Object[] array) {
            return array;
        }
        return Arrays.copyOfRange(raw, 1, raw.length);
    }

    @Test
    void checkShouldSucceedWithoutQueryingCmWhenDisabled() {
        ReflectionTestUtils.setField(underTest, "stderrFetchEnabled", false);

        Conclusion conclusion = underTest.check(STACK_ID);

        assertThat(conclusion.isFailureFound()).isFalse();
        assertThat(conclusion.getConclusion()).isNull();
        assertThat(conclusion.getConclusionStepClass()).isEqualTo(CmRoleFailureConclusionStep.class);
        verify(stackService, never()).getById(anyLong());
        verify(clusterApiConnectors, never()).getConnector(any(Stack.class));
    }

    @Test
    void checkShouldSucceedWhenNoFailedRoles() {
        when(clusterHealthService.getFailedRoles()).thenReturn(List.of());

        Conclusion conclusion = underTest.check(STACK_ID);

        assertThat(conclusion.isFailureFound()).isFalse();
        assertThat(conclusion.getConclusion()).isNull();
        assertThat(conclusion.getConclusionStepClass()).isEqualTo(CmRoleFailureConclusionStep.class);
        verify(clusterHealthService, never()).getRoleStderrExtracts(any());
    }

    @Test
    void checkShouldFailAndIncludeStderrExtractsWhenFailedRolesExist() {
        when(clusterHealthService.getFailedRoles()).thenReturn(List.of(
                new FailedClusterRole("hdfs", "hdfs-NAMENODE-1", "host1", "NAME_NODE_HA_HEALTH"),
                new FailedClusterRole("yarn", "yarn-RESOURCEMANAGER-1", "host2", "RM_HEALTH")));
        when(stack.getStatusReason()).thenReturn("Cluster start failed.");
        when(clusterHealthService.getRoleStderrExtracts(any()))
                .thenReturn(Map.of("hdfs/hdfs-NAMENODE-1", "nn boom", "yarn/yarn-RESOURCEMANAGER-1", "rm boom"));

        Conclusion conclusion = underTest.check(STACK_ID);

        assertThat(conclusion.isFailureFound()).isTrue();
        assertThat(conclusion.getConclusion())
                .contains("hdfs/hdfs-NAMENODE-1 on host1: NAME_NODE_HA_HEALTH stderr: nn boom")
                .contains("yarn/yarn-RESOURCEMANAGER-1 on host2: RM_HEALTH stderr: rm boom")
                .doesNotContain("and ");
        assertThat(conclusion.getDetails()).contains("hdfs/hdfs-NAMENODE-1").contains("yarn/yarn-RESOURCEMANAGER-1");
    }

    @Test
    void checkShouldSucceedButStillFetchStderrWhenUiIsDisabled() {
        ReflectionTestUtils.setField(underTest, "stderrUiEnabled", false);
        when(clusterHealthService.getFailedRoles()).thenReturn(List.of(
                new FailedClusterRole("hdfs", "hdfs-NAMENODE-1", "host1", "NAME_NODE_HA_HEALTH")));
        when(stack.getStatusReason()).thenReturn("Cluster start failed.");
        when(clusterHealthService.getRoleStderrExtracts(any())).thenReturn(Map.of("hdfs/hdfs-NAMENODE-1", "nn boom"));

        Conclusion conclusion = underTest.check(STACK_ID);

        assertThat(conclusion.isFailureFound()).isFalse();
        assertThat(conclusion.getConclusion()).isNull();
        assertThat(conclusion.getConclusionStepClass()).isEqualTo(CmRoleFailureConclusionStep.class);
        verify(clusterHealthService).getRoleStderrExtracts(any());
    }

    @Test
    void checkShouldNotProduceDoublePeriodWhenReasonEndsWithPeriod() {
        // Emulate the real conclusion.cm.failed.roles.found template, which ends the sentence with ". Please check ...".
        when(cloudbreakMessagesService.getMessageWithArgs(eq(CM_FAILED_ROLES_FOUND), any(Object[].class)))
                .thenAnswer(invocation -> "Failed roles found based on CM status: " + msgArgs(invocation)[0]
                        + ". Please check the role logs in Cloudera Manager for further details.");
        when(clusterHealthService.getFailedRoles()).thenReturn(List.of(
                new FailedClusterRole("impala", "impala-CATALOGSERVER-1", "host1", "This role's process failed to start.")));
        when(stack.getStatusReason()).thenReturn(null);
        when(clusterHealthService.getRoleStderrExtracts(any())).thenReturn(Map.of());

        Conclusion conclusion = underTest.check(STACK_ID);

        assertThat(conclusion.getConclusion())
                .contains("failed to start. Please check")
                .doesNotContain("failed to start.. Please check");
    }

    @Test
    void checkShouldListAtMostThreeRolesAndFetchStderrForThoseOnly() {
        List<FailedClusterRole> roles = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            roles.add(new FailedClusterRole("svc" + i, "role" + i, "host" + i, "reason" + i));
        }
        when(clusterHealthService.getFailedRoles()).thenReturn(roles);
        when(stack.getStatusReason()).thenReturn(null);
        when(clusterHealthService.getRoleStderrExtracts(any())).thenReturn(Map.of());

        Conclusion conclusion = underTest.check(STACK_ID);

        assertThat(conclusion.isFailureFound()).isTrue();
        assertThat(conclusion.getConclusion())
                .contains("svc0/role0")
                .contains("svc2/role2")
                .doesNotContain("svc3/role3")
                .contains("and 2 more");
        assertThat(conclusion.getDetails()).contains("svc3/role3").contains("svc4/role4");
        verify(clusterHealthService).getRoleStderrExtracts(rolesCaptor.capture());
        assertThat(rolesCaptor.getValue()).hasSize(3);
    }

    @Test
    void checkShouldHardCapConclusionAtTwoThousandCharacters() {
        List<FailedClusterRole> roles = new ArrayList<>();
        String longReason = "x".repeat(800);
        for (int i = 0; i < 3; i++) {
            roles.add(new FailedClusterRole("service" + i, "role" + i, "hostname" + i, longReason));
        }
        when(clusterHealthService.getFailedRoles()).thenReturn(roles);
        when(stack.getStatusReason()).thenReturn(null);
        when(clusterHealthService.getRoleStderrExtracts(any())).thenReturn(Map.of());

        Conclusion conclusion = underTest.check(STACK_ID);

        assertThat(conclusion.isFailureFound()).isTrue();
        assertThat(conclusion.getConclusion()).hasSizeLessThanOrEqualTo(2000).endsWith("...");
    }

    @Test
    void checkShouldSkipStderrFetchForRolesAlreadyInStatusReason() {
        when(clusterHealthService.getFailedRoles()).thenReturn(List.of(
                new FailedClusterRole("hdfs", "hdfs-NAMENODE-1", "host1", "reason1"),
                new FailedClusterRole("yarn", "yarn-RESOURCEMANAGER-1", "host2", "reason2")));
        when(stack.getStatusReason()).thenReturn("Cluster failed. Role stderr: [hdfs/hdfs-NAMENODE-1: previous extract]");
        when(clusterHealthService.getRoleStderrExtracts(any())).thenReturn(Map.of("yarn/yarn-RESOURCEMANAGER-1", "rm boom"));

        Conclusion conclusion = underTest.check(STACK_ID);

        assertThat(conclusion.isFailureFound()).isTrue();
        verify(clusterHealthService).getRoleStderrExtracts(rolesCaptor.capture());
        assertThat(rolesCaptor.getValue()).hasSize(1);
        assertThat(rolesCaptor.getValue().get(0).roleName()).isEqualTo("yarn-RESOURCEMANAGER-1");
    }

    @Test
    void checkShouldSkipStderrFetchEntirelyWhenAllListedRolesAlreadyInStatusReason() {
        when(clusterHealthService.getFailedRoles()).thenReturn(List.of(
                new FailedClusterRole("hdfs", "hdfs-NAMENODE-1", "host1", "reason1")));
        when(stack.getStatusReason()).thenReturn("Cluster failed. Role stderr: [hdfs/hdfs-NAMENODE-1: previous extract]");

        Conclusion conclusion = underTest.check(STACK_ID);

        assertThat(conclusion.isFailureFound()).isTrue();
        verify(clusterHealthService, never()).getRoleStderrExtracts(any());
    }

    @Test
    void checkShouldSkipStderrFetchForRolesAlreadyInMultiLineStatusReason() {
        when(clusterHealthService.getFailedRoles()).thenReturn(List.of(
                new FailedClusterRole("hdfs", "hdfs-NAMENODE-1", "host1", "reason1")));
        when(stack.getStatusReason()).thenReturn("Cluster failed.\nRole stderr:\n[hdfs/hdfs-NAMENODE-1: previous extract]");

        Conclusion conclusion = underTest.check(STACK_ID);

        assertThat(conclusion.isFailureFound()).isTrue();
        verify(clusterHealthService, never()).getRoleStderrExtracts(any());
    }

    @Test
    void checkShouldSkipStderrFetchForRolesAlreadyInNewLinePerLineStatusReason() {
        when(clusterHealthService.getFailedRoles()).thenReturn(List.of(
                new FailedClusterRole("hdfs", "hdfs-NAMENODE-1", "host1", "reason1")));
        when(stack.getStatusReason()).thenReturn("Cluster failed.\nRole stderr:\nhdfs/hdfs-NAMENODE-1:\nprevious extract line");

        Conclusion conclusion = underTest.check(STACK_ID);

        assertThat(conclusion.isFailureFound()).isTrue();
        verify(clusterHealthService, never()).getRoleStderrExtracts(any());
    }

    @Test
    void checkShouldReportRolesWithoutExtractsWhenStderrFetchFails() {
        when(clusterHealthService.getFailedRoles()).thenReturn(List.of(
                new FailedClusterRole("hdfs", "hdfs-NAMENODE-1", "host1", "reason1")));
        when(stack.getStatusReason()).thenReturn(null);
        when(clusterHealthService.getRoleStderrExtracts(any())).thenThrow(new RuntimeException("boom"));

        Conclusion conclusion = underTest.check(STACK_ID);

        assertThat(conclusion.isFailureFound()).isTrue();
        assertThat(conclusion.getConclusion()).contains("hdfs/hdfs-NAMENODE-1 on host1: reason1").doesNotContain("stderr:");
    }

    @Test
    void checkShouldObtainClusterHealthServiceExactlyOnceEvenWhenFetchingStderr() {
        when(clusterHealthService.getFailedRoles()).thenReturn(List.of(
                new FailedClusterRole("hdfs", "hdfs-NAMENODE-1", "host1", "reason1")));
        when(stack.getStatusReason()).thenReturn(null);
        when(clusterHealthService.getRoleStderrExtracts(any())).thenReturn(Map.of("hdfs/hdfs-NAMENODE-1", "nn boom"));

        underTest.check(STACK_ID);

        verify(connector, times(1)).clusterHealthService();
    }

    @Test
    void checkShouldFormatRoleWithoutHostWhenHostNameMissing() {
        when(clusterHealthService.getFailedRoles()).thenReturn(List.of(
                new FailedClusterRole("hdfs", "hdfs-NAMENODE-1", null, "reason1")));
        when(stack.getStatusReason()).thenReturn(null);
        when(clusterHealthService.getRoleStderrExtracts(any())).thenReturn(Map.of());

        Conclusion conclusion = underTest.check(STACK_ID);

        assertThat(conclusion.isFailureFound()).isTrue();
        assertThat(conclusion.getConclusion()).contains("hdfs/hdfs-NAMENODE-1: reason1").doesNotContain(" on ");
    }

    @Test
    void checkShouldSucceedWhenQueryingCmFails() {
        when(clusterHealthService.getFailedRoles()).thenThrow(new RuntimeException("CM is unreachable"));

        Conclusion conclusion = underTest.check(STACK_ID);

        assertThat(conclusion.isFailureFound()).isFalse();
        assertThat(conclusion.getConclusion()).isNull();
        assertThat(conclusion.getConclusionStepClass()).isEqualTo(CmRoleFailureConclusionStep.class);
    }
}
