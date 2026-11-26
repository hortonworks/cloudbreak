package com.sequenceiq.it.cloudbreak.testcase.mock.clouderamanager;

import static com.sequenceiq.it.cloudbreak.context.RunningParameter.key;

import java.util.List;
import java.util.Set;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testng.annotations.Test;

import com.cloudera.api.swagger.model.ApiClusterRef;
import com.cloudera.api.swagger.model.ApiCommand;
import com.cloudera.api.swagger.model.ApiCommandList;
import com.cloudera.api.swagger.model.ApiRoleRef;
import com.cloudera.api.swagger.model.ApiServiceRef;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.StackV4Response;
import com.sequenceiq.it.cloudbreak.client.BlueprintTestClient;
import com.sequenceiq.it.cloudbreak.client.DistroXTestClient;
import com.sequenceiq.it.cloudbreak.context.Description;
import com.sequenceiq.it.cloudbreak.context.MockedTestContext;
import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.dto.blueprint.BlueprintTestDto;
import com.sequenceiq.it.cloudbreak.dto.distrox.DistroXTestDto;
import com.sequenceiq.it.cloudbreak.dto.distrox.cluster.DistroXClusterTestDto;
import com.sequenceiq.it.cloudbreak.dto.distrox.cluster.clouderamanager.DistroXClouderaManagerTestDto;
import com.sequenceiq.it.cloudbreak.exception.TestFailException;
import com.sequenceiq.it.cloudbreak.log.Log;

/**
 * Verifies that when a Cloudera Manager cluster-start command fails, Cloudbreak enriches the failure message with the failed role's
 * (redacted) stderr extract (CB-35615), while staying best-effort: a failing, slow or secret-bearing stderr endpoint must never change
 * the surfaced failure other than by appending a short, sanitized extract.
 * <p>
 * The failure is injected deterministically on the cluster start path: the cluster is created, stopped and then started, and for the
 * start command (id {@value #START_COMMAND_ID}) {@code readCommand} is overridden to report a failed child leaf command (id
 * {@value #LEAF_COMMAND_ID}) that carries a cluster/service/role reference. That reference drives the stderr fetch to
 * {@code /clusters/{clusterName}/services/{serviceName}/roles/{roleName}/logs/stderr}, which this test configures per scenario.
 */
public class CMRoleStderrOnCommandFailureTest extends AbstractClouderaManagerTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(CMRoleStderrOnCommandFailureTest.class);

    // Must match mock-infrastructure's com.sequenceiq.mock.clouderamanager.CommandId.CLUSTER_START (= 1), the id the mock assigns the
    // cluster start command. Kept as a literal because the IT module does not depend on mock-infrastructure, so the constant is not importable.
    private static final String START_COMMAND_ID = "1";

    private static final String LEAF_COMMAND_ID = "100";

    private static final String CLUSTER_NAME = "test-cluster";

    private static final String SERVICE_NAME = "hdfs";

    private static final String ROLE_NAME = "hdfs-NAMENODE";

    private static final String ORIGINAL_FAILURE_MESSAGE = "Failed to start role NAMENODE on host test-host";

    private static final String ROLE_STDERR_MARKER = "\nRole stderr:\n";

    // Must stay longer than the cb.cm.role.stderr.fetch.timeout.seconds fetch budget, which Profile_template lowers to 2s
    // (-Dcb.cm.role.stderr.fetch.timeout.seconds=2 in CB_JAVA_OPTS) for mock ITs so the mock only has to be delayed a little beyond it.
    private static final int DELAY_ABOVE_FETCH_BUDGET_MILLIS = 4_000;

    @Inject
    private BlueprintTestClient blueprintTestClient;

    @Inject
    private DistroXTestClient distroXTestClient;

    @Override
    protected void setupTest(TestContext testContext) {
        createDefaultUser(testContext);
        createDefaultCredential(testContext);
        createDefaultImageCatalog(testContext);
        createDefaultDatalake(testContext);
        createCmBlueprint(testContext);
    }

    @Test(dataProvider = TEST_CONTEXT_WITH_MOCK)
    @Description(
            given = "a running Cloudera Manager cluster",
            when = "the cluster start command fails and the failed role's stderr can be fetched",
            then = "the failure status reason keeps the original message and is appended with the redacted role stderr extract")
    public void testCommandFailureAppendsRoleStderrExtract(MockedTestContext testContext) {
        String stack = createStartableCluster(testContext);
        testContext.get(stack, DistroXTestDto.class)
                // No stderr override: the mock returns its default stderr whose last 'Caused by:' line is the extract.
                .mockCm().commandsByCommandId().get().pathVariable("commandId", START_COMMAND_ID)
                    .thenReturn(failedStartParentCommand(), null, 200, 0, ApiCommand.class.getName())
                .mockCm().commandsByCommandId().get().pathVariable("commandId", LEAF_COMMAND_ID)
                    .thenReturn(failedStartLeafCommand(ORIGINAL_FAILURE_MESSAGE), null, 200, 0, ApiCommand.class.getName())
                .when(distroXTestClient.start(), key(stack))
                .await(START_FAILED, key(stack).withWaitForFlowFail().withIgnoredStatues(Set.of(Status.UNREACHABLE)))
                .then((tc, dto, client) -> {
                    assertStatusReasonContains(dto, ORIGINAL_FAILURE_MESSAGE, ROLE_STDERR_MARKER, "Address already in use");
                    return dto;
                });
        testContext.get(stack, DistroXTestDto.class).validate();
    }

    @Test(dataProvider = TEST_CONTEXT_WITH_MOCK)
    @Description(
            given = "a running Cloudera Manager cluster",
            when = "the cluster start command fails and the failed role's stderr endpoint returns HTTP 500",
            then = "the failure status reason keeps the original message and is not appended with any role stderr")
    public void testCommandFailureWithStderrServerErrorKeepsOriginalMessage(MockedTestContext testContext) {
        String stack = createStartableCluster(testContext);
        testContext.get(stack, DistroXTestDto.class)
                .mockCm().commandsByCommandId().get().pathVariable("commandId", START_COMMAND_ID)
                    .thenReturn(failedStartParentCommand(), null, 200, 0, ApiCommand.class.getName())
                .mockCm().commandsByCommandId().get().pathVariable("commandId", LEAF_COMMAND_ID)
                    .thenReturn(failedStartLeafCommand(ORIGINAL_FAILURE_MESSAGE), null, 200, 0, ApiCommand.class.getName())
                .mockCm().clustersServicesRolesStdErr().get()
                    .pathVariable("clusterName", CLUSTER_NAME)
                    .pathVariable("serviceName", SERVICE_NAME)
                    .pathVariable("roleName", ROLE_NAME)
                    .thenReturn("stderr endpoint is down", 500, 0)
                .when(distroXTestClient.start(), key(stack))
                .await(START_FAILED, key(stack).withWaitForFlowFail().withIgnoredStatues(Set.of(Status.UNREACHABLE)))
                .then((tc, dto, client) -> {
                    assertStatusReasonContains(dto, ORIGINAL_FAILURE_MESSAGE);
                    assertStatusReasonDoesNotContain(dto, ROLE_STDERR_MARKER);
                    return dto;
                });
        testContext.get(stack, DistroXTestDto.class).validate();
    }

    @Test(dataProvider = TEST_CONTEXT_WITH_MOCK)
    @Description(
            given = "a running Cloudera Manager cluster",
            when = "the cluster start command fails and the failed role's stderr endpoint responds slower than the fetch budget",
            then = "the failure status reason keeps the original message and no stderr extract is appended")
    public void testCommandFailureWithSlowStderrKeepsOriginalMessage(MockedTestContext testContext) {
        String stack = createStartableCluster(testContext);
        testContext.get(stack, DistroXTestDto.class)
                .mockCm().commandsByCommandId().get().pathVariable("commandId", START_COMMAND_ID)
                    .thenReturn(failedStartParentCommand(), null, 200, 0, ApiCommand.class.getName())
                .mockCm().commandsByCommandId().get().pathVariable("commandId", LEAF_COMMAND_ID)
                    .thenReturn(failedStartLeafCommand(ORIGINAL_FAILURE_MESSAGE), null, 200, 0, ApiCommand.class.getName())
                .mockCm().clustersServicesRolesStdErr().get()
                    .pathVariable("clusterName", CLUSTER_NAME)
                    .pathVariable("serviceName", SERVICE_NAME)
                    .pathVariable("roleName", ROLE_NAME)
                    .withDelay(DELAY_ABOVE_FETCH_BUDGET_MILLIS)
                    .thenReturn("Caused by: java.net.BindException: Address already in use", null, 200, 0, String.class.getName())
                .when(distroXTestClient.start(), key(stack))
                .await(START_FAILED, key(stack).withWaitForFlowFail().withIgnoredStatues(Set.of(Status.UNREACHABLE)))
                .then((tc, dto, client) -> {
                    assertStatusReasonContains(dto, ORIGINAL_FAILURE_MESSAGE);
                    assertStatusReasonDoesNotContain(dto, "Address already in use");
                    return dto;
                });
        testContext.get(stack, DistroXTestDto.class).validate();
    }

    @Test(dataProvider = TEST_CONTEXT_WITH_MOCK)
    @Description(
            given = "a running Cloudera Manager cluster",
            when = "the cluster start command fails and the failed role's stderr contains secrets",
            then = "the failure status reason contains the redaction mask and never the raw secrets")
    public void testCommandFailureRedactsSecretsInRoleStderr(MockedTestContext testContext) {
        // Built by concatenation at runtime so static secret scanners do not flag the source.
        String secretValue = "sup3r" + "S3cr3t" + "Value";
        String awsAccessKeyId = "AKIA" + "ABCDEFGHIJKLMNOP";
        String secretStderr = "2026-11-23 10:15:42,001 ERROR RoleStarter: failed to start\n"
                + "Caused by: java.lang.RuntimeException: connect failed password=" + secretValue + " awsKeyId=" + awsAccessKeyId + "\n";
        String stack = createStartableCluster(testContext);
        testContext.get(stack, DistroXTestDto.class)
                .mockCm().commandsByCommandId().get().pathVariable("commandId", START_COMMAND_ID)
                    .thenReturn(failedStartParentCommand(), null, 200, 0, ApiCommand.class.getName())
                .mockCm().commandsByCommandId().get().pathVariable("commandId", LEAF_COMMAND_ID)
                    .thenReturn(failedStartLeafCommand(ORIGINAL_FAILURE_MESSAGE), null, 200, 0, ApiCommand.class.getName())
                .mockCm().clustersServicesRolesStdErr().get()
                    .pathVariable("clusterName", CLUSTER_NAME)
                    .pathVariable("serviceName", SERVICE_NAME)
                    .pathVariable("roleName", ROLE_NAME)
                    .thenReturn(secretStderr, null, 200, 0, String.class.getName())
                .when(distroXTestClient.start(), key(stack))
                .await(START_FAILED, key(stack).withWaitForFlowFail().withIgnoredStatues(Set.of(Status.UNREACHABLE)))
                .then((tc, dto, client) -> {
                    assertStatusReasonContains(dto, ROLE_STDERR_MARKER, "****");
                    assertStatusReasonDoesNotContain(dto, secretValue, awsAccessKeyId);
                    return dto;
                });
        testContext.get(stack, DistroXTestDto.class).validate();
    }

    private String createStartableCluster(MockedTestContext testContext) {
        String name = testContext.get(BlueprintTestDto.class).getRequest().getName();
        String cm = resourcePropertyProvider().getName();
        String cmcluster = resourcePropertyProvider().getName();
        String stack = resourcePropertyProvider().getName();
        testContext
                .given(cm, DistroXClouderaManagerTestDto.class)
                .given(cmcluster, DistroXClusterTestDto.class)
                .withValidateBlueprint(Boolean.FALSE)
                .withBlueprintName(name)
                .withClouderaManager(cm)
                .given(stack, DistroXTestDto.class)
                .withCluster(cmcluster)
                .when(distroXTestClient.create(), key(stack))
                .await(STACK_AVAILABLE, key(stack))
                .when(distroXTestClient.stop(), key(stack))
                .await(STACK_STOPPED, key(stack).withIgnoredStatues(Set.of(Status.UNREACHABLE)));
        return stack;
    }

    private ApiCommand failedStartParentCommand() {
        return new ApiCommand()
                .id(Long.valueOf(START_COMMAND_ID))
                .name("Start")
                .active(Boolean.FALSE)
                .success(Boolean.FALSE)
                .children(new ApiCommandList().items(List.of(
                        new ApiCommand()
                                .id(Long.valueOf(LEAF_COMMAND_ID))
                                .active(Boolean.FALSE)
                                .success(Boolean.FALSE))));
    }

    private ApiCommand failedStartLeafCommand(String resultMessage) {
        return new ApiCommand()
                .id(Long.valueOf(LEAF_COMMAND_ID))
                .name("Start NAMENODE")
                .active(Boolean.FALSE)
                .success(Boolean.FALSE)
                .resultMessage(resultMessage)
                .clusterRef(new ApiClusterRef().clusterName(CLUSTER_NAME))
                .serviceRef(new ApiServiceRef().clusterName(CLUSTER_NAME).serviceName(SERVICE_NAME))
                .roleRef(new ApiRoleRef().clusterName(CLUSTER_NAME).serviceName(SERVICE_NAME).roleName(ROLE_NAME));
    }

    private void assertStatusReasonContains(DistroXTestDto dto, String... expectedSubstrings) {
        String statusReason = statusReason(dto);
        Log.log(LOGGER, "Asserting status reason contains expected substrings. Status reason: '" + statusReason + "'");
        for (String expected : expectedSubstrings) {
            if (!statusReason.contains(expected)) {
                throw new TestFailException("Expected status reason to contain '" + expected + "' but was: '" + statusReason + "'");
            }
        }
    }

    private void assertStatusReasonDoesNotContain(DistroXTestDto dto, String... unexpectedSubstrings) {
        String statusReason = statusReason(dto);
        for (String unexpected : unexpectedSubstrings) {
            if (statusReason.contains(unexpected)) {
                throw new TestFailException("Expected status reason NOT to contain '" + unexpected + "' but was: '" + statusReason + "'");
            }
        }
    }

    private String statusReason(DistroXTestDto dto) {
        StackV4Response response = dto.getResponse();
        String stackReason = response != null ? response.getStatusReason() : null;
        String clusterReason = response != null && response.getCluster() != null ? response.getCluster().getStatusReason() : null;
        return (stackReason == null ? "" : stackReason) + " " + (clusterReason == null ? "" : clusterReason);
    }

    @Override
    protected BlueprintTestClient blueprintTestClient() {
        return blueprintTestClient;
    }
}
