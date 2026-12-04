package com.sequenceiq.freeipa.flow.freeipa.downscale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.data.util.Pair;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockReset;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.auth.crn.RegionAwareInternalCrnGeneratorFactory;
import com.sequenceiq.cloudbreak.cloud.Authenticator;
import com.sequenceiq.cloudbreak.cloud.CloudConnector;
import com.sequenceiq.cloudbreak.cloud.ResourceConnector;
import com.sequenceiq.cloudbreak.cloud.context.AuthenticatedContext;
import com.sequenceiq.cloudbreak.cloud.handler.DownscaleStackCollectResourcesHandler;
import com.sequenceiq.cloudbreak.cloud.handler.DownscaleStackHandler;
import com.sequenceiq.cloudbreak.cloud.init.CloudPlatformConnectors;
import com.sequenceiq.cloudbreak.cloud.init.CloudPlatformInitializer;
import com.sequenceiq.cloudbreak.cloud.model.CloudCredential;
import com.sequenceiq.cloudbreak.cloud.model.CloudInstance;
import com.sequenceiq.cloudbreak.cloud.model.CloudStack;
import com.sequenceiq.cloudbreak.cloud.scheduler.SyncPollingScheduler;
import com.sequenceiq.cloudbreak.cloud.task.PollTask;
import com.sequenceiq.cloudbreak.cloud.task.PollTaskFactory;
import com.sequenceiq.cloudbreak.cloud.task.ResourcesStatePollerResult;
import com.sequenceiq.cloudbreak.common.event.Payload;
import com.sequenceiq.cloudbreak.common.exception.WebApplicationExceptionMessageExtractor;
import com.sequenceiq.cloudbreak.common.json.JsonUtil;
import com.sequenceiq.cloudbreak.ha.NodeConfig;
import com.sequenceiq.cloudbreak.ha.service.NodeValidator;
import com.sequenceiq.cloudbreak.orchestrator.host.HostOrchestrator;
import com.sequenceiq.environment.api.v1.environment.endpoint.EnvironmentEndpoint;
import com.sequenceiq.environment.api.v1.environment.model.response.DetailedEnvironmentResponse;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.flow.core.Flow2Handler;
import com.sequenceiq.flow.core.FlowRegister;
import com.sequenceiq.flow.core.edh.FlowUsageSender;
import com.sequenceiq.flow.core.stats.FlowOperationStatisticsPersister;
import com.sequenceiq.flow.domain.FlowLog;
import com.sequenceiq.flow.repository.FlowLogRepository;
import com.sequenceiq.flow.service.FlowCancelService;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.DetailedStackStatus;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.instance.InstanceStatus;
import com.sequenceiq.freeipa.client.FreeIpaClient;
import com.sequenceiq.freeipa.converter.cloud.CredentialToCloudCredentialConverter;
import com.sequenceiq.freeipa.converter.cloud.InstanceMetaDataToCloudInstanceConverter;
import com.sequenceiq.freeipa.converter.cloud.ResourceToCloudResourceConverter;
import com.sequenceiq.freeipa.converter.cloud.StackToCloudStackConverter;
import com.sequenceiq.freeipa.entity.FreeIpa;
import com.sequenceiq.freeipa.entity.InstanceGroup;
import com.sequenceiq.freeipa.entity.InstanceMetaData;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.entity.StackStatus;
import com.sequenceiq.freeipa.events.EventSenderService;
import com.sequenceiq.freeipa.flow.AbstractFreeIpaFlowIntegrationTest;
import com.sequenceiq.freeipa.flow.FillInMemoryStateStoreRestartAction;
import com.sequenceiq.freeipa.flow.FlowIntegrationTestConfig;
import com.sequenceiq.freeipa.flow.StackStatusFinalizer;
import com.sequenceiq.freeipa.flow.freeipa.cleanup.handler.CertRevokeHandler;
import com.sequenceiq.freeipa.flow.freeipa.cleanup.handler.DnsRemoveHandler;
import com.sequenceiq.freeipa.flow.freeipa.common.FreeIpaFailedFlowAnalyzer;
import com.sequenceiq.freeipa.flow.freeipa.common.FreeIpaValidationProperties;
import com.sequenceiq.freeipa.flow.freeipa.downscale.action.FreeIpaDownscaleActions;
import com.sequenceiq.freeipa.flow.freeipa.downscale.event.DownscaleEvent;
import com.sequenceiq.freeipa.flow.freeipa.downscale.event.keepalive.PlanKeepAliveCleanupResponse;
import com.sequenceiq.freeipa.flow.freeipa.downscale.handler.CollectAdditionalHostnamesHandler;
import com.sequenceiq.freeipa.flow.freeipa.downscale.handler.RemoveHostsHandler;
import com.sequenceiq.freeipa.flow.freeipa.downscale.handler.RemoveKeepAliveEntriesHandler;
import com.sequenceiq.freeipa.flow.freeipa.downscale.handler.RemoveReplicationAgreementsHandler;
import com.sequenceiq.freeipa.flow.freeipa.downscale.handler.ServerRemoveHandler;
import com.sequenceiq.freeipa.flow.freeipa.downscale.handler.StopFreeIpaReplicationHandler;
import com.sequenceiq.freeipa.flow.freeipa.downscale.handler.StopTelemetryHandler;
import com.sequenceiq.freeipa.flow.freeipa.downscale.handler.UpdateDnsSoaRecordsHandler;
import com.sequenceiq.freeipa.flow.freeipa.downscale.handler.VerifyReplicationCleanupHandler;
import com.sequenceiq.freeipa.flow.freeipa.provision.handler.ClusterProxyUpdateRegistrationHandler;
import com.sequenceiq.freeipa.flow.stack.termination.action.TerminationService;
import com.sequenceiq.freeipa.service.BootstrapService;
import com.sequenceiq.freeipa.service.CredentialService;
import com.sequenceiq.freeipa.service.EnvironmentService;
import com.sequenceiq.freeipa.service.GatewayConfigService;
import com.sequenceiq.freeipa.service.client.CachedEnvironmentClientService;
import com.sequenceiq.freeipa.service.config.KerberosConfigUpdateService;
import com.sequenceiq.freeipa.service.freeipa.FreeIpaClientFactory;
import com.sequenceiq.freeipa.service.freeipa.FreeIpaService;
import com.sequenceiq.freeipa.service.freeipa.cleanup.CleanupService;
import com.sequenceiq.freeipa.service.freeipa.cleanup.KeepAliveCleanupPlan;
import com.sequenceiq.freeipa.service.freeipa.cleanup.KeepAliveEntryCleanupService;
import com.sequenceiq.freeipa.service.freeipa.cleanup.VerifyReplicationCleanupService;
import com.sequenceiq.freeipa.service.freeipa.dns.DnsSoaRecordService;
import com.sequenceiq.freeipa.service.freeipa.flow.FreeIpaFlowManager;
import com.sequenceiq.freeipa.service.freeipa.flow.FreeIpaNodeUtilService;
import com.sequenceiq.freeipa.service.freeipa.flow.FreeIpaServicesStopService;
import com.sequenceiq.freeipa.service.freeipa.flow.FreeIpaTopologyService;
import com.sequenceiq.freeipa.service.loadbalancer.FreeIpaLoadBalancerService;
import com.sequenceiq.freeipa.service.operation.OperationService;
import com.sequenceiq.freeipa.service.resource.ResourceAttributeUtil;
import com.sequenceiq.freeipa.service.resource.ResourceService;
import com.sequenceiq.freeipa.service.stack.ClusterProxyService;
import com.sequenceiq.freeipa.service.stack.StackService;
import com.sequenceiq.freeipa.service.stack.StackUpdater;
import com.sequenceiq.freeipa.service.stack.instance.InstanceGroupService;
import com.sequenceiq.freeipa.service.telemetry.TelemetryAgentService;
import com.sequenceiq.freeipa.sync.FreeipaJobService;

import io.micrometer.core.instrument.MeterRegistry;

@ActiveProfiles("integration-test")
@ExtendWith(SpringExtension.class)
class FreeIpaDownscaleFlowIntegrationTest extends AbstractFreeIpaFlowIntegrationTest {

    private static final String USER_CRN = "crn:cdp:iam:us-west-1:" + UUID.randomUUID() + ":user:" + UUID.randomUUID();

    private static final long STACK_ID = 1L;

    private static final String OPERATION_ID = "operationId";

    private static final String ACCOUNT_ID = "accountId";

    private static final String ENVIRONMENT_CRN = "env-crn";

    private static final KeepAliveCleanupPlan KEEP_ALIVE_CLEANUP_PLAN = new KeepAliveCleanupPlan(Set.of("departing.example.com"),
            "surviving1.example.com", Set.of("surviving1.example.com", "surviving2.example.com"), 1_700_000_090_000L);

    @MockitoBean(reset = MockReset.NONE)
    private StackService stackService;

    @MockitoBean
    private FlowOperationStatisticsPersister flowOperationStatisticsPersister;

    @MockitoBean
    private StackUpdater stackUpdater;

    @MockitoBean
    private TerminationService terminationService;

    @MockitoBean
    private CachedEnvironmentClientService cachedEnvironmentClientService;

    @MockitoBean
    private CredentialService credentialService;

    @MockitoBean
    private CredentialToCloudCredentialConverter credentialToCloudCredentialConverter;

    @MockitoBean
    private StackToCloudStackConverter stackToCloudStackConverter;

    @MockitoBean
    private ResourceService resourceService;

    @MockitoBean
    private InstanceMetaDataToCloudInstanceConverter instanceMetaDataToCloudInstanceConverter;

    @MockitoBean
    private CloudPlatformConnectors cloudPlatformConnectors;

    @MockitoBean
    private SyncPollingScheduler<ResourcesStatePollerResult> syncPollingScheduler;

    @MockitoBean
    private PollTaskFactory pollTaskFactory;

    @MockitoBean
    private ClusterProxyService clusterProxyService;

    @MockitoBean
    private FreeIpaClientFactory freeIpaClientFactory;

    @MockitoBean
    private TelemetryAgentService telemetryAgentService;

    @MockitoBean
    private FreeIpaLoadBalancerService freeIpaLoadBalancerService;

    @MockitoBean
    private InstanceGroupService instanceGroupService;

    @MockitoBean
    private CleanupService cleanupService;

    @MockitoBean
    private FreeIpaTopologyService freeIpaTopologyService;

    @Inject
    private FreeIpaService freeIpaService;

    @MockitoBean
    private DnsSoaRecordService dnsSoaRecordService;

    @MockitoBean
    private HostOrchestrator hostOrchestrator;

    @MockitoBean
    private GatewayConfigService gatewayConfigService;

    @MockitoBean
    private BootstrapService bootstrapService;

    @MockitoBean
    private VerifyReplicationCleanupService verifyReplicationCleanupService;

    @MockitoBean
    private KeepAliveEntryCleanupService keepAliveEntryCleanupService;

    @MockitoBean
    private KerberosConfigUpdateService kerberosConfigUpdateService;

    @MockitoBean
    private EnvironmentEndpoint environmentEndpoint;

    @MockitoBean
    private OperationService operationService;

    @MockitoBean
    private EnvironmentService environmentService;

    @MockitoBean
    private MeterRegistry meterRegistry;

    @MockitoBean
    private NodeConfig nodeConfig;

    @MockitoBean
    private NodeValidator nodeValidator;

    @MockitoBean
    private FlowCancelService flowCancelService;

    @MockitoBean
    private FlowUsageSender flowUsageSender;

    @MockitoBean
    private StackStatusFinalizer stackStatusFinalizer;

    @MockitoBean
    private EventSenderService eventSenderService;

    @MockitoBean
    private RegionAwareInternalCrnGeneratorFactory regionAwareInternalCrnGeneratorFactory;

    @MockitoBean
    private FreeIpaNodeUtilService freeIpaNodeUtilService;

    @MockitoBean
    private FreeIpaServicesStopService freeIpaServicesStopService;

    @Inject
    private FlowRegister flowRegister;

    @Inject
    private Flow2Handler flow2Handler;

    @Inject
    private FlowLogRepository flowLogRepository;

    @Inject
    private FreeIpaFlowManager freeIpaFlowManager;

    private Stack stack;

    @MockitoBean
    private FreeipaJobService jobService;

    @BeforeEach
    public void setup() throws Exception {
        stack = new Stack();
        stack.setId(STACK_ID);
        stack.setAccountId(ACCOUNT_ID);
        stack.setEnvironmentCrn(ENVIRONMENT_CRN);
        InstanceGroup ig = new InstanceGroup();
        ig.setInstanceMetaData(Set.of());
        stack.setInstanceGroups(Set.of(ig));
        when(stackService.getByIdWithListsInTransaction(STACK_ID)).thenReturn(stack);
        when(stackService.getStackById(STACK_ID)).thenReturn(stack);
        when(stackService.getEnvironmentCrnByStackId(STACK_ID)).thenReturn(ENVIRONMENT_CRN);

        CloudConnector cloudConnector = mock(CloudConnector.class);
        when(cloudPlatformConnectors.get(any())).thenReturn(cloudConnector);
        Authenticator authenticator = mock(Authenticator.class);
        AuthenticatedContext ac = mock(AuthenticatedContext.class);
        when(cloudConnector.authentication()).thenReturn(authenticator);
        when(authenticator.authenticate(any(), any())).thenReturn(ac);
        ResourceConnector resourceConnector = mock(ResourceConnector.class);
        when(cloudConnector.resources()).thenReturn(resourceConnector);
        when(resourceConnector.collectResourcesToRemove(any(), any(), any(), any())).thenReturn(List.of());
        when(resourceConnector.downscale(any(), any(), any(), any(), any())).thenReturn(List.of());
        PollTask<ResourcesStatePollerResult> pollTask = mock(PollTask.class);
        when(pollTaskFactory.newPollResourcesStateTask(any(), any(), anyBoolean())).thenReturn(pollTask);
        when(pollTask.completed(any())).thenReturn(Boolean.TRUE);

        when(stackToCloudStackConverter.convert(stack)).thenReturn(mock(CloudStack.class));
        when(credentialToCloudCredentialConverter.convert(any())).thenReturn(mock(CloudCredential.class));
        when(resourceService.getAllCloudResource(STACK_ID)).thenReturn(List.of());

        FreeIpaClient freeIpaClient = mock(FreeIpaClient.class);
        when(freeIpaClientFactory.getFreeIpaClientForStackId(STACK_ID)).thenReturn(freeIpaClient);
        when(freeIpaClient.findAllServers()).thenReturn(Set.of());

        when(cachedEnvironmentClientService.getByCrn(ENVIRONMENT_CRN)).thenReturn(new DetailedEnvironmentResponse());
        when(freeIpaLoadBalancerService.findByStackId(STACK_ID)).thenReturn(Optional.empty());

        when(cleanupService.removeServers(eq(STACK_ID), any())).thenReturn(Pair.of(Set.of(), Map.of()));
        when(cleanupService.revokeCerts(eq(STACK_ID), any())).thenReturn(Pair.of(Set.of(), Map.of()));
        when(cleanupService.removeDnsEntries(eq(STACK_ID), any(), any(), any(), any())).thenReturn(Pair.of(Set.of(), Map.of()));

        FreeIpa freeIpa = new FreeIpa();
        freeIpa.setDomain("example.com");
        when(freeIpaService.findByStackId(STACK_ID)).thenReturn(freeIpa);

        when(instanceGroupService.findByStackId(STACK_ID)).thenReturn(Set.of());

        doNothing().when(nodeValidator).checkForRecentHeartbeat();
    }

    @Test
    public void testDownscaleFlowCompletesWithReplicationCleanupState() throws Exception {
        when(keepAliveEntryCleanupService.planKeepAliveCleanup(any(Stack.class), any())).thenReturn(Optional.of(KEEP_ALIVE_CLEANUP_PLAN));

        FlowIdentifier flowIdentifier = triggerFlow(List.of());
        letItFlow(flowIdentifier);

        assertTrue(flowRegister.getRunningFlowIds().isEmpty(), "Flow should have finished");
        ArgumentCaptor<FlowLog> flowLog = ArgumentCaptor.forClass(FlowLog.class);
        verify(flowLogRepository, atLeastOnce()).save(flowLog.capture());
        assertTrue(flowLog.getAllValues().stream().anyMatch(FlowLog::getFinalized), "Flow should be finalized");
        verify(keepAliveEntryCleanupService).removeKeepAliveEntries(eq(STACK_ID), eq(KEEP_ALIVE_CLEANUP_PLAN));
        verify(verifyReplicationCleanupService).verifyOnSurvivingMasters(eq(STACK_ID), any());
        verify(stackUpdater).updateStackStatus(any(Stack.class), eq(DetailedStackStatus.DOWNSCALE_COMPLETED), eq("Downscale complete"));
    }

    @Test
    public void testDownscaleFlowSkipsTheKeepAliveEntryRemovalWhenNothingIsPlanned() throws Exception {
        when(keepAliveEntryCleanupService.planKeepAliveCleanup(any(Stack.class), any())).thenReturn(Optional.empty());

        FlowIdentifier flowIdentifier = triggerFlow(List.of());
        letItFlow(flowIdentifier);

        assertTrue(flowRegister.getRunningFlowIds().isEmpty(), "Flow should have finished");
        verify(keepAliveEntryCleanupService).planKeepAliveCleanup(any(Stack.class), any());
        verify(keepAliveEntryCleanupService, never()).removeKeepAliveEntries(any(), any());
        verify(verifyReplicationCleanupService).verifyOnSurvivingMasters(eq(STACK_ID), any());
        verify(stackUpdater).updateStackStatus(any(Stack.class), eq(DetailedStackStatus.DOWNSCALE_COMPLETED), eq("Downscale complete"));
    }

    @Test
    public void testRestartedDownscaleFlowReplaysTheSameKeepAliveCleanupPlan() throws Exception {
        // the restart action reads the status of the stack
        stack.setStackStatus(new StackStatus(stack, "Downscaling", DetailedStackStatus.DOWNSCALE_IN_PROGRESS));
        // the repository is a mock: keep the saved rows so that the engine finds the last row of the flow like it does with the database
        List<FlowLog> savedFlowLogs = new CopyOnWriteArrayList<>();
        when(flowLogRepository.save(any(FlowLog.class))).thenAnswer(invocation -> {
            FlowLog flowLog = invocation.getArgument(0);
            if (savedFlowLogs.stream().noneMatch(saved -> saved == flowLog)) {
                savedFlowLogs.add(flowLog);
            }
            return flowLog;
        });
        when(flowLogRepository.findFirstByFlowIdOrderByCreatedDesc(any())).thenAnswer(invocation -> {
            String flowId = invocation.getArgument(0);
            return savedFlowLogs.stream().filter(flowLog -> flowId.equals(flowLog.getFlowId())).reduce((first, second) -> second);
        });
        when(keepAliveEntryCleanupService.planKeepAliveCleanup(any(Stack.class), any())).thenReturn(Optional.of(KEEP_ALIVE_CLEANUP_PLAN));

        FlowIdentifier flowIdentifier = triggerFlow(List.of());
        letItFlow(flowIdentifier);
        assertTrue(flowRegister.getRunningFlowIds().isEmpty(), "Flow should have finished");
        verify(keepAliveEntryCleanupService).removeKeepAliveEntries(eq(STACK_ID), eq(KEEP_ALIVE_CLEANUP_PLAN));

        // the row the engine restarts from while the REMOVE step runs: it is saved in the PLAN state with the plan response as payload and
        // PLAN_KEEPALIVE_CLEANUP_FINISHED as next event, so replaying it fires the PLAN -> REMOVE transition
        FlowLog planLog = savedFlowLogs.stream()
                .filter(flowLog -> DownscaleFlowEvent.PLAN_KEEPALIVE_CLEANUP_FINISHED_EVENT.event().equals(flowLog.getNextEvent()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No flow log was saved for the plan response, saved rows: " + savedFlowLogs));
        assertEquals(PlanKeepAliveCleanupResponse.class.getName(), planLog.getPayloadType().getName());
        assertEquals(DownscaleState.DOWNSCALE_PLAN_KEEPALIVE_CLEANUP_STATE.name(), planLog.getCurrentState());
        Payload persistedPayload = JsonUtil.readValueUnchecked(planLog.getPayloadJackson(), Payload.class);
        assertEquals(KEEP_ALIVE_CLEANUP_PLAN, ((PlanKeepAliveCleanupResponse) persistedPayload).getPlan());

        flow2Handler.restartFlow(planLog);
        letItFlow(flowIdentifier);

        assertTrue(flowRegister.getRunningFlowIds().isEmpty(), "Restarted flow should have finished");
        // planned once, removed twice with the very same plan: the restart replays the plan from the flow log instead of planning again
        verify(keepAliveEntryCleanupService, times(1)).planKeepAliveCleanup(any(Stack.class), any());
        ArgumentCaptor<KeepAliveCleanupPlan> plans = ArgumentCaptor.forClass(KeepAliveCleanupPlan.class);
        verify(keepAliveEntryCleanupService, times(2)).removeKeepAliveEntries(eq(STACK_ID), plans.capture());
        assertEquals(KEEP_ALIVE_CLEANUP_PLAN, plans.getAllValues().get(0));
        assertEquals(plans.getAllValues().get(0), plans.getAllValues().get(1));
        // the replayed plan was read back from the persisted JSON, it is not the instance the first run got
        assertNotSame(plans.getAllValues().get(0), plans.getAllValues().get(1));
    }

    @Test
    public void testDownscaleFlowStopsReplicationOnDepartingHosts() throws Exception {
        InstanceMetaData instance = new InstanceMetaData();
        instance.setInstanceId("i-departing");
        instance.setDiscoveryFQDN("departing.example.com");
        instance.setInstanceStatus(InstanceStatus.CREATED);
        InstanceGroup instanceGroup = new InstanceGroup();
        instanceGroup.setInstanceMetaData(Set.of(instance));
        stack.setInstanceGroups(Set.of(instanceGroup));
        when(instanceMetaDataToCloudInstanceConverter.convert(any())).thenReturn(mock(CloudInstance.class));
        when(keepAliveEntryCleanupService.planKeepAliveCleanup(any(Stack.class), eq(List.of("departing.example.com"))))
                .thenReturn(Optional.of(KEEP_ALIVE_CLEANUP_PLAN));

        FlowIdentifier flowIdentifier = triggerFlow(List.of("i-departing"));
        letItFlow(flowIdentifier);

        assertTrue(flowRegister.getRunningFlowIds().isEmpty(), "Flow should have finished");
        InOrder inOrder = inOrder(freeIpaServicesStopService, keepAliveEntryCleanupService);
        inOrder.verify(freeIpaServicesStopService).stopServicesOnInstances(eq(STACK_ID), eq(List.of("i-departing")));
        inOrder.verify(keepAliveEntryCleanupService).planKeepAliveCleanup(any(Stack.class), eq(List.of("departing.example.com")));
        inOrder.verify(keepAliveEntryCleanupService).removeKeepAliveEntries(eq(STACK_ID), eq(KEEP_ALIVE_CLEANUP_PLAN));
        verify(verifyReplicationCleanupService).verifyOnSurvivingMasters(eq(STACK_ID), any());
    }

    private FlowIdentifier triggerFlow(List<String> instanceIds) {
        String selector = DownscaleFlowEvent.DOWNSCALE_EVENT.event();
        return ThreadBasedUserCrnProvider.doAs(
                USER_CRN,
                () -> freeIpaFlowManager.notify(selector,
                        new DownscaleEvent(selector, STACK_ID, instanceIds, 1, false, false, false, OPERATION_ID)));
    }

    private void letItFlow(FlowIdentifier flowIdentifier) {
        int i = 0;
        do {
            i++;
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
            }
        } while (flowRegister.get(flowIdentifier.getPollableId()) != null && i < 50);
    }

    @Profile("integration-test")
    @TestConfiguration
    @Import({
            FreeIpaDownscaleActions.class,
            DownscaleFlowConfig.class,
            FlowIntegrationTestConfig.class,
            CloudPlatformInitializer.class,
            ResourceToCloudResourceConverter.class,
            ResourceAttributeUtil.class,
            WebApplicationExceptionMessageExtractor.class,
            FreeIpaFailedFlowAnalyzer.class,
            FreeIpaValidationProperties.class,
            ClusterProxyUpdateRegistrationHandler.class,
            CollectAdditionalHostnamesHandler.class,
            StopTelemetryHandler.class,
            DownscaleStackCollectResourcesHandler.class,
            DownscaleStackHandler.class,
            ServerRemoveHandler.class,
            StopFreeIpaReplicationHandler.class,
            RemoveReplicationAgreementsHandler.class,
            CertRevokeHandler.class,
            DnsRemoveHandler.class,
            UpdateDnsSoaRecordsHandler.class,
            RemoveHostsHandler.class,
            VerifyReplicationCleanupHandler.class,
            RemoveKeepAliveEntriesHandler.class,
            FillInMemoryStateStoreRestartAction.class
    })
    static class TestConfig {

    }
}
