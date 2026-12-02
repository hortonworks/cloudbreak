package com.sequenceiq.datalake.service.sdx;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import jakarta.inject.Inject;
import jakarta.ws.rs.InternalServerErrorException;

import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import com.dyngr.exception.UserBreakException;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.StackV4Endpoint;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.StackStatusV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.StackV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.instancegroup.InstanceGroupV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.instancegroup.instancemetadata.InstanceMetaDataV4Response;
import com.sequenceiq.cloudbreak.cloud.scheduler.PollGroup;
import com.sequenceiq.cloudbreak.common.exception.WebApplicationExceptionMessageExtractor;
import com.sequenceiq.cloudbreak.common.json.JsonUtil;
import com.sequenceiq.cloudbreak.util.FileReaderUtils;
import com.sequenceiq.datalake.entity.SdxCluster;
import com.sequenceiq.datalake.flow.statestore.DatalakeInMemoryStateStore;
import com.sequenceiq.datalake.repository.SdxClusterRepository;
import com.sequenceiq.datalake.service.sdx.flowcheck.CloudbreakFlowService;
import com.sequenceiq.datalake.service.sdx.flowcheck.FlowCheckResponseToFlowStateConverter;
import com.sequenceiq.datalake.service.sdx.status.SdxStatusService;
import com.sequenceiq.flow.api.FlowEndpoint;
import com.sequenceiq.flow.api.model.FlowCheckResponse;
import com.sequenceiq.flow.service.FlowFailureReasonBuilder;
import com.sequenceiq.flow.service.FlowNameFormatService;

/**
 * Wires the real {@link CloudbreakPoller}, {@link UnhealthyInstancesMessageBuilder}, {@link CloudbreakStackService}, {@link CloudbreakFlowService}
 * and {@link SdxStatusService#getShortStatusMessage(StackStatusV4Response)} together in a Spring context, mocking only the Cloudbreak and flow
 * endpoints, so that the NODE_FAILURE message is proved end to end, including the default {@code @Value} limits of the message builder.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = CloudbreakPollerNodeFailureComponentTest.TestAppContext.class)
class CloudbreakPollerNodeFailureComponentTest {

    private static final Long ID = 1L;

    private static final String CLUSTER_NAME = "clusterName";

    private static final String ACCOUNT_ID = "accountid";

    private static final String CHAIN_ID = "chainId";

    private static final String SHORT_STATUS_MESSAGE = "Stack status: NODE_FAILURE, cluster status: NODE_FAILURE, reason: ";

    private static final String BASE_MESSAGE = "VM replace failed on 'clusterName' cluster. Reason: " + SHORT_STATUS_MESSAGE;

    @Inject
    private CloudbreakPoller underTest;

    @MockitoBean
    private StackV4Endpoint stackV4Endpoint;

    @MockitoBean
    private FlowEndpoint flowEndpoint;

    @MockitoBean
    private SdxStatusService sdxStatusService;

    @MockitoBean
    private SdxClusterRepository sdxClusterRepository;

    @MockitoBean
    private WebApplicationExceptionMessageExtractor exceptionMessageExtractor;

    private SdxCluster sdxCluster;

    private PollingConfig pollingConfig;

    @BeforeEach
    void setUp() {
        sdxCluster = new SdxCluster();
        sdxCluster.setId(ID);
        sdxCluster.setAccountId(ACCOUNT_ID);
        sdxCluster.setClusterName(CLUSTER_NAME);
        sdxCluster.setLastCbFlowChainId(CHAIN_ID);
        DatalakeInMemoryStateStore.put(ID, PollGroup.POLLABLE);
        pollingConfig = new PollingConfig(100, TimeUnit.MILLISECONDS, 5, TimeUnit.SECONDS);

        FlowCheckResponse finishedFlow = new FlowCheckResponse();
        finishedFlow.setHasActiveFlow(false);
        finishedFlow.setLatestFlowFinalizedAndFailed(false);
        when(flowEndpoint.hasFlowRunningByChainId(CHAIN_ID)).thenReturn(finishedFlow);
        // only the pure message formatting of the status service is needed, not its collaborators
        when(sdxStatusService.getShortStatusMessage(any(StackStatusV4Response.class))).thenCallRealMethod();
    }

    @AfterEach
    void tearDown() {
        DatalakeInMemoryStateStore.delete(ID);
    }

    @Test
    void testNodeFailureAfterFinishedFlowListsTheUnhealthyInstancesFromTheStackFixture() throws Exception {
        when(stackV4Endpoint.getStatusByName(anyLong(), anyString(), anyString())).thenReturn(statusResponse(Status.NODE_FAILURE, Status.NODE_FAILURE));
        when(stackV4Endpoint.get(0L, CLUSTER_NAME, Set.of(), ACCOUNT_ID)).thenReturn(stackFromFixture());

        assertThatThrownBy(() -> underTest.pollUpdateUntilAvailable("VM replace", sdxCluster, pollingConfig))
                .isInstanceOf(UserBreakException.class)
                .hasMessage(BASE_MESSAGE + "Unhealthy instances (2): "
                        + "dl-gateway0: STOPPED, "
                        + "dl-idbroker0: DELETED_ON_PROVIDER_SIDE (Instance was deleted on the provider side)");

        verify(stackV4Endpoint, times(1)).get(0L, CLUSTER_NAME, Set.of(), ACCOUNT_ID);
    }

    @Test
    void testNodeFailureWithMoreUnhealthyInstancesThanTheDefaultLimitListsOnlyTheFirstTen() {
        when(stackV4Endpoint.getStatusByName(anyLong(), anyString(), anyString())).thenReturn(statusResponse(Status.NODE_FAILURE, Status.NODE_FAILURE));
        when(stackV4Endpoint.get(0L, CLUSTER_NAME, Set.of(), ACCOUNT_ID)).thenReturn(stackWithStoppedWorkers(12));

        assertThatThrownBy(() -> underTest.pollUpdateUntilAvailable("VM replace", sdxCluster, pollingConfig))
                .isInstanceOf(UserBreakException.class)
                .hasMessage(BASE_MESSAGE + "Unhealthy instances (12): "
                        + "dl-worker00: STOPPED, dl-worker01: STOPPED, dl-worker02: STOPPED, "
                        + "dl-worker03: STOPPED, dl-worker04: STOPPED, dl-worker05: STOPPED, "
                        + "dl-worker06: STOPPED, dl-worker07: STOPPED, dl-worker08: STOPPED, "
                        + "dl-worker09: STOPPED and 2 more");

        verify(stackV4Endpoint, times(1)).get(0L, CLUSTER_NAME, Set.of(), ACCOUNT_ID);
    }

    @Test
    void testNodeFailureAbbreviatesAReasonLongerThanTheDefaultMaximumReasonLength() {
        when(stackV4Endpoint.getStatusByName(anyLong(), anyString(), anyString())).thenReturn(statusResponse(Status.NODE_FAILURE, Status.NODE_FAILURE));
        when(stackV4Endpoint.get(0L, CLUSTER_NAME, Set.of(), ACCOUNT_ID)).thenReturn(stackWithOneFailedInstance(StringUtils.repeat("r", 300)));

        assertThatThrownBy(() -> underTest.pollUpdateUntilAvailable("VM replace", sdxCluster, pollingConfig))
                .isInstanceOf(UserBreakException.class)
                .hasMessage(BASE_MESSAGE + "Unhealthy instances (1): dl-master0: FAILED (" + StringUtils.repeat("r", 197) + "...)");
    }

    @Test
    void testNodeFailureKeepsTheOriginalMessageWhenTheStackCanNotBeFetched() {
        when(stackV4Endpoint.getStatusByName(anyLong(), anyString(), anyString())).thenReturn(statusResponse(Status.NODE_FAILURE, Status.NODE_FAILURE));
        when(stackV4Endpoint.get(0L, CLUSTER_NAME, Set.of(), ACCOUNT_ID)).thenThrow(new InternalServerErrorException());
        when(exceptionMessageExtractor.getErrorMessage(any(InternalServerErrorException.class))).thenReturn("Internal server error");

        assertThatThrownBy(() -> underTest.pollUpdateUntilAvailable("VM replace", sdxCluster, pollingConfig))
                .isInstanceOf(UserBreakException.class)
                .hasMessage(BASE_MESSAGE);

        verify(stackV4Endpoint, times(1)).get(0L, CLUSTER_NAME, Set.of(), ACCOUNT_ID);
    }

    @Test
    void testAvailableStackDoesNotFetchTheStack() {
        when(stackV4Endpoint.getStatusByName(anyLong(), anyString(), anyString())).thenReturn(statusResponse(Status.AVAILABLE, Status.AVAILABLE));

        underTest.pollUpdateUntilAvailable("VM replace", sdxCluster, pollingConfig);

        verify(stackV4Endpoint, never()).get(anyLong(), anyString(), any(), anyString());
    }

    private StackStatusV4Response statusResponse(Status status, Status clusterStatus) {
        StackStatusV4Response response = new StackStatusV4Response();
        response.setStatus(status);
        response.setStatusReason("");
        response.setClusterStatus(clusterStatus);
        response.setClusterStatusReason("");
        return response;
    }

    private StackV4Response stackFromFixture() throws Exception {
        String json = FileReaderUtils.readFileFromClasspath("/nodefailure/stack-with-unhealthy-instances.json");
        return JsonUtil.readValue(json, StackV4Response.class);
    }

    private StackV4Response stackWithStoppedWorkers(int count) {
        InstanceGroupV4Response workers = new InstanceGroupV4Response();
        workers.setName("worker");
        workers.setMetadata(IntStream.range(0, count)
                .mapToObj(index -> {
                    InstanceMetaDataV4Response instance = new InstanceMetaDataV4Response();
                    instance.setInstanceId("i-worker" + index);
                    instance.setDiscoveryFQDN(String.format("dl-worker%02d.dl.xcu2-8y8x.wl.cloudera.site", index));
                    instance.setInstanceStatus(InstanceStatus.STOPPED);
                    return instance;
                })
                .collect(Collectors.toSet()));
        StackV4Response stack = new StackV4Response();
        stack.setInstanceGroups(List.of(workers));
        return stack;
    }

    private StackV4Response stackWithOneFailedInstance(String statusReason) {
        InstanceGroupV4Response master = new InstanceGroupV4Response();
        master.setName("master");
        InstanceMetaDataV4Response instance = new InstanceMetaDataV4Response();
        instance.setInstanceId("i-master0");
        instance.setDiscoveryFQDN("dl-master0.dl.xcu2-8y8x.wl.cloudera.site");
        instance.setInstanceStatus(InstanceStatus.FAILED);
        instance.setStatusReason(statusReason);
        master.setMetadata(Set.of(instance));
        StackV4Response stack = new StackV4Response();
        stack.setInstanceGroups(List.of(master));
        return stack;
    }

    @Configuration
    @Import({
            CloudbreakPoller.class,
            DatalakePollingCancellationService.class,
            UnhealthyInstancesMessageBuilder.class,
            CloudbreakStackService.class,
            CloudbreakFlowService.class,
            FlowCheckResponseToFlowStateConverter.class,
            FlowFailureReasonBuilder.class,
            FlowNameFormatService.class
    })
    static class TestAppContext {
    }
}
