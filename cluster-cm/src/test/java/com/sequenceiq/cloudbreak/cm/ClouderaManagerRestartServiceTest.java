package com.sequenceiq.cloudbreak.cm;

import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status.UPDATE_IN_PROGRESS;
import static com.sequenceiq.cloudbreak.cm.DataView.SUMMARY;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_CM_CLUSTER_SERVICES_RESTARTING;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_CM_CLUSTER_SERVICES_ROLLING_RESTART;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.collections4.CollectionUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.cloudera.api.swagger.ClustersResourceApi;
import com.cloudera.api.swagger.RoleCommandsResourceApi;
import com.cloudera.api.swagger.RolesResourceApi;
import com.cloudera.api.swagger.ServicesResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiBulkCommandList;
import com.cloudera.api.swagger.model.ApiCommand;
import com.cloudera.api.swagger.model.ApiCommandList;
import com.cloudera.api.swagger.model.ApiRestartClusterArgs;
import com.cloudera.api.swagger.model.ApiRole;
import com.cloudera.api.swagger.model.ApiRoleList;
import com.cloudera.api.swagger.model.ApiRoleNameList;
import com.cloudera.api.swagger.model.ApiRoleState;
import com.cloudera.api.swagger.model.ApiRollingRestartArgs;
import com.cloudera.api.swagger.model.ApiRollingRestartClusterArgs;
import com.cloudera.api.swagger.model.ApiService;
import com.cloudera.api.swagger.model.ApiServiceList;
import com.sequenceiq.cloudbreak.cloud.scheduler.CancellationException;
import com.sequenceiq.cloudbreak.cm.client.retry.ClouderaManagerApiFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerPollingServiceProvider;
import com.sequenceiq.cloudbreak.cm.polling.PollingResultErrorHandler;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.polling.ExtendedPollingResult;
import com.sequenceiq.cloudbreak.service.CloudbreakException;
import com.sequenceiq.cloudbreak.structuredevent.event.CloudbreakEventService;

@ExtendWith(MockitoExtension.class)
class ClouderaManagerRestartServiceTest {

    private static final Long COMMAND_ID = 1L;

    @InjectMocks
    private ClouderaManagerRestartService underTest;

    @Mock
    private ClouderaManagerPollingServiceProvider clouderaManagerPollingServiceProvider;

    @Mock
    private PollingResultErrorHandler pollingResultErrorHandler;

    @Mock
    private CloudbreakEventService eventService;

    @Mock
    private ClouderaManagerApiFactory clouderaManagerApiFactory;

    @Mock
    private ApiClient apiClient;

    @Mock
    private ClustersResourceApi clustersResourceApi;

    @Mock
    private ServicesResourceApi servicesResourceApi;

    @Mock
    private RolesResourceApi rolesResourceApi;

    @Mock
    private RoleCommandsResourceApi roleCommandsResourceApi;

    @Mock
    private ExtendedPollingResult pollingResult;

    private final Stack stack = createStack();

    @Test
    void testRestartWhenExistingRestartCommandIsPresent() throws CloudbreakException, ApiException {
        ApiCommandList activeCommands = new ApiCommandList().items(Collections.singletonList(new ApiCommand().name("Restart").id(COMMAND_ID)));
        when(clouderaManagerApiFactory.getClustersResourceApi(apiClient)).thenReturn(clustersResourceApi);
        when(clustersResourceApi.listActiveCommands(stack.getName(), SUMMARY.name(), null)).thenReturn(activeCommands);
        when(clouderaManagerPollingServiceProvider.startPollingCmServicesRestart(stack, apiClient, COMMAND_ID)).thenReturn(pollingResult);

        underTest.doRestartServicesIfNeeded(apiClient, stack, false, false, Optional.empty());

        verify(pollingResultErrorHandler).handlePollingResult(eq(pollingResult), anyString(), anyString());
        verifyNoInteractions(eventService);
    }

    @Test
    void testRestartWhenWaitForCommandExecutionOnly() throws CloudbreakException, ApiException {
        when(clouderaManagerApiFactory.getClustersResourceApi(apiClient)).thenReturn(clustersResourceApi);
        when(clustersResourceApi.listActiveCommands(stack.getName(), SUMMARY.name(), null)).thenReturn(new ApiCommandList().items(Collections.emptyList()));

        underTest.waitForRestartExecutionIfPresent(apiClient, stack, true);

        verify(clouderaManagerApiFactory).getClustersResourceApi(apiClient);
        verify(clustersResourceApi).listActiveCommands(stack.getName(), SUMMARY.name(), null);
        verifyNoInteractions(eventService, clouderaManagerPollingServiceProvider);
    }

    @Test
    void testRestartWhenTriggerRestartCommand() throws CloudbreakException, ApiException {
        when(clouderaManagerApiFactory.getClustersResourceApi(apiClient)).thenReturn(clustersResourceApi);
        when(clustersResourceApi.listActiveCommands(stack.getName(), SUMMARY.name(), null)).thenReturn(new ApiCommandList().items(Collections.emptyList()));
        when(clouderaManagerPollingServiceProvider.startPollingCmServicesRestart(stack, apiClient, COMMAND_ID)).thenReturn(pollingResult);
        when(clustersResourceApi.restartCommand(eq(stack.getName()), any(ApiRestartClusterArgs.class))).thenReturn(new ApiCommand().id(COMMAND_ID));

        underTest.doRestartServicesIfNeeded(apiClient, stack, false, false, Optional.empty());

        verify(pollingResultErrorHandler).handlePollingResult(eq(pollingResult), anyString(), anyString());
        verify(eventService).fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), CLUSTER_CM_CLUSTER_SERVICES_RESTARTING);
    }

    @Test
    void testRestartWhenTriggerRestartCommandWithServices() throws CloudbreakException, ApiException {
        when(clouderaManagerApiFactory.getClustersResourceApi(apiClient)).thenReturn(clustersResourceApi);
        when(clustersResourceApi.listActiveCommands(stack.getName(), SUMMARY.name(), null)).thenReturn(new ApiCommandList().items(Collections.emptyList()));
        when(clouderaManagerPollingServiceProvider.startPollingCmServicesRestart(stack, apiClient, COMMAND_ID)).thenReturn(pollingResult);
        when(clustersResourceApi.restartCommand(eq(stack.getName()), any(ApiRestartClusterArgs.class))).thenReturn(new ApiCommand().id(COMMAND_ID));

        underTest.doRestartServicesIfNeeded(apiClient, stack, false, false, Optional.of(List.of("test")));

        verify(pollingResultErrorHandler).handlePollingResult(eq(pollingResult), anyString(), anyString());
        verify(eventService).fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), CLUSTER_CM_CLUSTER_SERVICES_RESTARTING);
        ArgumentCaptor<ApiRestartClusterArgs> restartArgsCaptor = ArgumentCaptor.forClass(ApiRestartClusterArgs.class);
        verify(clustersResourceApi).restartCommand(eq(stack.getName()), restartArgsCaptor.capture());
        assertEquals(List.of("test"), restartArgsCaptor.getValue().getRestartServiceNames());
    }

    @Test
    void testRestartWhenTriggeredRestartCommandIsNull() throws CloudbreakException, ApiException {
        when(clouderaManagerApiFactory.getClustersResourceApi(apiClient)).thenReturn(clustersResourceApi);
        when(clustersResourceApi.listActiveCommands(stack.getName(), SUMMARY.name(), null)).thenReturn(new ApiCommandList().items(Collections.emptyList()));
        when(clustersResourceApi.restartCommand(eq(stack.getName()), any(ApiRestartClusterArgs.class))).thenReturn(null);

        underTest.doRestartServicesIfNeeded(apiClient, stack, false, false, Optional.empty());

        verify(eventService).fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), CLUSTER_CM_CLUSTER_SERVICES_RESTARTING);
        verifyNoInteractions(pollingResultErrorHandler);
    }

    @Test
    void testRestartWhenTriggerRollingRestartCommand() throws CloudbreakException, ApiException {
        List<String> serviceNames = List.of("hive, spark, flink");
        when(clouderaManagerApiFactory.getClustersResourceApi(apiClient)).thenReturn(clustersResourceApi);
        when(clustersResourceApi.listActiveCommands(stack.getName(), SUMMARY.name(), null)).thenReturn(new ApiCommandList().items(Collections.emptyList()));
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.readServices(stack.getName(), SUMMARY.name())).thenReturn(createApiServiceList(serviceNames));
        when(clustersResourceApi.rollingRestart(eq(stack.getName()), any(ApiRollingRestartClusterArgs.class))).thenReturn(new ApiCommand().id(COMMAND_ID));
        when(clouderaManagerPollingServiceProvider.startPollingCmServicesRestart(stack, apiClient, COMMAND_ID)).thenReturn(pollingResult);

        underTest.doRestartServicesIfNeeded(apiClient, stack, true, false, Optional.empty());

        ArgumentCaptor<ApiRollingRestartClusterArgs> argumentCaptor = ArgumentCaptor.forClass(ApiRollingRestartClusterArgs.class);
        verify(clustersResourceApi).rollingRestart(eq(stack.getName()), argumentCaptor.capture());
        assertTrue(CollectionUtils.isEqualCollection(serviceNames, argumentCaptor.getValue().getRestartServiceNames()));
        verify(pollingResultErrorHandler).handlePollingResult(eq(pollingResult), anyString(), anyString());
        verify(eventService).fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), CLUSTER_CM_CLUSTER_SERVICES_ROLLING_RESTART);
    }

    @Test
    void testRestartServiceRoleByType() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(any())).thenReturn(servicesResourceApi);
        when(clouderaManagerApiFactory.getRolesResourceApi(any())).thenReturn(rolesResourceApi);
        when(clouderaManagerApiFactory.getRoleCommandsResourceApi(any())).thenReturn(roleCommandsResourceApi);
        ApiServiceList apiServiceList = mock(ApiServiceList.class);
        ApiService apiService = mock(ApiService.class);
        when(apiServiceList.getItems()).thenReturn(List.of(apiService));
        when(apiService.getType()).thenReturn("KNOX");
        when(apiService.getName()).thenReturn("knox");
        when(servicesResourceApi.readServices(any(), any())).thenReturn(apiServiceList);
        ApiRoleList apiRoleList = mock(ApiRoleList.class);
        ApiRole apiRole1 = new ApiRole().name("role1");
        ApiRole apiRole2 = new ApiRole().name("role2");
        when(apiRoleList.getItems()).thenReturn(List.of(apiRole1, apiRole2));
        when(rolesResourceApi.readRoles(any(), any(), any(), any())).thenReturn(apiRoleList);
        ApiBulkCommandList apiBulkCommandList = mock(ApiBulkCommandList.class);
        when(apiBulkCommandList.getItems()).thenReturn(List.of(mock(ApiCommand.class)));
        when(roleCommandsResourceApi.restartCommand(any(), any(), any())).thenReturn(apiBulkCommandList);

        underTest.restartServiceRoleByType(stack, apiClient, "KNOX", "IDBROKER");

        ApiRoleNameList apiRoleNameList = new ApiRoleNameList();
        apiRoleNameList.addItemsItem(apiRole1.getName());
        apiRoleNameList.addItemsItem(apiRole2.getName());

        verify(roleCommandsResourceApi, times(1)).restartCommand("stack-name", "knox", apiRoleNameList);
    }

    @Test
    void testRestartServiceRoleByTypeEmptyRoleListException() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(any())).thenReturn(servicesResourceApi);
        when(clouderaManagerApiFactory.getRolesResourceApi(any())).thenReturn(rolesResourceApi);
        ApiServiceList apiServiceList = mock(ApiServiceList.class);
        ApiService apiService = mock(ApiService.class);
        when(apiServiceList.getItems()).thenReturn(List.of(apiService));
        when(apiService.getType()).thenReturn("KNOX");
        when(apiService.getName()).thenReturn("knox");
        when(servicesResourceApi.readServices(any(), any())).thenReturn(apiServiceList);
        ApiRoleList apiRoleList = mock(ApiRoleList.class);
        when(apiRoleList.getItems()).thenReturn(List.of());
        when(rolesResourceApi.readRoles(any(), any(), any(), any())).thenReturn(apiRoleList);

        ClouderaManagerOperationFailedException e = assertThrows(ClouderaManagerOperationFailedException.class, () ->
                underTest.restartServiceRoleByType(stack, apiClient, "KNOX", "IDBROKER"));
        assertEquals("Cannot find CM service role by type 'IDBROKER' in cluster 'stack-name'.", e.getMessage());
    }

    @Test
    void testRestartServiceRoleByTypeEmptyServiceListException() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(any())).thenReturn(servicesResourceApi);
        ApiServiceList apiServiceList = mock(ApiServiceList.class);
        when(apiServiceList.getItems()).thenReturn(List.of());
        when(servicesResourceApi.readServices(any(), any())).thenReturn(apiServiceList);

        ClouderaManagerOperationFailedException e = assertThrows(ClouderaManagerOperationFailedException.class, () ->
                underTest.restartServiceRoleByType(stack, apiClient, "KNOX", "IDBROKER"));
        assertEquals("Cannot find CM service by role 'KNOX' in cluster 'stack-name'.", e.getMessage());
    }

    @Test
    void testRollingRestartServiceRoleByType() throws ApiException, CloudbreakException {
        String serviceType = "KAFKA";
        String serviceName = "kafka-abc123";
        when(clouderaManagerApiFactory.getServicesResourceApi(any())).thenReturn(servicesResourceApi);
        ApiServiceList apiServiceList = mock(ApiServiceList.class);
        ApiService apiService = mock(ApiService.class);
        when(apiServiceList.getItems()).thenReturn(List.of(apiService));
        when(apiService.getType()).thenReturn(serviceType);
        when(apiService.getName()).thenReturn(serviceName);
        when(servicesResourceApi.readServices(eq(stack.getName()), any())).thenReturn(apiServiceList);
        ApiCommandList apiCommandList = mock(ApiCommandList.class);
        when(servicesResourceApi.listActiveCommands(eq(stack.getName()), eq(serviceName), eq("RollingRestart"), anyString())).thenReturn(apiCommandList);
        when(apiCommandList.getItems()).thenReturn(Collections.emptyList());
        when(servicesResourceApi.rollingRestart(eq(stack.getName()), eq(serviceName), any(ApiRollingRestartArgs.class)))
                .thenReturn(new ApiCommand().id(COMMAND_ID));
        when(clouderaManagerPollingServiceProvider.startPollingCmServicesRestart(stack, apiClient, COMMAND_ID)).thenReturn(pollingResult);

        underTest.rollingRestartServiceRolesByType(stack, apiClient, "KAFKA", List.of("KAFKA_BROKER"), false);

        ArgumentCaptor<ApiRollingRestartArgs> argumentCaptor = ArgumentCaptor.forClass(ApiRollingRestartArgs.class);
        verify(servicesResourceApi).rollingRestart(eq(stack.getName()), eq(serviceName), argumentCaptor.capture());
        assertTrue(CollectionUtils.isEqualCollection(List.of("KAFKA_BROKER"), argumentCaptor.getValue().getRestartRoleTypes()));
        assertEquals(false, argumentCaptor.getValue().isStaleConfigsOnly());
        verify(pollingResultErrorHandler).handlePollingResult(eq(pollingResult), anyString(), anyString());
        verify(eventService).fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), CLUSTER_CM_CLUSTER_SERVICES_ROLLING_RESTART);
    }

    @Test
    void testRollingRestartServiceRoleByTypeWithStaleConfigsOnly() throws ApiException, CloudbreakException {
        String serviceType = "KAFKA";
        String serviceName = "kafka-abc123";
        when(clouderaManagerApiFactory.getServicesResourceApi(any())).thenReturn(servicesResourceApi);
        ApiServiceList apiServiceList = mock(ApiServiceList.class);
        ApiService apiService = mock(ApiService.class);
        when(apiServiceList.getItems()).thenReturn(List.of(apiService));
        when(apiService.getType()).thenReturn(serviceType);
        when(apiService.getName()).thenReturn(serviceName);
        when(servicesResourceApi.readServices(eq(stack.getName()), any())).thenReturn(apiServiceList);
        ApiCommandList apiCommandList = mock(ApiCommandList.class);
        when(servicesResourceApi.listActiveCommands(eq(stack.getName()), eq(serviceName), eq("RollingRestart"), anyString())).thenReturn(apiCommandList);
        when(apiCommandList.getItems()).thenReturn(Collections.emptyList());
        when(servicesResourceApi.rollingRestart(eq(stack.getName()), eq(serviceName), any(ApiRollingRestartArgs.class)))
                .thenReturn(new ApiCommand().id(COMMAND_ID));
        when(clouderaManagerPollingServiceProvider.startPollingCmServicesRestart(stack, apiClient, COMMAND_ID)).thenReturn(pollingResult);

        underTest.rollingRestartServiceRolesByType(stack, apiClient, "KAFKA", List.of("KAFKA_BROKER"), true);

        ArgumentCaptor<ApiRollingRestartArgs> argumentCaptor = ArgumentCaptor.forClass(ApiRollingRestartArgs.class);
        verify(servicesResourceApi).rollingRestart(eq(stack.getName()), eq(serviceName), argumentCaptor.capture());
        assertTrue(CollectionUtils.isEqualCollection(List.of("KAFKA_BROKER"), argumentCaptor.getValue().getRestartRoleTypes()));
        assertEquals(true, argumentCaptor.getValue().isStaleConfigsOnly());
        verify(pollingResultErrorHandler).handlePollingResult(eq(pollingResult), anyString(), anyString());
        verify(eventService).fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), CLUSTER_CM_CLUSTER_SERVICES_ROLLING_RESTART);
    }

    @Test
    void testRollingRestartServiceRoleByTypeWhenExceptionOccursDuringCommand() throws ApiException {
        String serviceType = "KAFKA";
        String serviceName = "kafka-abc123";
        String errorMessage = "Error during rolling restart KAFKA_BROKER role";
        when(clouderaManagerApiFactory.getServicesResourceApi(any())).thenReturn(servicesResourceApi);
        ApiServiceList apiServiceList = mock(ApiServiceList.class);
        ApiService apiService = mock(ApiService.class);
        when(apiServiceList.getItems()).thenReturn(List.of(apiService));
        when(apiService.getType()).thenReturn(serviceType);
        when(apiService.getName()).thenReturn(serviceName);
        when(servicesResourceApi.readServices(eq(stack.getName()), any())).thenReturn(apiServiceList);
        ApiCommandList apiCommandList = mock(ApiCommandList.class);
        when(servicesResourceApi.listActiveCommands(eq(stack.getName()), eq(serviceName), eq("RollingRestart"), anyString())).thenReturn(apiCommandList);
        when(apiCommandList.getItems()).thenReturn(Collections.emptyList());
        when(servicesResourceApi.rollingRestart(eq(stack.getName()), eq(serviceName), any(ApiRollingRestartArgs.class)))
                .thenThrow(new ApiException("Bad Request", 400, null, "{\"message\":\"" + errorMessage + "\"}"));

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest
                .rollingRestartServiceRolesByType(stack, apiClient, "KAFKA", List.of("KAFKA_BROKER"), false));

        assertEquals(errorMessage, exception.getMessage());
    }

    @Test
    void testRollingRestartServiceRoleByTypeWhenRollingRestartAlreadyRunning() throws ApiException, CloudbreakException {
        String serviceType = "KAFKA";
        String serviceName = "kafka-abc123";
        when(clouderaManagerApiFactory.getServicesResourceApi(any())).thenReturn(servicesResourceApi);
        ApiServiceList apiServiceList = mock(ApiServiceList.class);
        ApiService apiService = mock(ApiService.class);
        when(apiServiceList.getItems()).thenReturn(List.of(apiService));
        when(apiService.getType()).thenReturn(serviceType);
        when(apiService.getName()).thenReturn(serviceName);
        when(servicesResourceApi.readServices(eq(stack.getName()), any())).thenReturn(apiServiceList);
        ApiCommandList apiCommandList = mock(ApiCommandList.class);
        ApiCommand apiCommand = mock(ApiCommand.class);
        when(apiCommand.getId()).thenReturn(COMMAND_ID);
        when(apiCommandList.getItems()).thenReturn(List.of(apiCommand));
        when(servicesResourceApi.listActiveCommands(eq(stack.getName()), eq(serviceName), eq("RollingRestart"), anyString())).thenReturn(apiCommandList);
        when(clouderaManagerPollingServiceProvider.startPollingCmServicesRestart(stack, apiClient, COMMAND_ID)).thenReturn(pollingResult);

        underTest.rollingRestartServiceRolesByType(stack, apiClient, "KAFKA", List.of("KAFKA_BROKER"), false);

        verify(pollingResultErrorHandler).handlePollingResult(eq(pollingResult), anyString(), anyString());
        verify(eventService).fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), CLUSTER_CM_CLUSTER_SERVICES_ROLLING_RESTART);
        verify(servicesResourceApi, times(0)).rollingRestart(anyString(), anyString(), any(ApiRollingRestartArgs.class));
    }

    @Test
    void testRollingRestartServiceRolesByType() throws ApiException, CloudbreakException {
        String serviceType = "KAFKA";
        String serviceName = "kafka-abc123";
        when(clouderaManagerApiFactory.getServicesResourceApi(any())).thenReturn(servicesResourceApi);
        ApiServiceList apiServiceList = mock(ApiServiceList.class);
        ApiService apiService = mock(ApiService.class);
        when(apiServiceList.getItems()).thenReturn(List.of(apiService));
        when(apiService.getType()).thenReturn(serviceType);
        when(apiService.getName()).thenReturn(serviceName);
        when(servicesResourceApi.readServices(eq(stack.getName()), any())).thenReturn(apiServiceList);
        ApiCommandList apiCommandList = mock(ApiCommandList.class);
        when(servicesResourceApi.listActiveCommands(eq(stack.getName()), eq(serviceName), eq("RollingRestart"), anyString())).thenReturn(apiCommandList);
        when(apiCommandList.getItems()).thenReturn(Collections.emptyList());
        when(servicesResourceApi.rollingRestart(eq(stack.getName()), eq(serviceName), any(ApiRollingRestartArgs.class)))
                .thenReturn(new ApiCommand().id(COMMAND_ID));
        when(clouderaManagerPollingServiceProvider.startPollingCmServicesRestart(stack, apiClient, COMMAND_ID)).thenReturn(pollingResult);

        underTest.rollingRestartServiceRolesByType(stack, apiClient, "KAFKA", List.of("KRAFT", "KAFKA_BROKER", "KAFKA_CONNECT"), true);

        ArgumentCaptor<ApiRollingRestartArgs> argumentCaptor = ArgumentCaptor.forClass(ApiRollingRestartArgs.class);
        verify(servicesResourceApi).rollingRestart(eq(stack.getName()), eq(serviceName), argumentCaptor.capture());
        assertTrue(CollectionUtils.isEqualCollection(List.of("KRAFT", "KAFKA_BROKER", "KAFKA_CONNECT"),
                argumentCaptor.getValue().getRestartRoleTypes()));
        assertEquals(true, argumentCaptor.getValue().isStaleConfigsOnly());
        verify(pollingResultErrorHandler).handlePollingResult(eq(pollingResult), anyString(), anyString());
        verify(eventService).fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), CLUSTER_CM_CLUSTER_SERVICES_ROLLING_RESTART);
    }

    @Test
    void testRollingRestartServiceRolesByTypeWhenRoleTypesEmpty() {
        underTest.rollingRestartServiceRolesByType(stack, apiClient, "KAFKA", List.of(), false);

        verifyNoInteractions(servicesResourceApi);
        verifyNoInteractions(pollingResultErrorHandler);
        verifyNoInteractions(eventService);
    }

    @Test
    void testGetActiveServiceRoleTypes() throws ApiException {
        String serviceType = "KAFKA";
        String serviceName = "kafka-abc123";
        when(clouderaManagerApiFactory.getServicesResourceApi(any())).thenReturn(servicesResourceApi);
        when(clouderaManagerApiFactory.getRolesResourceApi(any())).thenReturn(rolesResourceApi);
        ApiServiceList apiServiceList = mock(ApiServiceList.class);
        ApiService apiService = mock(ApiService.class);
        when(apiServiceList.getItems()).thenReturn(List.of(apiService));
        when(apiService.getType()).thenReturn(serviceType);
        when(apiService.getName()).thenReturn(serviceName);
        when(servicesResourceApi.readServices(eq(stack.getName()), any())).thenReturn(apiServiceList);
        ApiRole startedKraftRole = mock(ApiRole.class);
        when(startedKraftRole.getType()).thenReturn("KRAFT");
        when(startedKraftRole.getRoleState()).thenReturn(ApiRoleState.STARTED);
        ApiRole stoppedBrokerRole = mock(ApiRole.class);
        when(stoppedBrokerRole.getType()).thenReturn("KAFKA_BROKER");
        when(stoppedBrokerRole.getRoleState()).thenReturn(ApiRoleState.STOPPED);
        ApiRole startedConnectRole = mock(ApiRole.class);
        when(startedConnectRole.getType()).thenReturn("KAFKA_CONNECT");
        when(startedConnectRole.getRoleState()).thenReturn(ApiRoleState.STARTED);
        ApiRoleList apiRoleList = mock(ApiRoleList.class);
        when(apiRoleList.getItems()).thenReturn(List.of(startedKraftRole, stoppedBrokerRole, startedConnectRole));
        when(rolesResourceApi.readRoles(eq(stack.getName()), eq(serviceName), eq(""), any())).thenReturn(apiRoleList);

        Set<String> activeRoleTypes = underTest.getActiveServiceRoleTypes(stack, apiClient, serviceType,
                Set.of("KRAFT", "KAFKA_BROKER", "KAFKA_CONNECT"));

        assertEquals(Set.of("KRAFT", "KAFKA_CONNECT"), activeRoleTypes);
        verify(servicesResourceApi, times(1)).readServices(eq(stack.getName()), any());
        verify(rolesResourceApi, times(1)).readRoles(eq(stack.getName()), eq(serviceName), eq(""), any());
    }

    @Test
    void testGetActiveServiceRoleTypesWhenRoleTypesEmpty() {
        assertEquals(Set.of(), underTest.getActiveServiceRoleTypes(stack, apiClient, "KAFKA", Set.of()));

        verifyNoInteractions(servicesResourceApi);
        verifyNoInteractions(rolesResourceApi);
    }

    @Test
    void testGetInactiveServiceRoleTypes() throws ApiException {
        String serviceType = "KAFKA";
        String serviceName = "kafka-abc123";
        when(clouderaManagerApiFactory.getServicesResourceApi(any())).thenReturn(servicesResourceApi);
        when(clouderaManagerApiFactory.getRolesResourceApi(any())).thenReturn(rolesResourceApi);
        ApiServiceList apiServiceList = mock(ApiServiceList.class);
        ApiService apiService = mock(ApiService.class);
        when(apiServiceList.getItems()).thenReturn(List.of(apiService));
        when(apiService.getType()).thenReturn(serviceType);
        when(apiService.getName()).thenReturn(serviceName);
        when(servicesResourceApi.readServices(eq(stack.getName()), any())).thenReturn(apiServiceList);
        ApiRole stoppedKraftRole = new ApiRole().type("KRAFT").roleState(ApiRoleState.STOPPED);
        ApiRole stoppedBrokerRole = new ApiRole().type("KAFKA_BROKER").roleState(ApiRoleState.STOPPED);
        ApiRole startedConnectRole = new ApiRole().type("KAFKA_CONNECT").roleState(ApiRoleState.STARTED);
        ApiRoleList apiRoleList = mock(ApiRoleList.class);
        when(apiRoleList.getItems()).thenReturn(List.of(stoppedKraftRole, stoppedBrokerRole, startedConnectRole));
        when(rolesResourceApi.readRoles(eq(stack.getName()), eq(serviceName), eq(""), any())).thenReturn(apiRoleList);

        Set<String> inactiveRoleTypes = underTest.getInactiveServiceRoleTypes(stack, apiClient, serviceType,
                Set.of("KRAFT", "KAFKA_BROKER", "KAFKA_CONNECT"));

        assertEquals(Set.of("KRAFT", "KAFKA_BROKER"), inactiveRoleTypes);
    }

    @Test
    void testDeployServiceClientConfig() throws ApiException, CloudbreakException {
        String serviceType = "KAFKA";
        String serviceName = "kafka-abc123";
        when(clouderaManagerApiFactory.getServicesResourceApi(any())).thenReturn(servicesResourceApi);
        ApiServiceList apiServiceList = mock(ApiServiceList.class);
        ApiService apiService = mock(ApiService.class);
        when(apiServiceList.getItems()).thenReturn(List.of(apiService));
        when(apiService.getType()).thenReturn(serviceType);
        when(apiService.getName()).thenReturn(serviceName);
        when(servicesResourceApi.readServices(eq(stack.getName()), any())).thenReturn(apiServiceList);
        when(servicesResourceApi.deployClientConfigCommand(eq(stack.getName()), eq(serviceName), any(ApiRoleNameList.class)))
                .thenReturn(new ApiCommand().id(COMMAND_ID));
        when(clouderaManagerPollingServiceProvider.startPollingCmClientConfigDeployment(stack, apiClient, COMMAND_ID)).thenReturn(pollingResult);

        underTest.deployServiceClientConfig(stack, apiClient, serviceType);

        verify(servicesResourceApi).deployClientConfigCommand(eq(stack.getName()), eq(serviceName), any(ApiRoleNameList.class));
        verify(clouderaManagerPollingServiceProvider).startPollingCmClientConfigDeployment(stack, apiClient, COMMAND_ID);
    }

    @Test
    void testDeployServiceClientConfigWhenClusterTerminated() throws ApiException {
        String serviceType = "KAFKA";
        String serviceName = "kafka-abc123";
        when(clouderaManagerApiFactory.getServicesResourceApi(any())).thenReturn(servicesResourceApi);
        ApiServiceList apiServiceList = mock(ApiServiceList.class);
        ApiService apiService = mock(ApiService.class);
        when(apiServiceList.getItems()).thenReturn(List.of(apiService));
        when(apiService.getType()).thenReturn(serviceType);
        when(apiService.getName()).thenReturn(serviceName);
        when(servicesResourceApi.readServices(eq(stack.getName()), any())).thenReturn(apiServiceList);
        when(servicesResourceApi.deployClientConfigCommand(eq(stack.getName()), eq(serviceName), any(ApiRoleNameList.class)))
                .thenReturn(new ApiCommand().id(COMMAND_ID));
        when(clouderaManagerPollingServiceProvider.startPollingCmClientConfigDeployment(stack, apiClient, COMMAND_ID)).thenReturn(pollingResult);
        when(pollingResult.isExited()).thenReturn(true);

        assertThrows(CancellationException.class, () -> underTest.deployServiceClientConfig(stack, apiClient, serviceType));
    }

    @Test
    void testDeployServiceClientConfigWhenTimeout() throws ApiException {
        String serviceType = "KAFKA";
        String serviceName = "kafka-abc123";
        when(clouderaManagerApiFactory.getServicesResourceApi(any())).thenReturn(servicesResourceApi);
        ApiServiceList apiServiceList = mock(ApiServiceList.class);
        ApiService apiService = mock(ApiService.class);
        when(apiServiceList.getItems()).thenReturn(List.of(apiService));
        when(apiService.getType()).thenReturn(serviceType);
        when(apiService.getName()).thenReturn(serviceName);
        when(servicesResourceApi.readServices(eq(stack.getName()), any())).thenReturn(apiServiceList);
        when(servicesResourceApi.deployClientConfigCommand(eq(stack.getName()), eq(serviceName), any(ApiRoleNameList.class)))
                .thenReturn(new ApiCommand().id(COMMAND_ID));
        when(clouderaManagerPollingServiceProvider.startPollingCmClientConfigDeployment(stack, apiClient, COMMAND_ID)).thenReturn(pollingResult);
        when(pollingResult.isTimeout()).thenReturn(true);

        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.deployServiceClientConfig(stack, apiClient, serviceType));
    }

    @Test
    void testGetActiveServiceRoleTypesWhenServiceNotFound() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(any())).thenReturn(servicesResourceApi);
        ApiServiceList apiServiceList = mock(ApiServiceList.class);
        when(apiServiceList.getItems()).thenReturn(Collections.emptyList());
        when(servicesResourceApi.readServices(eq(stack.getName()), any())).thenReturn(apiServiceList);

        assertEquals(Set.of(), underTest.getActiveServiceRoleTypes(stack, apiClient, "KAFKA", Set.of("KRAFT")));

        verifyNoInteractions(rolesResourceApi);
    }

    @Test
    void testRollingRestartServiceRoleByTypeWhenServiceNotFound() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(any())).thenReturn(servicesResourceApi);
        ApiServiceList apiServiceList = mock(ApiServiceList.class);
        when(apiServiceList.getItems()).thenReturn(Collections.emptyList());
        when(servicesResourceApi.readServices(eq(stack.getName()), any())).thenReturn(apiServiceList);

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest
                .rollingRestartServiceRolesByType(stack, apiClient, "KAFKA", List.of("KAFKA_BROKER"), false));

        assertEquals("Cannot find CM service by role 'KAFKA' in cluster 'stack-name'.", exception.getMessage());

        verifyNoInteractions(pollingResultErrorHandler);
        verifyNoInteractions(eventService);
        verify(servicesResourceApi).readServices(eq(stack.getName()), any());
        verifyNoMoreInteractions(servicesResourceApi);
    }

    private ApiServiceList createApiServiceList(List<String> serviceNames) {
        return new ApiServiceList().items(serviceNames.stream()
                .map(serviceName -> new ApiService().name(serviceName))
                .collect(Collectors.toList()));
    }

    private Stack createStack() {
        Stack stack = new Stack();
        stack.setName("stack-name");
        stack.setId(1L);
        return stack;
    }

}