package com.sequenceiq.cloudbreak.job;

import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus.AVAILABLE;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus.CLUSTER_MANAGER_NOT_RESPONDING;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus.CLUSTER_UPGRADE_IN_PROGRESS;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus.DELETED_ON_PROVIDER_SIDE;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus.DELETE_COMPLETED;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus.INVALID_CREDENTIAL;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus.NODE_FAILURE;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus.PROVIDER_NOT_RESPONDING;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus.START_FAILED;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus.STOPPED;
import static com.sequenceiq.cloudbreak.cloud.model.HostName.hostName;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_RECOVERED_NODES_REPORTED_CLUSTER_EVENT;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.STACK_SYNC_INSTANCE_DELETED_BY_PROVIDER_CBMETADATA;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.STALE_STATUS_NOTIFICATION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.mockito.stubbing.Answer;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceMetadataType;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus;
import com.sequenceiq.cloudbreak.auth.crn.RegionAwareInternalCrnGeneratorFactory;
import com.sequenceiq.cloudbreak.cloud.model.CloudInstance;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceStatus;
import com.sequenceiq.cloudbreak.cloud.model.HostName;
import com.sequenceiq.cloudbreak.cluster.api.ClusterApi;
import com.sequenceiq.cloudbreak.cluster.api.ClusterStatusService;
import com.sequenceiq.cloudbreak.cluster.status.ExtendedHostStatuses;
import com.sequenceiq.cloudbreak.cluster.util.ResourceAttributeUtil;
import com.sequenceiq.cloudbreak.cmtemplate.CmTemplateProcessor;
import com.sequenceiq.cloudbreak.cmtemplate.CmTemplateProcessorFactory;
import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.cloudbreak.common.service.TransactionService;
import com.sequenceiq.cloudbreak.common.type.HealthCheck;
import com.sequenceiq.cloudbreak.common.type.HealthCheckResult;
import com.sequenceiq.cloudbreak.common.type.HealthCheckType;
import com.sequenceiq.cloudbreak.converter.scheduler.StatusToPollGroupConverter;
import com.sequenceiq.cloudbreak.converter.spi.InstanceMetaDataToCloudInstanceConverter;
import com.sequenceiq.cloudbreak.core.flow2.service.ReactorFlowManager;
import com.sequenceiq.cloudbreak.domain.Blueprint;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.StackStatus;
import com.sequenceiq.cloudbreak.domain.stack.cluster.Cluster;
import com.sequenceiq.cloudbreak.domain.stack.cluster.host.HostGroup;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceGroup;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceMetaData;
import com.sequenceiq.cloudbreak.dto.InstanceGroupDto;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.event.ResourceEvent;
import com.sequenceiq.cloudbreak.message.CloudbreakMessagesService;
import com.sequenceiq.cloudbreak.metrics.MetricsClient;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.orchestrator.salt.SaltSyncService;
import com.sequenceiq.cloudbreak.quartz.statuschecker.service.StatusCheckerJobService;
import com.sequenceiq.cloudbreak.service.GatewayConfigService;
import com.sequenceiq.cloudbreak.service.StackUpdater;
import com.sequenceiq.cloudbreak.service.blueprint.BlueprintService;
import com.sequenceiq.cloudbreak.service.blueprint.BlueprintValidatorFactory;
import com.sequenceiq.cloudbreak.service.cluster.ClusterApiConnectors;
import com.sequenceiq.cloudbreak.service.cluster.ClusterService;
import com.sequenceiq.cloudbreak.service.cluster.flow.UpdateHostsValidator;
import com.sequenceiq.cloudbreak.service.environment.EnvironmentService;
import com.sequenceiq.cloudbreak.service.filesystem.FileSystemConfigService;
import com.sequenceiq.cloudbreak.service.hostgroup.HostGroupService;
import com.sequenceiq.cloudbreak.service.image.ImageService;
import com.sequenceiq.cloudbreak.service.metering.MeteringService;
import com.sequenceiq.cloudbreak.service.resource.ResourceService;
import com.sequenceiq.cloudbreak.service.stack.InstanceMetaDataService;
import com.sequenceiq.cloudbreak.service.stack.RuntimeVersionService;
import com.sequenceiq.cloudbreak.service.stack.ServiceStatusCheckerLogLocationDecorator;
import com.sequenceiq.cloudbreak.service.stack.StackDtoService;
import com.sequenceiq.cloudbreak.service.stack.StackInstanceStatusChecker;
import com.sequenceiq.cloudbreak.service.stack.StackService;
import com.sequenceiq.cloudbreak.service.stack.StackStopRestrictionService;
import com.sequenceiq.cloudbreak.service.stack.StackViewService;
import com.sequenceiq.cloudbreak.service.stack.flow.StackSyncService;
import com.sequenceiq.cloudbreak.service.telemetry.DynamicEntitlementRefreshService;
import com.sequenceiq.cloudbreak.structuredevent.event.CloudbreakEventService;
import com.sequenceiq.cloudbreak.util.StackUtil;
import com.sequenceiq.cloudbreak.util.UsageLoggingUtil;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;
import com.sequenceiq.common.api.type.InstanceGroupType;
import com.sequenceiq.flow.core.FlowLogService;
import com.sequenceiq.flow.domain.FlowLog;

@ExtendWith({SpringExtension.class, MockitoExtension.class})
// Boot 4 removed MockitoTestExecutionListener, which initialised bare @Mock fields and used lenient
// stubbing. Without it jobExecutionContext is null in setUp. LENIENT keeps the previous strictness.
@MockitoSettings(strictness = Strictness.LENIENT)
@SpringBootTest(classes = StackStatusIntegrationTest.TestAppContext.class)
class StackStatusCheckerJobScenarioTest {

    private static final Long STACK_ID = 123L;

    private static final Long CLUSTER_ID = 2L;

    private static final String STACK_CRN = "crn:stack";

    private static final String MASTER = "master";

    private static final String WORKER = "worker";

    private static final String COMPUTE = "compute";

    private static final Set<ResourceEvent> HEALTH_EVENTS = Set.of(CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT,
            CLUSTER_RECOVERED_NODES_REPORTED_CLUSTER_EVENT);

    private static final Set<InstanceStatus> NOT_AVAILABLE_INSTANCE_STATUSES = Set.of(InstanceStatus.TERMINATED, InstanceStatus.DELETED_ON_PROVIDER_SIDE,
            InstanceStatus.DELETED_BY_PROVIDER, InstanceStatus.ZOMBIE);

    @Inject
    private StackStatusCheckerJob underTest;

    // These were mocks on StackStatusIntegrationTest.TestAppContext. Framework 7 ignores bean
    // overrides on a @Configuration, so they moved onto that test class and this test - which
    // reuses only the config - has to declare its own (CB-35263).
    @MockitoBean
    private InstanceMetaDataToCloudInstanceConverter cloudInstanceConverter;

    @MockitoBean
    private FlowLogService flowLogService;

    @MockitoBean
    private TransactionService transactionService;

    @MockitoBean
    private CloudbreakEventService eventService;

    @MockitoBean
    private StatusCheckerJobService jobService;

    @MockitoBean
    private CloudbreakMessagesService messagesService;

    @MockitoBean
    private StackStatusCheckerConfig config;

    @MockitoBean
    private StackService stackService;

    @MockitoBean
    private StackDtoService stackDtoService;

    @MockitoBean
    private ClusterApiConnectors clusterApiConnectors;

    @MockitoBean
    private InstanceMetaDataService instanceMetaDataService;

    @MockitoBean
    private ClusterService clusterService;

    @MockitoBean
    private StackUpdater stackUpdater;

    @MockitoBean
    private HostGroupService hostGroupService;

    @MockitoBean
    private ReactorFlowManager flowManager;

    @MockitoBean
    private MetricsClient metricsClient;

    @MockitoBean
    private SaltSyncService saltSyncService;

    @MockitoBean
    private GatewayConfigService gatewayConfigService;

    @MockitoBean
    private StackViewService stackViewService;

    @MockitoBean
    private Clock clock;

    @MockitoBean
    private StackUtil stackUtil;

    @MockitoBean
    private CmTemplateProcessorFactory cmTemplateProcessorFactory;

    @MockitoBean
    private StackInstanceStatusChecker stackInstanceStatusChecker;

    @MockitoBean
    private RuntimeVersionService runtimeVersionService;

    @MockitoBean
    private EnvironmentService environmentClientService;

    @MockitoBean
    private ServiceStatusCheckerLogLocationDecorator serviceStatusCheckerLogLocationDecorator;

    @MockitoBean
    private DynamicEntitlementRefreshService dynamicEntitlementRefreshService;

    @MockitoBean
    private MeteringService meteringService;

    @MockitoBean
    private ImageService imageService;

    @MockitoBean
    private ResourceService resourceService;

    @MockitoBean
    private ResourceAttributeUtil resourceAttributeUtil;

    @MockitoBean
    private FileSystemConfigService fileSystemConfigService;

    @MockitoBean
    private UsageLoggingUtil usageLoggingUtil;

    @MockitoBean
    private StatusToPollGroupConverter statusToPollGroupConverter;

    @MockitoBean
    private UpdateHostsValidator updateHostsValidator;

    @MockitoBean
    private BlueprintService blueprintService;

    @MockitoBean
    private BlueprintValidatorFactory blueprintValidatorFactory;

    @MockitoBean
    private StackStopRestrictionService stackStopRestrictionService;

    @MockitoBean
    private RegionAwareInternalCrnGeneratorFactory regionAwareInternalCrnGeneratorFactory;

    @Mock
    private ClusterStatusService clusterStatusService;

    @Mock
    private JobExecutionContext jobExecutionContext;

    private DetailedStackStatus storedStackStatus;

    private Long storedStackStatusCreated;

    private final List<DetailedStackStatus> stackStatusChanges = new ArrayList<>();

    private final List<String> stackStatusReasons = new ArrayList<>();

    private final Map<String, InstanceDefinition> instanceDefinitions = new LinkedHashMap<>();

    private final Map<String, InstanceStatus> storedInstanceStatuses = new HashMap<>();

    private final Map<String, String> storedInstanceStatusReasons = new HashMap<>();

    private final Map<String, List<InstanceStatus>> instanceStatusChanges = new HashMap<>();

    private final Map<HostName, Set<HealthCheck>> hostHealth = new HashMap<>();

    private final Map<String, com.sequenceiq.cloudbreak.cloud.model.InstanceStatus> providerStatuses = new HashMap<>();

    private final List<Set<String>> providerQueries = new ArrayList<>();

    private final List<HealthEvent> healthEvents = new ArrayList<>();

    private boolean clusterManagerRunning;

    private FlowLog lastFinishedFlowLog;

    private int failingStackStatusWrites;

    private Runnable duringClusterManagerQuery = () -> {
    };

    private Runnable duringProviderQuery = () -> {
    };

    @BeforeEach
    void setUp() throws Exception {
        clusterManagerRunning = true;
        storedStackStatus = DetailedStackStatus.AVAILABLE;
        addInstance("i1", MASTER, InstanceGroupType.GATEWAY, InstanceMetadataType.GATEWAY_PRIMARY);
        addInstance("i2", WORKER, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        setUpStack();
        setUpJobContext();
        setUpClusterManager();
        setUpProvider();
        setUpInstanceStore();
        setUpStackStatusStore();
        setUpHealthEvents();
        setUpFlowLog();
        when(transactionService.required(any(Supplier.class))).thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(0)).get());
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void healthyAvailableStackIsNotUpdatedAndProviderIsNotAsked(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        healthy("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(), stackStatusChanges);
        assertEquals(List.of(), providerQueries);
        assertEquals(List.of(), healthEvents);
        assertClusterManagerCalls(1, 1);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void unhealthyRunningHostMovesStackToNodeFailure(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        healthy("i1");
        unhealthy("i2");
        runningOnProvider("i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(Set.of("i2")), providerQueries);
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
    }

    @Test
    void unhealthyHostTerminatedOnProviderMovesStackToNodeFailure() {
        healthy("i1");
        unhealthy("i2");
        terminatedOnProvider("i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY, InstanceStatus.DELETED_ON_PROVIDER_SIDE), instanceStatusChanges.get("i2"));
        assertEquals(List.of(failedHostsReported("i2"), failedHostsReported("i2")), healthEvents);
    }

    @Test
    void unhealthyHostTerminatedOnProviderMovesStackToNodeFailureWithSingleWrite() {
        setSingleWriteEnabled(true);
        healthy("i1");
        unhealthy("i2");
        terminatedOnProvider("i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.DELETED_ON_PROVIDER_SIDE), instanceStatusChanges.get("i2"));
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
    }

    @Test
    void allHostsStoppedWhileClusterManagerAnswersPassesThroughNodeFailure() {
        unhealthy("i1", "i2");
        stoppedOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE, STOPPED), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY, InstanceStatus.STOPPED), instanceStatusChanges.get("i1"));
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY, InstanceStatus.STOPPED), instanceStatusChanges.get("i2"));
        assertEquals(List.of(Set.of("i1", "i2")), providerQueries);
        assertEquals(List.of(failedHostsReported("i1", "i2")), healthEvents);
    }

    @Test
    void allHostsStoppedWhileClusterManagerAnswersMovesStackToStoppedWithSingleWrite() {
        setSingleWriteEnabled(true);
        unhealthy("i1", "i2");
        stoppedOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(STOPPED), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.STOPPED), instanceStatusChanges.get("i1"));
        assertEquals(List.of(InstanceStatus.STOPPED), instanceStatusChanges.get("i2"));
        assertEquals(List.of(Set.of("i1", "i2")), providerQueries);
        assertEquals(List.of(failedHostsReported("i1", "i2")), healthEvents);
    }

    @Test
    void allHostsTerminatedWhileClusterManagerAnswersPassesThroughNodeFailure() {
        unhealthy("i1", "i2");
        terminatedOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE, DELETED_ON_PROVIDER_SIDE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY, InstanceStatus.DELETED_ON_PROVIDER_SIDE), instanceStatusChanges.get("i1"));
        assertEquals(List.of(failedHostsReported("i1", "i2"), failedHostsReported("i1"), failedHostsReported("i2")), healthEvents);
    }

    @Test
    void allHostsTerminatedWhileClusterManagerAnswersMovesStackToDeletedOnProviderSideWithSingleWrite() {
        setSingleWriteEnabled(true);
        unhealthy("i1", "i2");
        terminatedOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(DELETED_ON_PROVIDER_SIDE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.DELETED_ON_PROVIDER_SIDE), instanceStatusChanges.get("i1"));
        assertEquals(List.of(failedHostsReported("i1"), failedHostsReported("i2")), healthEvents);
    }

    @Test
    void startFailedStackWithUnhealthyRunningHostEndsAvailable() {
        storedStackStatus = START_FAILED;
        healthy("i1");
        unhealthy("i2");
        runningOnProvider("i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE, AVAILABLE), stackStatusChanges);
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
    }

    @Test
    void startFailedStackWithUnhealthyRunningHostMovesStackToNodeFailureWithSingleWrite() {
        setSingleWriteEnabled(true);
        storedStackStatus = START_FAILED;
        healthy("i1");
        unhealthy("i2");
        runningOnProvider("i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
    }

    @Test
    void failureAfterNodeFailureFallsBackToClusterManagerNotResponding() {
        healthy("i1");
        unhealthy("i2");
        runningOnProvider("i1", "i2");
        when(hostGroupService.findHostGroupsInCluster(CLUSTER_ID)).thenThrow(new RuntimeException("database error"));

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE, CLUSTER_MANAGER_NOT_RESPONDING), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i1"));
        assertEquals(List.of(Set.of("i1", "i2")), providerQueries);
        assertEquals(List.of(), healthEvents);
    }

    @Test
    void failureWhileWritingAnInstanceStatusStillWritesTheOtherInstancesAndTheStackStatusWithSingleWrite() {
        setSingleWriteEnabled(true);
        addInstance("i3", WORKER, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        healthy("i1");
        unhealthy("i2", "i3");
        runningOnProvider("i1", "i2");
        terminatedOnProvider("i3");
        doThrow(new RuntimeException("database error")).when(instanceMetaDataService).updateInstanceStatus(any(), eq(InstanceStatus.SERVICES_UNHEALTHY), any());

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(), instanceStatusChanges.get("i1"));
        assertEquals(List.of(), instanceStatusChanges.get("i2"));
        assertEquals(List.of(InstanceStatus.DELETED_ON_PROVIDER_SIDE), instanceStatusChanges.get("i3"));
        assertEquals(List.of(Set.of("i2", "i3")), providerQueries);
        assertEquals(List.of(failedHostsReported("i3")), healthEvents);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void providerQueryFailureForTheUnhealthyHostsKeepsTheClusterManagerResult(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        addInstance("i3", COMPUTE, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        storeInitialInstanceStatus(InstanceStatus.STOPPED, "i3");
        healthy("i1");
        unhealthy("i2", "i3");
        when(stackInstanceStatusChecker.queryInstanceStatuses(any(StackDto.class), any())).thenAnswer(invocation -> {
            List<CloudInstance> cloudInstances = invocation.getArgument(1);
            if (!cloudInstances.isEmpty()) {
                throw new RuntimeException("environment service unavailable");
            }
            return List.of();
        });

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(), instanceStatusChanges.get("i3"));
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void clusterManagerDownAndAllHostsStoppedMovesStackToStopped(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        clusterManagerRunning = false;
        stoppedOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(STOPPED), stackStatusChanges);
        assertEquals(List.of(Set.of("i1", "i2")), providerQueries);
        assertClusterManagerCalls(1, 0);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void clusterManagerDownAndAllHostsRunningMovesStackToClusterManagerNotResponding(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        clusterManagerRunning = false;
        runningOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(CLUSTER_MANAGER_NOT_RESPONDING), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i1"));
        assertEquals(List.of(), instanceStatusChanges.get("i2"));
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void clusterManagerDownAndProviderUnknownMovesStackToProviderNotResponding(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        clusterManagerRunning = false;
        unknownOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(PROVIDER_NOT_RESPONDING), stackStatusChanges);
    }

    @Test
    void stoppedStackStartedOutsideCloudbreakPassesThroughClusterManagerNotResponding() {
        storedStackStatus = STOPPED;
        storeInitialInstanceStatus(InstanceStatus.STOPPED, "i1", "i2");
        healthy("i1", "i2");
        runningOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(CLUSTER_MANAGER_NOT_RESPONDING), stackStatusChanges);
        assertClusterManagerCalls(0, 0);
        assertEquals(List.of(), healthEvents);

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(CLUSTER_MANAGER_NOT_RESPONDING, AVAILABLE), stackStatusChanges);
        assertEquals(InstanceStatus.SERVICES_HEALTHY, storedInstanceStatuses.get("i1"));
        assertEquals(InstanceStatus.SERVICES_HEALTHY, storedInstanceStatuses.get("i2"));
        assertEquals(List.of(recoveredHostsReported("i1")), healthEvents);
    }

    @Test
    void stoppedStackStartedOutsideCloudbreakMovesStackToAvailableWithSingleWrite() {
        setSingleWriteEnabled(true);
        storedStackStatus = STOPPED;
        storeInitialInstanceStatus(InstanceStatus.STOPPED, "i1", "i2");
        healthy("i1", "i2");
        runningOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(AVAILABLE), stackStatusChanges);
        assertEquals(List.of(StackSyncService.SYNC_STATUS_REASON), stackStatusReasons);
        assertEquals(List.of(Set.of("i1", "i2")), providerQueries);
        assertClusterManagerCalls(1, 1);
        assertEquals(InstanceStatus.SERVICES_HEALTHY, storedInstanceStatuses.get("i1"));
        assertEquals(InstanceStatus.SERVICES_HEALTHY, storedInstanceStatuses.get("i2"));
        assertEquals(List.of(), healthEvents);
    }

    @Test
    void stoppedStackStartedOutsideCloudbreakWithClusterManagerDownMovesStackToClusterManagerNotRespondingWithSingleWrite() {
        setSingleWriteEnabled(true);
        clusterManagerRunning = false;
        storedStackStatus = STOPPED;
        storeInitialInstanceStatus(InstanceStatus.STOPPED, "i1", "i2");
        runningOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(CLUSTER_MANAGER_NOT_RESPONDING), stackStatusChanges);
        assertClusterManagerCalls(1, 0);
        assertEquals(List.of(), healthEvents);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void clusterManagerNotRespondingStackWithHealthyClusterMovesStackToAvailable(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        storedStackStatus = CLUSTER_MANAGER_NOT_RESPONDING;
        healthy("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(AVAILABLE), stackStatusChanges);
        assertEquals(List.of("Synced instance states with the cloud provider."), stackStatusReasons);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void nodeFailureStackWithHealthyClusterMovesStackToAvailable(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        storedStackStatus = NODE_FAILURE;
        healthy("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(AVAILABLE), stackStatusChanges);
        assertEquals(List.of(""), stackStatusReasons);
    }

    @Test
    void stoppedComputeHostPassesThroughNodeFailureForOneRun() {
        addInstance("i3", COMPUTE, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        healthy("i1", "i2");
        unhealthy("i3");
        stoppedOnProvider("i3");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY, InstanceStatus.STOPPED), instanceStatusChanges.get("i3"));
        assertEquals(List.of(failedHostsReported("i3")), healthEvents);

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE, AVAILABLE), stackStatusChanges);
        assertEquals(List.of(failedHostsReported("i3")), healthEvents);
    }

    @Test
    void stoppedComputeHostKeepsStackAvailableWithSingleWrite() {
        setSingleWriteEnabled(true);
        addInstance("i3", COMPUTE, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        healthy("i1", "i2");
        unhealthy("i3");
        stoppedOnProvider("i3");

        underTest.executeJob(jobExecutionContext);
        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.STOPPED), instanceStatusChanges.get("i3"));
        assertEquals(List.of(), healthEvents);
    }

    @Test
    void saltIsCheckedEvenWhenClusterManagerIsDown() {
        clusterManagerRunning = false;
        enableSaltCheck();
        runningOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        verify(saltSyncService, times(1)).checkSaltMinions(any());
    }

    @Test
    void saltIsNotCheckedWhenClusterManagerIsDownWithSingleWrite() {
        setSingleWriteEnabled(true);
        clusterManagerRunning = false;
        enableSaltCheck();
        runningOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        verify(saltSyncService, never()).checkSaltMinions(any());
    }

    @Test
    void saltIsCheckedWhenClusterManagerAnswersWithSingleWrite() {
        setSingleWriteEnabled(true);
        enableSaltCheck();
        healthy("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        verify(saltSyncService, times(1)).checkSaltMinions(any());
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void runningFlowSkipsTheWholeCheck(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        when(flowLogService.isOtherFlowRunning(STACK_ID)).thenReturn(true);
        unhealthy("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(), stackStatusChanges);
        assertEquals(List.of(), providerQueries);
        assertClusterManagerCalls(0, 0);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void providerNotRespondingForLongerThanTheStaleWindowMovesStackToInvalidCredential(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        storedStackStatus = PROVIDER_NOT_RESPONDING;
        storedStackStatusCreated = Instant.now().minus(Duration.ofDays(30).plusMinutes(1)).toEpochMilli();
        clusterManagerRunning = false;
        unknownOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(INVALID_CREDENTIAL), stackStatusChanges);
        verify(eventService).fireCloudbreakEvent(STACK_ID, "STALE", STALE_STATUS_NOTIFICATION);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void staleStackWithUnhealthyHostsReportsTheHostsBeforeTheStaleEvent(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        storedStackStatus = PROVIDER_NOT_RESPONDING;
        storedStackStatusCreated = Instant.now().minus(Duration.ofDays(31)).toEpochMilli();
        unhealthy("i1", "i2");
        unknownOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(INVALID_CREDENTIAL, stackStatusChanges.getLast());
        InOrder inOrder = inOrder(eventService);
        inOrder.verify(eventService).fireCloudbreakEvent(eq(STACK_ID), eq("RECOVERY"), eq(CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT), any());
        inOrder.verify(eventService).fireCloudbreakEvent(STACK_ID, "STALE", STALE_STATUS_NOTIFICATION);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void providerNotRespondingWithinTheStaleWindowIsNotUpdated(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        storedStackStatus = PROVIDER_NOT_RESPONDING;
        storedStackStatusCreated = Instant.now().minus(Duration.ofDays(30).minusMinutes(1)).toEpochMilli();
        clusterManagerRunning = false;
        unknownOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(), stackStatusChanges);
        verify(eventService, never()).fireCloudbreakEvent(STACK_ID, "STALE", STALE_STATUS_NOTIFICATION);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void clusterManagerNotRespondingStackWithProviderUnknownMovesStackToProviderNotResponding(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        storedStackStatus = CLUSTER_MANAGER_NOT_RESPONDING;
        clusterManagerRunning = false;
        unknownOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(PROVIDER_NOT_RESPONDING), stackStatusChanges);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void clusterManagerQuickCheckFailureFallsBackToTheProvider(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        when(clusterStatusService.isClusterManagerRunningQuickCheck()).thenThrow(new RuntimeException("connection refused"));
        runningOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(CLUSTER_MANAGER_NOT_RESPONDING), stackStatusChanges);
        assertEquals(List.of(Set.of("i1", "i2")), providerQueries);
        assertClusterManagerCalls(1, 0);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void hostStatusQueryFailureFallsBackToTheProvider(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        when(clusterStatusService.getExtendedHostStatuses(any())).thenThrow(new RuntimeException("read timed out"));
        runningOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(CLUSTER_MANAGER_NOT_RESPONDING), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i1"));
        assertEquals(List.of(Set.of("i1", "i2")), providerQueries);
        assertClusterManagerCalls(1, 1);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void hostNotReportedByClusterManagerMovesStackToNodeFailure(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        healthy("i1");
        runningOnProvider("i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(Set.of("i2")), providerQueries);
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void saltFailureOnHealthyHostMovesStackToNodeFailure(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        enableSaltCheck();
        when(config.isSaltCheckStatusChangeEnabled()).thenReturn(true);
        when(saltSyncService.checkSaltMinions(any())).thenReturn(Optional.of(Set.of("i2")));
        when(messagesService.getMessage(anyString())).thenReturn("Salt minion is not responding.");
        healthy("i1", "i2");
        runningOnProvider("i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(Set.of("i2")), providerQueries);
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void recoveredHostIsMarkedHealthyAndMovesStackToAvailable(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        storedStackStatus = NODE_FAILURE;
        storeInitialInstanceStatus(InstanceStatus.SERVICES_UNHEALTHY, "i2");
        healthy("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(AVAILABLE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_HEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(), providerQueries);
        assertEquals(List.of(recoveredHostsReported("i2")), healthEvents);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void startFailedStackWithHealthyClusterMovesStackToAvailable(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        storedStackStatus = START_FAILED;
        healthy("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(AVAILABLE), stackStatusChanges);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void stoppedStackStillStoppedOnProviderIsNotUpdatedAndClusterManagerIsNotAsked(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        storedStackStatus = STOPPED;
        storeInitialInstanceStatus(InstanceStatus.STOPPED, "i1", "i2");
        stoppedOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(), stackStatusChanges);
        assertEquals(List.of(Set.of("i1", "i2")), providerQueries);
        assertClusterManagerCalls(0, 0);
    }

    @Test
    void stoppedComputeHostWithUnhealthyWorkerMovesStackToNodeFailure() {
        addInstance("i3", COMPUTE, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        healthy("i1");
        unhealthy("i2", "i3");
        runningOnProvider("i2");
        stoppedOnProvider("i3");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(failedHostsReported("i2", "i3")), healthEvents);
    }

    @Test
    void stoppedComputeHostWithUnhealthyWorkerMovesStackToNodeFailureWithSingleWrite() {
        setSingleWriteEnabled(true);
        addInstance("i3", COMPUTE, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        healthy("i1");
        unhealthy("i2", "i3");
        runningOnProvider("i2");
        stoppedOnProvider("i3");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void healthyClusterKeepsTheDetailedStatusOfAnAvailableStack(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        storedStackStatus = DetailedStackStatus.CLUSTER_UPGRADE_VALIDATION_FAILED;
        healthy("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(), stackStatusChanges);
        assertEquals(List.of(), healthEvents);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void failedHostReportedHealthyIsReportedRecovered(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        storeInitialInstanceStatus(InstanceStatus.FAILED, "i2");
        healthy("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_HEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(recoveredHostsReported("i2")), healthEvents);
    }

    @Test
    void unhealthyWorkerStoppedOnProviderIsReportedAndMovesStackToNodeFailure() {
        healthy("i1");
        unhealthy("i2");
        stoppedOnProvider("i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY, InstanceStatus.STOPPED), instanceStatusChanges.get("i2"));
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
    }

    @Test
    void unhealthyWorkerStoppedOnProviderIsReportedAndMovesStackToNodeFailureWithSingleWrite() {
        setSingleWriteEnabled(true);
        healthy("i1");
        unhealthy("i2");
        stoppedOnProvider("i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.STOPPED), instanceStatusChanges.get("i2"));
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
    }

    @Test
    void stoppedComputeHostKeepsTheDownscaleByStopFailedStatusWithSingleWrite() {
        setSingleWriteEnabled(true);
        storedStackStatus = DetailedStackStatus.DOWNSCALE_BY_STOP_FAILED;
        addInstance("i3", COMPUTE, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        storeInitialInstanceStatus(InstanceStatus.STOPPED, "i3");
        healthy("i1", "i2");
        unhealthy("i3");
        stoppedOnProvider("i3");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(), stackStatusChanges);
        assertEquals(List.of(), healthEvents);
    }

    @Test
    void unhealthyHostWhileExternalDatabaseStartIsInProgressIsReportedAndEndsAvailable() {
        storedStackStatus = DetailedStackStatus.EXTERNAL_DATABASE_START_IN_PROGRESS;
        healthy("i1");
        unhealthy("i2");
        runningOnProvider("i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE, AVAILABLE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
    }

    @Test
    void unhealthyHostWhileExternalDatabaseStartIsInProgressIsReportedAndMovesStackToNodeFailureWithSingleWrite() {
        setSingleWriteEnabled(true);
        storedStackStatus = DetailedStackStatus.EXTERNAL_DATABASE_START_IN_PROGRESS;
        healthy("i1");
        unhealthy("i2");
        runningOnProvider("i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void deletedOnProviderSideStackSwitchesToTheLongSyncJob(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        storedStackStatus = DELETED_ON_PROVIDER_SIDE;

        underTest.executeJob(jobExecutionContext);

        verify(jobService).unschedule(STACK_ID.toString());
        verify(jobService).scheduleLongIntervalCheck(STACK_ID, StackJobAdapter.class);
        assertEquals(List.of(), stackStatusChanges);
        assertClusterManagerCalls(0, 0);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void deletedOnProviderSideStackRunningAgainMovesToAvailableAndBackToTheShortSyncJobOnTheNextRun(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        storedStackStatus = DELETED_ON_PROVIDER_SIDE;
        when(jobService.isLongSyncJob(jobExecutionContext)).thenReturn(true);
        healthy("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(AVAILABLE), stackStatusChanges);
        verify(jobService, never()).schedule(STACK_ID, StackJobAdapter.class);

        underTest.executeJob(jobExecutionContext);

        verify(jobService).schedule(STACK_ID, StackJobAdapter.class);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void flowStartedDuringTheCheckSkipsTheStatusWrites(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        when(flowLogService.isOtherFlowRunning(STACK_ID)).thenReturn(false, true);
        healthy("i1");
        unhealthy("i2");
        runningOnProvider("i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(), stackStatusChanges);
        assertEquals(List.of(), instanceStatusChanges.get("i2"));
        assertEquals(List.of(), healthEvents);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void flowFinishedWithinTheSkipWindowSkipsTheWholeCheck(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        finishFlow(Instant.now());
        unhealthy("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(), stackStatusChanges);
        assertClusterManagerCalls(0, 0);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void inProgressStackIsNotChecked(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        storedStackStatus = CLUSTER_UPGRADE_IN_PROGRESS;
        unhealthy("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(), stackStatusChanges);
        assertEquals(List.of(), providerQueries);
        assertClusterManagerCalls(0, 0);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void deletedStackUnschedulesTheJob(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        storedStackStatus = DELETE_COMPLETED;

        underTest.executeJob(jobExecutionContext);

        verify(jobService).unschedule(STACK_ID.toString());
        assertEquals(List.of(), stackStatusChanges);
        assertClusterManagerCalls(0, 0);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void hostsFailedOnProviderAreMarkedDeletedWithoutChangingTheStackStatus(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        clusterManagerRunning = false;
        setProviderStatus(com.sequenceiq.cloudbreak.cloud.model.InstanceStatus.FAILED, "i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.DELETED_ON_PROVIDER_SIDE), instanceStatusChanges.get("i1"));
        assertEquals(List.of(InstanceStatus.DELETED_ON_PROVIDER_SIDE), instanceStatusChanges.get("i2"));
        assertEquals(List.of(failedHostsReported("i1"), failedHostsReported("i2")), healthEvents);
    }

    @Test
    void unhealthyHostDeletedByProviderIsMarkedDeletedByProviderAndMovesStackToNodeFailureWithSingleWrite() {
        setSingleWriteEnabled(true);
        healthy("i1");
        unhealthy("i2");
        setProviderStatus(com.sequenceiq.cloudbreak.cloud.model.InstanceStatus.TERMINATED_BY_PROVIDER, "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.DELETED_BY_PROVIDER), instanceStatusChanges.get("i2"));
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
        verify(eventService).fireCloudbreakEvent(STACK_ID, DELETED_ON_PROVIDER_SIDE.getStatus().name(), STACK_SYNC_INSTANCE_DELETED_BY_PROVIDER_CBMETADATA,
                List.of("i2 (i2)"));
    }

    @Test
    void zombieHostNotReportedByClusterManagerIsMarkedHealthy() {
        storeInitialInstanceStatus(InstanceStatus.ZOMBIE, "i2");
        healthy("i1");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_HEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(), healthEvents);
    }

    @Test
    void zombieHostIsNotChangedWithSingleWrite() {
        setSingleWriteEnabled(true);
        storeInitialInstanceStatus(InstanceStatus.ZOMBIE, "i2");
        healthy("i1");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(), stackStatusChanges);
        assertEquals(List.of(), instanceStatusChanges.get("i2"));
        assertEquals(List.of(), healthEvents);
    }

    @Test
    void unhealthyStoppedComputeHostRunningOnProviderIsMarkedHealthyAndReportedOnTheNextRun() {
        addInstance("i3", COMPUTE, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        storeInitialInstanceStatus(InstanceStatus.STOPPED, "i3");
        healthy("i1", "i2");
        unhealthy("i3");
        runningOnProvider("i3");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_HEALTHY), instanceStatusChanges.get("i3"));
        assertEquals(List.of(), healthEvents);

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_HEALTHY, InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i3"));
        assertEquals(List.of(failedHostsReported("i3")), healthEvents);
    }

    @Test
    void unhealthyStoppedComputeHostRunningOnProviderIsReportedAndMovesStackToNodeFailureWithSingleWrite() {
        setSingleWriteEnabled(true);
        addInstance("i3", COMPUTE, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        storeInitialInstanceStatus(InstanceStatus.STOPPED, "i3");
        healthy("i1", "i2");
        unhealthy("i3");
        runningOnProvider("i3");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i3"));
        assertEquals(List.of(failedHostsReported("i3")), healthEvents);
    }

    @Test
    void primaryGatewayStartedOutsideCloudbreakWithClusterManagerDownIsMarkedHealthyThenUnhealthy() {
        clusterManagerRunning = false;
        storedStackStatus = STOPPED;
        storeInitialInstanceStatus(InstanceStatus.STOPPED, "i1", "i2");
        runningOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(CLUSTER_MANAGER_NOT_RESPONDING), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_HEALTHY, InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i1"));
        assertEquals(List.of(InstanceStatus.SERVICES_HEALTHY), instanceStatusChanges.get("i2"));
    }

    @Test
    void primaryGatewayStartedOutsideCloudbreakWithClusterManagerDownIsMarkedUnhealthyOnceWithSingleWrite() {
        setSingleWriteEnabled(true);
        clusterManagerRunning = false;
        storedStackStatus = STOPPED;
        storeInitialInstanceStatus(InstanceStatus.STOPPED, "i1", "i2");
        runningOnProvider("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(CLUSTER_MANAGER_NOT_RESPONDING), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i1"));
        assertEquals(List.of(InstanceStatus.SERVICES_HEALTHY), instanceStatusChanges.get("i2"));
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void runningInstancesScheduleTheMeteringSync(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        healthy("i1", "i2");

        underTest.executeJob(jobExecutionContext);

        verify(meteringService).scheduleSyncIfNotScheduled(STACK_ID);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void flowFinishedBeforeTheCheckStartedDoesNotBlockTheStatusWrites(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        finishFlow(Instant.now().minus(Duration.ofMinutes(3)));
        healthy("i1");
        unhealthy("i2");
        runningOnProvider("i2");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
    }

    @Test
    void hostRemovedByADownscaleWhileClusterManagerIsAskedMovesStackToNodeFailure() {
        addInstance("i3", WORKER, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        healthy("i1", "i2");
        unhealthy("i3");
        terminatedOnProvider("i3");
        duringClusterManagerQuery = flowFinishing(() -> storeInitialInstanceStatus(InstanceStatus.TERMINATED, "i3"));

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(), instanceStatusChanges.get("i3"));
        assertEquals(List.of(failedHostsReported("i3")), healthEvents);
    }

    @Test
    void hostRemovedByADownscaleWhileClusterManagerIsAskedWritesNothingWithSingleWrite() {
        setSingleWriteEnabled(true);
        addInstance("i3", WORKER, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        healthy("i1", "i2");
        unhealthy("i3");
        terminatedOnProvider("i3");
        duringClusterManagerQuery = flowFinishing(() -> storeInitialInstanceStatus(InstanceStatus.TERMINATED, "i3"));

        underTest.executeJob(jobExecutionContext);

        assertNothingWritten();
    }

    @Test
    void hostAddedByAnUpscaleWhileTheProviderIsAskedIsLeftAlone() {
        clusterManagerRunning = false;
        runningOnProvider("i1", "i2", "i3");
        duringProviderQuery = flowFinishing(() -> addInstance("i3", WORKER, InstanceGroupType.CORE, InstanceMetadataType.CORE));

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(CLUSTER_MANAGER_NOT_RESPONDING), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i1"));
        assertEquals(List.of(), instanceStatusChanges.get("i3"));
    }

    @Test
    void hostAddedByAnUpscaleWhileTheProviderIsAskedWritesNothingWithSingleWrite() {
        setSingleWriteEnabled(true);
        clusterManagerRunning = false;
        runningOnProvider("i1", "i2", "i3");
        duringProviderQuery = flowFinishing(() -> addInstance("i3", WORKER, InstanceGroupType.CORE, InstanceMetadataType.CORE));

        underTest.executeJob(jobExecutionContext);

        assertNothingWritten();
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void hostNotSeenByTheProviderQueryIsLeftAlone(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        clusterManagerRunning = false;
        runningOnProvider("i1", "i2", "i3");
        duringProviderQuery = () -> addInstance("i3", WORKER, InstanceGroupType.CORE, InstanceMetadataType.CORE);

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(CLUSTER_MANAGER_NOT_RESPONDING), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i1"));
        assertEquals(List.of(), instanceStatusChanges.get("i3"));
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void hostNotSeenByTheClusterManagerQueryIsLeftAlone(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        healthy("i1", "i2");
        duringClusterManagerQuery = () -> {
            addInstance("i3", WORKER, InstanceGroupType.CORE, InstanceMetadataType.CORE);
            storeInitialInstanceStatus(InstanceStatus.REQUESTED, "i3");
        };

        underTest.executeJob(jobExecutionContext);

        assertNoStatusWritten();
    }

    @Test
    void hostStoppedWhileTheProviderIsAskedIsReportedBeforeTheProviderAnswers() {
        healthy("i1");
        unhealthy("i2");
        runningOnProvider("i2");
        duringProviderQuery = flowFinishing(() -> storeInitialInstanceStatus(InstanceStatus.STOPPED, "i2"));

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
    }

    @Test
    void hostStoppedWhileTheProviderIsAskedWritesNothingWithSingleWrite() {
        setSingleWriteEnabled(true);
        healthy("i1");
        unhealthy("i2");
        runningOnProvider("i2");
        duringProviderQuery = flowFinishing(() -> storeInitialInstanceStatus(InstanceStatus.STOPPED, "i2"));

        underTest.executeJob(jobExecutionContext);

        assertNothingWritten();
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void stoppedComputeHostStartedWhileTheProviderIsAskedIsNotMarkedStopped(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        addInstance("i3", COMPUTE, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        storeInitialInstanceStatus(InstanceStatus.STOPPED, "i3");
        healthy("i1", "i2");
        unhealthy("i3");
        stoppedOnProvider("i3");
        duringProviderQuery = flowFinishing(() -> storeInitialInstanceStatus(InstanceStatus.SERVICES_RUNNING, "i3"));

        underTest.executeJob(jobExecutionContext);

        assertNoStatusWritten();
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void stackStoppedWhileClusterManagerIsAskedIsNotMarkedHealthy(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        healthy("i1", "i2");
        duringClusterManagerQuery = flowFinishing(() -> {
            storedStackStatus = STOPPED;
            storeInitialInstanceStatus(InstanceStatus.STOPPED, "i1", "i2");
        });

        underTest.executeJob(jobExecutionContext);

        assertNoStatusWritten();
    }

    @Test
    void stackStatusWriteFailureWritesNothingElseAndTheNextRunWritesEverythingWithSingleWrite() {
        setSingleWriteEnabled(true);
        healthy("i1");
        unhealthy("i2");
        runningOnProvider("i2");
        failingStackStatusWrites = 1;

        underTest.executeJob(jobExecutionContext);

        assertNoStatusWritten();

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
    }

    @Test
    void certificateStateUpdateFailureStillWritesTheStatusesAndSchedulesTheMeteringWithSingleWrite() {
        setSingleWriteEnabled(true);
        healthy("i1");
        unhealthy("i2");
        runningOnProvider("i2");
        doThrow(new RuntimeException("database error")).when(clusterService).updateClusterCertExpirationState(any(), anyBoolean(), any());

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
        verify(meteringService).scheduleSyncIfNotScheduled(STACK_ID);
        verify(metricsClient).processStackStatus(eq(STACK_CRN), any(), any(), any(), any());
    }

    @Test
    void flowLogPurgedWhileTheStatusIsCheckedSkipsTheWritesOnceWithSingleWrite() {
        setSingleWriteEnabled(true);
        finishFlow(Instant.now().minus(Duration.ofHours(2)));
        healthy("i1");
        unhealthy("i2");
        runningOnProvider("i2");
        duringClusterManagerQuery = () -> lastFinishedFlowLog = null;

        underTest.executeJob(jobExecutionContext);

        assertNothingWritten();

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(failedHostsReported("i2")), healthEvents);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void onlyStoppedComputeHostUnhealthyMovesAClusterManagerNotRespondingStackToAvailableWithoutReason(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        storedStackStatus = CLUSTER_MANAGER_NOT_RESPONDING;
        addInstance("i3", COMPUTE, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        storeInitialInstanceStatus(InstanceStatus.STOPPED, "i3");
        healthy("i1", "i2");
        unhealthy("i3");
        stoppedOnProvider("i3");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(AVAILABLE), stackStatusChanges);
        assertEquals(List.of(""), stackStatusReasons);
        assertEquals(List.of(), healthEvents);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void failedNodesEventAlsoListsTheUnhealthyHostsThatAreNotChanged(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        addInstance("i3", WORKER, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        storeInitialInstanceStatus(InstanceStatus.DECOMMISSION_FAILED, "i3");
        healthy("i1");
        unhealthy("i2", "i3");
        runningOnProvider("i2", "i3");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(), instanceStatusChanges.get("i3"));
        assertEquals(List.of(failedHostsReported("i2", "i3")), healthEvents);
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void unhealthyHostsThatAreNotChangedDoNotFireTheFailedNodesEventAlone(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        addInstance("i3", WORKER, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        storeInitialInstanceStatus(InstanceStatus.DECOMMISSION_FAILED, "i3");
        healthy("i1", "i2");
        unhealthy("i3");
        runningOnProvider("i3");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(), instanceStatusChanges.get("i3"));
        assertEquals(List.of(), healthEvents);
    }

    @Test
    void failedNodesEventDoesNotListHostsDeletedOnTheProviderOrStoppedComputeHostsWithSingleWrite() {
        setSingleWriteEnabled(true);
        addInstance("i3", COMPUTE, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        addInstance("i4", WORKER, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        addInstance("i5", WORKER, InstanceGroupType.CORE, InstanceMetadataType.CORE);
        storeInitialInstanceStatus(InstanceStatus.DECOMMISSION_FAILED, "i4", "i5");
        healthy("i1");
        unhealthy("i2", "i3", "i4", "i5");
        runningOnProvider("i2", "i5");
        stoppedOnProvider("i3");
        terminatedOnProvider("i4");

        underTest.executeJob(jobExecutionContext);

        assertEquals(List.of(NODE_FAILURE), stackStatusChanges);
        assertEquals(List.of(InstanceStatus.SERVICES_UNHEALTHY), instanceStatusChanges.get("i2"));
        assertEquals(List.of(InstanceStatus.STOPPED), instanceStatusChanges.get("i3"));
        assertEquals(List.of(InstanceStatus.DELETED_ON_PROVIDER_SIDE), instanceStatusChanges.get("i4"));
        assertEquals(List.of(), instanceStatusChanges.get("i5"));
        assertEquals(List.of(failedHostsReported("i4"), failedHostsReported("i2", "i5")), healthEvents);
    }

    @Test
    void computeHostGroupLookupFailureWritesNothingWithSingleWrite() {
        setSingleWriteEnabled(true);
        healthy("i1");
        unhealthy("i2");
        runningOnProvider("i2");
        when(cmTemplateProcessorFactory.get(anyString())).thenThrow(new RuntimeException("invalid blueprint"));

        underTest.executeJob(jobExecutionContext);

        assertNothingWritten();
    }

    @ParameterizedTest(name = "singleWriteEnabled={0}")
    @ValueSource(booleans = {false, true})
    void providerFailureWhileClusterManagerIsDownWritesNothing(boolean singleWriteEnabled) {
        setSingleWriteEnabled(singleWriteEnabled);
        clusterManagerRunning = false;
        when(stackInstanceStatusChecker.queryInstanceStatuses(any(StackDto.class), any())).thenThrow(new RuntimeException("environment service unavailable"));

        underTest.executeJob(jobExecutionContext);

        assertNoStatusWritten();
    }

    static Stream<Arguments> settledStates() {
        return Stream.of(
                scenario("unhealthy running host", test -> {
                    test.healthy("i1");
                    test.unhealthy("i2");
                    test.runningOnProvider("i2");
                }),
                scenario("unhealthy host stopped on the provider", test -> {
                    test.healthy("i1");
                    test.unhealthy("i2");
                    test.stoppedOnProvider("i2");
                }),
                scenario("all hosts stopped while Cloudera Manager answers", test -> {
                    test.unhealthy("i1", "i2");
                    test.stoppedOnProvider("i1", "i2");
                }),
                scenario("all hosts terminated while Cloudera Manager answers", test -> {
                    test.unhealthy("i1", "i2");
                    test.terminatedOnProvider("i1", "i2");
                }),
                scenario("host deleted by the provider", test -> {
                    test.healthy("i1");
                    test.unhealthy("i2");
                    test.setProviderStatus(com.sequenceiq.cloudbreak.cloud.model.InstanceStatus.TERMINATED_BY_PROVIDER, "i2");
                }),
                scenario("hosts failed on the provider", test -> {
                    test.clusterManagerRunning = false;
                    test.setProviderStatus(com.sequenceiq.cloudbreak.cloud.model.InstanceStatus.FAILED, "i1", "i2");
                }),
                scenario("Cloudera Manager down while the hosts run", test -> {
                    test.clusterManagerRunning = false;
                    test.runningOnProvider("i1", "i2");
                }),
                scenario("provider not responding", test -> {
                    test.clusterManagerRunning = false;
                    test.unknownOnProvider("i1", "i2");
                }),
                scenario("provider not responding for longer than the stale window", test -> {
                    test.storedStackStatus = PROVIDER_NOT_RESPONDING;
                    test.storedStackStatusCreated = Instant.now().minus(Duration.ofDays(31)).toEpochMilli();
                    test.clusterManagerRunning = false;
                    test.unknownOnProvider("i1", "i2");
                }),
                scenario("stopped stack started outside Cloudbreak", test -> {
                    test.storedStackStatus = STOPPED;
                    test.storeInitialInstanceStatus(InstanceStatus.STOPPED, "i1", "i2");
                    test.runningOnProvider("i1", "i2");
                    test.healthy("i1", "i2");
                }),
                scenario("stopped stack started outside Cloudbreak while Cloudera Manager is down", test -> {
                    test.clusterManagerRunning = false;
                    test.storedStackStatus = STOPPED;
                    test.storeInitialInstanceStatus(InstanceStatus.STOPPED, "i1", "i2");
                    test.runningOnProvider("i1", "i2");
                }),
                scenario("recovered host", test -> {
                    test.storedStackStatus = NODE_FAILURE;
                    test.storeInitialInstanceStatus(InstanceStatus.SERVICES_UNHEALTHY, "i2");
                    test.healthy("i1", "i2");
                }),
                scenario("zombie host", test -> {
                    test.storeInitialInstanceStatus(InstanceStatus.ZOMBIE, "i2");
                    test.healthy("i1");
                }),
                scenario("unhealthy stopped compute host", test -> {
                    test.addInstance("i3", COMPUTE, InstanceGroupType.CORE, InstanceMetadataType.CORE);
                    test.storeInitialInstanceStatus(InstanceStatus.STOPPED, "i3");
                    test.healthy("i1", "i2");
                    test.unhealthy("i3");
                    test.stoppedOnProvider("i3");
                }),
                scenario("unhealthy stopped compute host running again", test -> {
                    test.addInstance("i3", COMPUTE, InstanceGroupType.CORE, InstanceMetadataType.CORE);
                    test.storeInitialInstanceStatus(InstanceStatus.STOPPED, "i3");
                    test.healthy("i1", "i2");
                    test.unhealthy("i3");
                    test.runningOnProvider("i3");
                })
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("settledStates")
    void secondRunWithTheSameStateWritesNothingWithSingleWrite(String description, Scenario scenario) {
        setSingleWriteEnabled(true);
        scenario.setUp(this);
        underTest.executeJob(jobExecutionContext);
        clearInvocations(stackUpdater, instanceMetaDataService, eventService);

        underTest.executeJob(jobExecutionContext);

        verify(stackUpdater, never()).updateStackStatus(anyLong(), any(DetailedStackStatus.class), any());
        verify(instanceMetaDataService, never()).updateInstanceStatus(any(), any(), any());
        verify(eventService, never()).fireCloudbreakEvent(anyLong(), anyString(), any(ResourceEvent.class));
        verify(eventService, never()).fireCloudbreakEvent(anyLong(), anyString(), any(ResourceEvent.class), any());
    }

    private void setUpStack() {
        underTest.setLocalId(STACK_ID.toString());
        CmTemplateProcessor cmTemplateProcessor = mock(CmTemplateProcessor.class);
        when(cmTemplateProcessorFactory.get(anyString())).thenReturn(cmTemplateProcessor);
        lenient().when(cmTemplateProcessor.getComputeHostGroups(any())).thenReturn(Set.of(COMPUTE));
        when(stackDtoService.getById(STACK_ID)).thenAnswer(invocation -> loadStackDto());
        when(stackService.findByCrn(STACK_CRN)).thenAnswer(invocation -> loadStack());
    }

    private StackDto loadStackDto() {
        Stack stack = loadStack();
        Blueprint blueprint = new Blueprint();
        blueprint.setBlueprintText("{}");
        Map<String, InstanceGroupDto> instanceGroups = new HashMap<>();
        loadInstances(instance -> !instance.isTerminated()).stream()
                .collect(Collectors.groupingBy(InstanceMetadataView::getInstanceGroupName))
                .forEach((groupName, instances) -> instanceGroups.put(groupName,
                        new InstanceGroupDto(instanceGroup(groupName, instances.getFirst().getInstanceGroupType()), instances)));
        return new StackDto(stack, stack.getCluster(), null, null, null, null, instanceGroups, null, blueprint, null, null, null, null, null, null, null,
                null, null, null);
    }

    private Stack loadStack() {
        Stack stack = new Stack();
        stack.setId(STACK_ID);
        stack.setResourceCrn(STACK_CRN);
        stack.setStackStatus(new StackStatus(stack, storedStackStatus.getStatus(), "", storedStackStatus, storedStackStatusCreated));
        Cluster cluster = new Cluster();
        cluster.setId(CLUSTER_ID);
        cluster.setStack(stack);
        stack.setCluster(cluster);
        return stack;
    }

    private void setUpJobContext() {
        when(jobExecutionContext.getMergedJobDataMap()).thenReturn(new JobDataMap());
        when(serviceStatusCheckerLogLocationDecorator.decorate(any(), any(), any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(flowLogService.isOtherFlowRunning(anyLong())).thenReturn(false);
    }

    private void setUpClusterManager() {
        ClusterApi clusterApi = mock(ClusterApi.class);
        when(clusterApi.clusterStatusService()).thenReturn(clusterStatusService);
        when(clusterApiConnectors.getConnector(any(StackDto.class))).thenReturn(clusterApi);
        when(clusterStatusService.isClusterManagerRunningQuickCheck()).thenAnswer(invocation -> clusterManagerRunning);
        when(clusterStatusService.getExtendedHostStatuses(any())).thenAnswer(invocation -> {
            ExtendedHostStatuses extendedHostStatuses = new ExtendedHostStatuses(Map.copyOf(hostHealth));
            duringClusterManagerQuery = runAndClear(duringClusterManagerQuery);
            return extendedHostStatuses;
        });
    }

    private void setUpProvider() {
        when(cloudInstanceConverter.convert(org.mockito.ArgumentMatchers.<Collection<InstanceMetadataView>>any(), any())).thenAnswer(invocation -> {
            Collection<InstanceMetadataView> instances = invocation.getArgument(0);
            return instances.stream()
                    .map(instance -> new CloudInstance(instance.getInstanceId(), null, null, "subnet-1", "az1"))
                    .collect(Collectors.toList());
        });
        when(stackInstanceStatusChecker.queryInstanceStatuses(any(StackDto.class), any())).thenAnswer(invocation -> {
            List<CloudInstance> cloudInstances = invocation.getArgument(1);
            List<CloudVmInstanceStatus> instanceStatuses = cloudInstances.stream()
                    .filter(cloudInstance -> providerStatuses.containsKey(cloudInstance.getInstanceId()))
                    .map(cloudInstance -> new CloudVmInstanceStatus(cloudInstance, providerStatuses.get(cloudInstance.getInstanceId())))
                    .collect(Collectors.toList());
            if (!cloudInstances.isEmpty()) {
                providerQueries.add(cloudInstances.stream().map(CloudInstance::getInstanceId).collect(Collectors.toSet()));
                duringProviderQuery = runAndClear(duringProviderQuery);
            }
            return instanceStatuses;
        });
    }

    private void setUpInstanceStore() {
        when(instanceMetaDataService.getAllNotTerminatedInstanceMetadataViewsByStackId(STACK_ID))
                .thenAnswer(invocation -> loadInstances(instance -> !instance.isTerminated()));
        when(instanceMetaDataService.getAllAvailableInstanceMetadataViewsByStackId(STACK_ID))
                .thenAnswer(invocation -> loadInstances(instance -> !NOT_AVAILABLE_INSTANCE_STATUSES.contains(instance.getInstanceStatus())));
        when(instanceMetaDataService.getAllInstanceMetadataByStackId(STACK_ID))
                .thenAnswer(invocation -> Set.copyOf(loadInstances(instance -> true)));
        when(instanceMetaDataService.findNotTerminatedAndNotZombieForStack(STACK_ID))
                .thenAnswer(invocation -> Set.copyOf(loadInstances(instance -> !NOT_AVAILABLE_INSTANCE_STATUSES.contains(instance.getInstanceStatus()))));
        Answer<Void> instanceStatusUpdate = invocation -> {
            InstanceMetadataView instance = invocation.getArgument(0);
            if (storedInstanceStatuses.get(instance.getInstanceId()) != InstanceStatus.TERMINATED) {
                storeInstanceStatus(instance.getInstanceId(), invocation.getArgument(1));
                storedInstanceStatusReasons.put(instance.getInstanceId(), invocation.getArguments().length > 2 ? invocation.getArgument(2) : null);
            }
            return null;
        };
        lenient().doAnswer(instanceStatusUpdate).when(instanceMetaDataService).updateInstanceStatus(any(), any());
        lenient().doAnswer(instanceStatusUpdate).when(instanceMetaDataService).updateInstanceStatus(any(), any(), any());
        when(instanceMetaDataService.saveAll(any())).thenAnswer(invocation -> {
            Iterable<InstanceMetaData> instances = invocation.getArgument(0);
            instances.forEach(instance -> storeInstanceStatus(instance.getInstanceId(), instance.getInstanceStatus()));
            return instances;
        });
        when(hostGroupService.findHostGroupsInCluster(CLUSTER_ID)).thenAnswer(invocation -> instanceDefinitions.values().stream()
                .map(InstanceDefinition::groupName)
                .distinct()
                .map(this::hostGroup)
                .collect(Collectors.toSet()));
    }

    private void setUpStackStatusStore() {
        Answer<Object> stackStatusUpdate = invocation -> {
            if (failingStackStatusWrites > 0) {
                failingStackStatusWrites--;
                throw new RuntimeException("database error");
            }
            storeStackStatus(invocation.getArgument(1), invocation.getArguments().length > 2 ? invocation.getArgument(2) : "");
            return null;
        };
        lenient().when(clusterService.updateClusterStatusByStackId(eq(STACK_ID), any(DetailedStackStatus.class))).thenAnswer(stackStatusUpdate);
        lenient().when(clusterService.updateClusterStatusByStackId(eq(STACK_ID), any(DetailedStackStatus.class), any())).thenAnswer(stackStatusUpdate);
        lenient().when(stackUpdater.updateStackStatus(eq(STACK_ID), any(DetailedStackStatus.class))).thenAnswer(stackStatusUpdate);
        lenient().when(stackUpdater.updateStackStatus(eq(STACK_ID), any(DetailedStackStatus.class), any())).thenAnswer(stackStatusUpdate);
    }

    private void setUpHealthEvents() {
        doAnswer(invocation -> {
            ResourceEvent resourceEvent = invocation.getArgument(2);
            if (HEALTH_EVENTS.contains(resourceEvent)) {
                Collection<String> messageArguments = invocation.getArgument(3);
                healthEvents.add(new HealthEvent(resourceEvent, reportedHosts(messageArguments)));
            }
            return null;
        }).when(eventService).fireCloudbreakEvent(eq(STACK_ID), anyString(), any(ResourceEvent.class), any());
    }

    private void setUpFlowLog() {
        when(flowLogService.getLastFlowLogWithEndTime(STACK_ID)).thenAnswer(invocation -> Optional.ofNullable(lastFinishedFlowLog));
        when(config.getSkipWindow()).thenReturn(2);
        when(clock.nowMinus(any())).thenAnswer(invocation -> Instant.now().minus(invocation.<Duration>getArgument(0)));
    }

    private void finishFlow(Instant endTime) {
        FlowLog flowLog = new FlowLog();
        flowLog.setId(lastFinishedFlowLog == null ? 1L : lastFinishedFlowLog.getId() + 1);
        flowLog.setEndTime(endTime.toEpochMilli());
        lastFinishedFlowLog = flowLog;
    }

    private Runnable runAndClear(Runnable concurrentChange) {
        concurrentChange.run();
        return () -> {
        };
    }

    private Runnable flowFinishing(Runnable flowChange) {
        return () -> {
            flowChange.run();
            finishFlow(Instant.now());
        };
    }

    private Set<String> reportedHosts(Collection<String> messageArguments) {
        return messageArguments.stream()
                .flatMap(hostsWithReason -> Arrays.stream(hostsWithReason.split(", ")))
                .map(hostWithReason -> StringUtils.substringBefore(hostWithReason, ":"))
                .collect(Collectors.toSet());
    }

    private void storeStackStatus(DetailedStackStatus detailedStackStatus, String statusReason) {
        if (storedStackStatus != detailedStackStatus) {
            storedStackStatus = detailedStackStatus;
            storedStackStatusCreated = null;
            stackStatusChanges.add(detailedStackStatus);
            stackStatusReasons.add(statusReason);
        }
    }

    private void addInstance(String instanceId, String groupName, InstanceGroupType instanceGroupType, InstanceMetadataType instanceMetadataType) {
        instanceDefinitions.put(instanceId, new InstanceDefinition(instanceId, groupName, instanceGroupType, instanceMetadataType));
        storedInstanceStatuses.put(instanceId, InstanceStatus.SERVICES_HEALTHY);
        instanceStatusChanges.put(instanceId, new ArrayList<>());
    }

    private void storeInitialInstanceStatus(InstanceStatus instanceStatus, String... instanceIds) {
        for (String instanceId : instanceIds) {
            storedInstanceStatuses.put(instanceId, instanceStatus);
        }
    }

    private void storeInstanceStatus(String instanceId, InstanceStatus instanceStatus) {
        if (storedInstanceStatuses.get(instanceId) != instanceStatus) {
            storedInstanceStatuses.put(instanceId, instanceStatus);
            instanceStatusChanges.get(instanceId).add(instanceStatus);
        }
    }

    private List<InstanceMetadataView> loadInstances(Predicate<InstanceMetaData> filter) {
        return instanceDefinitions.values().stream()
                .map(this::loadInstance)
                .filter(filter)
                .collect(Collectors.toList());
    }

    private InstanceMetaData loadInstance(InstanceDefinition instanceDefinition) {
        InstanceMetaData instance = new InstanceMetaData();
        instance.setInstanceId(instanceDefinition.instanceId());
        instance.setDiscoveryFQDN(instanceDefinition.instanceId());
        instance.setInstanceMetadataType(instanceDefinition.instanceMetadataType());
        instance.setInstanceGroup(instanceGroup(instanceDefinition.groupName(), instanceDefinition.instanceGroupType()));
        instance.setInstanceStatus(storedInstanceStatuses.get(instanceDefinition.instanceId()));
        instance.setStatusReason(storedInstanceStatusReasons.get(instanceDefinition.instanceId()));
        return instance;
    }

    private InstanceGroup instanceGroup(String groupName, InstanceGroupType instanceGroupType) {
        InstanceGroup instanceGroup = new InstanceGroup();
        instanceGroup.setGroupName(groupName);
        instanceGroup.setInstanceGroupType(instanceGroupType);
        return instanceGroup;
    }

    private HostGroup hostGroup(String name) {
        HostGroup hostGroup = new HostGroup();
        hostGroup.setName(name);
        return hostGroup;
    }

    private void healthy(String... fqdns) {
        setHostHealth(HealthCheckResult.HEALTHY, fqdns);
    }

    private void unhealthy(String... fqdns) {
        setHostHealth(HealthCheckResult.UNHEALTHY, fqdns);
    }

    private void setHostHealth(HealthCheckResult healthCheckResult, String... fqdns) {
        for (String fqdn : fqdns) {
            hostHealth.put(hostName(fqdn), Set.of(new HealthCheck(HealthCheckType.HOST, healthCheckResult, Optional.empty(), List.of())));
        }
    }

    private void runningOnProvider(String... instanceIds) {
        setProviderStatus(com.sequenceiq.cloudbreak.cloud.model.InstanceStatus.STARTED, instanceIds);
    }

    private void stoppedOnProvider(String... instanceIds) {
        setProviderStatus(com.sequenceiq.cloudbreak.cloud.model.InstanceStatus.STOPPED, instanceIds);
    }

    private void terminatedOnProvider(String... instanceIds) {
        setProviderStatus(com.sequenceiq.cloudbreak.cloud.model.InstanceStatus.TERMINATED, instanceIds);
    }

    private void unknownOnProvider(String... instanceIds) {
        setProviderStatus(com.sequenceiq.cloudbreak.cloud.model.InstanceStatus.UNKNOWN, instanceIds);
    }

    private void setProviderStatus(com.sequenceiq.cloudbreak.cloud.model.InstanceStatus instanceStatus, String... instanceIds) {
        for (String instanceId : instanceIds) {
            providerStatuses.put(instanceId, instanceStatus);
        }
    }

    private void setSingleWriteEnabled(boolean singleWriteEnabled) {
        when(config.isSingleWriteEnabled()).thenReturn(singleWriteEnabled);
    }

    private void enableSaltCheck() {
        when(config.isSaltCheckEnabled()).thenReturn(true);
        when(gatewayConfigService.getPrimaryGatewayConfigIfPresent(any(StackDto.class))).thenReturn(Optional.of(GatewayConfig.builder().build()));
        when(saltSyncService.checkSaltMinions(any())).thenReturn(Optional.empty());
    }

    private HealthEvent failedHostsReported(String... hosts) {
        return new HealthEvent(CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT, Set.of(hosts));
    }

    private HealthEvent recoveredHostsReported(String... hosts) {
        return new HealthEvent(CLUSTER_RECOVERED_NODES_REPORTED_CLUSTER_EVENT, Set.of(hosts));
    }

    private void assertNoStatusWritten() {
        assertEquals(List.of(), stackStatusChanges);
        instanceStatusChanges.forEach((instanceId, changes) -> assertEquals(List.of(), changes, instanceId));
        assertEquals(List.of(), healthEvents);
    }

    private void assertNothingWritten() {
        assertNoStatusWritten();
        verify(stackUpdater, never()).updateStackStatus(anyLong(), any(DetailedStackStatus.class), any());
        verify(instanceMetaDataService, never()).updateInstanceStatus(any(), any(), any());
        verify(eventService, never()).fireCloudbreakEvent(anyLong(), anyString(), any(ResourceEvent.class));
        verify(eventService, never()).fireCloudbreakEvent(anyLong(), anyString(), any(ResourceEvent.class), any());
        verify(clusterService, never()).updateClusterCertExpirationState(any(), anyBoolean(), any());
        verify(meteringService, never()).scheduleSyncIfNotScheduled(anyLong());
    }

    private static Arguments scenario(String description, Scenario scenario) {
        return Arguments.of(description, scenario);
    }

    private void assertClusterManagerCalls(int runningChecks, int hostStatusQueries) {
        verify(clusterStatusService, times(runningChecks)).isClusterManagerRunningQuickCheck();
        if (hostStatusQueries == 0) {
            verify(clusterStatusService, never()).getExtendedHostStatuses(any());
        } else {
            verify(clusterStatusService, times(hostStatusQueries)).getExtendedHostStatuses(any());
        }
    }

    private record HealthEvent(ResourceEvent resourceEvent, Set<String> hosts) {
    }

    private interface Scenario {
        void setUp(StackStatusCheckerJobScenarioTest test);
    }

    private record InstanceDefinition(String instanceId, String groupName, InstanceGroupType instanceGroupType, InstanceMetadataType instanceMetadataType) {
    }
}
