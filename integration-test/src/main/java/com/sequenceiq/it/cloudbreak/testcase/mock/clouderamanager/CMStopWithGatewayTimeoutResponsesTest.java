package com.sequenceiq.it.cloudbreak.testcase.mock.clouderamanager;

import static com.sequenceiq.it.cloudbreak.context.RunningParameter.key;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import jakarta.inject.Inject;

import org.springframework.http.HttpStatus;
import org.testng.annotations.Test;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.it.cloudbreak.client.BlueprintTestClient;
import com.sequenceiq.it.cloudbreak.client.DistroXTestClient;
import com.sequenceiq.it.cloudbreak.context.Description;
import com.sequenceiq.it.cloudbreak.context.MockedTestContext;
import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.dto.blueprint.BlueprintTestDto;
import com.sequenceiq.it.cloudbreak.dto.distrox.DistroXTestDto;
import com.sequenceiq.it.cloudbreak.dto.distrox.cluster.DistroXClusterTestDto;
import com.sequenceiq.it.cloudbreak.dto.distrox.cluster.clouderamanager.DistroXClouderaManagerTestDto;

public class CMStopWithGatewayTimeoutResponsesTest extends AbstractClouderaManagerTest {

    private static final String CLUSTER_STOP_COMMAND_ID = "2";

    // More than the 5 consecutive failures that would fail the polling without the gateway timeout handling
    private static final int GATEWAY_TIMEOUT_RESPONSES = 7;

    // Keep in sync with ClouderaManagerBusyPollingGuard#CM_SERVER_STATE_COMMAND in cluster-cm
    private static final String CM_SERVER_STATE_COMMAND = "systemctl show -p ActiveState -p MainPID cloudera-scm-server";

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
            given = "a Cloudera Manager cluster whose Cloudera Manager server process is running",
            when = "the cluster is stopped and polling the stop command returns Gateway Timeout more times than the tolerated consecutive failures",
            then = "the polling should continue while the Cloudera Manager server process is reported running and the cluster should be stopped")
    public void testStopWhenCmIsRunningButRespondsWithGatewayTimeout(MockedTestContext testContext) {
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
                .resetCalls()
                .mockCm().commandsByCommandId().get().pathVariable("commandId", CLUSTER_STOP_COMMAND_ID)
                .thenReturn(HttpStatus.GATEWAY_TIMEOUT.getReasonPhrase(), HttpStatus.GATEWAY_TIMEOUT.value(), GATEWAY_TIMEOUT_RESPONSES)
                .when(distroXTestClient.stop(), key(stack))
                .await(STACK_STOPPED, key(stack).withIgnoredStatues(Set.of(Status.UNREACHABLE)))
                .mockCm().commandsByCommandId().get().pathVariable("commandId", CLUSTER_STOP_COMMAND_ID)
                .atLeast(GATEWAY_TIMEOUT_RESPONSES + 1).verify()
                .mockSalt().run().post().bodyContains(Set.of("fun=cmd.run", URLEncoder.encode(CM_SERVER_STATE_COMMAND, StandardCharsets.UTF_8)), 1)
                .atLeast(GATEWAY_TIMEOUT_RESPONSES).verify()
                .validate();
    }

    @Test(dataProvider = TEST_CONTEXT_WITH_MOCK)
    @Description(
            given = "a Cloudera Manager cluster whose Cloudera Manager server process is running",
            when = "the cluster is stopped and the Cloudera Manager checks before the stop return Gateway Timeout",
            then = "Cloudera Manager should be considered running, the services should be stopped and the cluster should be stopped")
    public void testStopWhenCmIsRunningButRespondsWithGatewayTimeoutBeforeTheStop(MockedTestContext testContext) {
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
                .resetCalls()
                .mockCm().cmVersion().get()
                .thenReturn(HttpStatus.GATEWAY_TIMEOUT.getReasonPhrase(), HttpStatus.GATEWAY_TIMEOUT.value(), GATEWAY_TIMEOUT_RESPONSES)
                .mockCm().toolsEcho().get()
                .thenReturn(HttpStatus.GATEWAY_TIMEOUT.getReasonPhrase(), HttpStatus.GATEWAY_TIMEOUT.value(), 1)
                .when(distroXTestClient.stop(), key(stack))
                .await(STACK_STOPPED, key(stack).withIgnoredStatues(Set.of(Status.UNREACHABLE)))
                .mockCm().toolsEcho().get().atLeast(1).verify()
                .mockCm().commandsByCommandId().get().pathVariable("commandId", CLUSTER_STOP_COMMAND_ID).atLeast(1).verify()
                .mockSalt().run().post().bodyContains(Set.of("fun=cmd.run", URLEncoder.encode(CM_SERVER_STATE_COMMAND, StandardCharsets.UTF_8)), 1)
                .atLeast(1).verify()
                .validate();
    }

    @Override
    protected BlueprintTestClient blueprintTestClient() {
        return blueprintTestClient;
    }
}
