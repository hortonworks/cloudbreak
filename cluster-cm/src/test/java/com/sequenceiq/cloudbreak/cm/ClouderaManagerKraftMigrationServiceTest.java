package com.sequenceiq.cloudbreak.cm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.cloudera.api.swagger.ClustersResourceApi;
import com.cloudera.api.swagger.RoleConfigGroupsResourceApi;
import com.cloudera.api.swagger.RolesResourceApi;
import com.cloudera.api.swagger.ServicesResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiCommand;
import com.cloudera.api.swagger.model.ApiConfig;
import com.cloudera.api.swagger.model.ApiConfigList;
import com.cloudera.api.swagger.model.ApiHostRef;
import com.cloudera.api.swagger.model.ApiRole;
import com.cloudera.api.swagger.model.ApiRoleConfigGroup;
import com.cloudera.api.swagger.model.ApiRoleConfigGroupList;
import com.cloudera.api.swagger.model.ApiRoleList;
import com.cloudera.api.swagger.model.ApiRoleState;
import com.cloudera.api.swagger.model.ApiService;
import com.cloudera.api.swagger.model.ApiServiceList;
import com.sequenceiq.cloudbreak.cm.client.retry.ClouderaManagerApiFactory;
import com.sequenceiq.cloudbreak.cm.commands.SyncApiCommandRetriever;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerPollingServiceProvider;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.cluster.Cluster;
import com.sequenceiq.cloudbreak.polling.ExtendedPollingResult;
import com.sequenceiq.cloudbreak.service.CloudbreakException;

@ExtendWith(MockitoExtension.class)
class ClouderaManagerKraftMigrationServiceTest {

    private static final String STACK_NAME = "stack_name";

    private static final String KAFKA_SERVICE_NAME = "KAFKA";

    private static final String ZOOKEEPER_SERVICE_NAME = "ZOOKEEPER";

    private static final long COMMAND_ID = 1L;

    private static final String KRAFT_ROLE_TYPE = "KRAFT";

    private static final String BASE_BROKER_ROLE_CONFIG_GROUP = "kafka-KAFKA_BROKER-BASE";

    private static final String EXTERNAL_BROKER_ROLE_CONFIG_GROUP = "kafka-KAFKA_BROKER-EXTERNAL";

    private static final String METADATA_STORE = "metadata.store";

    private static final String ZOOKEEPER = "Zookeeper";

    private static final String KRAFT = "KRaft";

    private static final String FULL_VIEW = DataView.FULL.name();

    @InjectMocks
    private ClouderaManagerKraftMigrationService underTest;

    @Mock
    private ClouderaManagerApiFactory clouderaManagerApiFactory;

    @Mock
    private ClouderaManagerConfigService configService;

    @Mock
    private ApiClient apiClient;

    @Mock
    private ServicesResourceApi servicesResourceApi;

    @Mock
    private RolesResourceApi rolesResourceApi;

    @Mock
    private ClustersResourceApi clustersResourceApi;

    @Mock
    private SyncApiCommandRetriever syncApiCommandRetriever;

    @Mock
    private ClouderaManagerCommandsService clouderaManagerCommandsService;

    @Mock
    private RoleConfigGroupsResourceApi roleConfigGroupsResourceApi;

    @Mock
    private ClouderaManagerPollingServiceProvider clouderaManagerPollingServiceProvider;

    private Stack stack;

    @BeforeEach
    void setUp() throws ApiException {
        stack = new Stack();
        stack.setName(STACK_NAME);
        Cluster cluster = new Cluster();
        cluster.setName(STACK_NAME);
        stack.setCluster(cluster);

        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        lenient().when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        lenient().when(clouderaManagerApiFactory.getClustersResourceApi(apiClient)).thenReturn(clustersResourceApi);

        ReflectionTestUtils.setField(underTest, "transientPrecheckRetryCount", 2);
        ReflectionTestUtils.setField(underTest, "roleStabilizationMaxAttempts", 3);
        ReflectionTestUtils.setField(underTest, "roleStabilizationPollIntervalMillis", 0L);

        // By default the Kafka KRaft and broker roles are settled, so the stability guard passes through to the command immediately.
        stubKafkaRolesInState(ApiRoleState.STARTED, ApiRoleState.STARTED);

        // The Kafka service is resolved by name for every migration/rollback/finalize command; tests that need it absent override this.
        lenient().when(servicesResourceApi.readServices(eq(STACK_NAME), anyString()))
                .thenReturn(kafkaServiceList(KAFKA_SERVICE_NAME));
    }

    private static ApiServiceList kafkaServiceList(String kafkaServiceInstanceName) {
        return new ApiServiceList().items(List.of(new ApiService().type(KAFKA_SERVICE_NAME).name(kafkaServiceInstanceName)));
    }

    private static ApiServiceList serviceList(String kafkaServiceInstanceName, String zookeeperServiceInstanceName) {
        return new ApiServiceList().items(List.of(
                new ApiService().type(KAFKA_SERVICE_NAME).name(kafkaServiceInstanceName),
                new ApiService().type(ZOOKEEPER_SERVICE_NAME).name(zookeeperServiceInstanceName)));
    }

    private void stubKafkaRolesInState(ApiRoleState kraftRoleState, ApiRoleState brokerRoleState) throws ApiException {
        lenient().when(rolesResourceApi.readRoles(eq(STACK_NAME), eq(KAFKA_SERVICE_NAME), eq("type==KRAFT"), anyString()))
                .thenReturn(new ApiRoleList().items(List.of(new ApiRole().roleState(kraftRoleState))));
        lenient().when(rolesResourceApi.readRoles(eq(STACK_NAME), eq(KAFKA_SERVICE_NAME), eq("type==KAFKA_BROKER"), anyString()))
                .thenReturn(new ApiRoleList().items(List.of(new ApiRole().roleState(brokerRoleState))));
    }

    private void stubKafkaAndZookeeperServices(String kafkaServiceInstance, String zookeeperServiceInstance) throws ApiException {
        when(servicesResourceApi.readServices(eq(STACK_NAME), anyString()))
                .thenReturn(serviceList(kafkaServiceInstance, zookeeperServiceInstance));
    }

    @Test
    void testConfigureZookeeperToKraftMigration() throws ApiException {
        String roleConfigGroupName = "kraft-KRAFT-BASE";
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(clouderaManagerApiFactory.getRoleConfigGroupsResourceApi(apiClient)).thenReturn(roleConfigGroupsResourceApi);
        when(servicesResourceApi.readServices(eq(STACK_NAME), anyString()))
                .thenReturn(kafkaServiceList(KAFKA_SERVICE_NAME));
        when(configService.getRoleConfigGroupNameByTypeAndServiceName(eq(KRAFT_ROLE_TYPE), eq(STACK_NAME),
                eq(KAFKA_SERVICE_NAME), eq(roleConfigGroupsResourceApi)))
                .thenReturn(roleConfigGroupName);

        underTest.configureZookeeperToKraftMigration(apiClient, stack);

        verify(configService).modifyRoleConfigGroup(eq(apiClient), eq(STACK_NAME), eq(KAFKA_SERVICE_NAME),
                eq(roleConfigGroupName), eq(Map.of("kraft.properties_role_safety_valve", "zookeeper.metadata.migration.enable=true\n" +
                        "log.dirs=/hadoopfs/fs1/kraft", "metadata.log.dir", "/hadoopfs/fs1/kraft")));
    }

    @Test
    void testConfigureZookeeperToKraftMigrationWhenApiExceptionOccurs() throws ApiException {
        String roleConfigGroupName = "kraft-KRAFT-BASE";
        String errorMessage = "Error retrieving role config group name";
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(clouderaManagerApiFactory.getRoleConfigGroupsResourceApi(apiClient)).thenReturn(roleConfigGroupsResourceApi);
        when(servicesResourceApi.readServices(eq(STACK_NAME), anyString()))
                .thenReturn(kafkaServiceList(KAFKA_SERVICE_NAME));
        when(configService.getRoleConfigGroupNameByTypeAndServiceName(eq(KRAFT_ROLE_TYPE), eq(STACK_NAME),
                eq(KAFKA_SERVICE_NAME), eq(roleConfigGroupsResourceApi)))
                .thenThrow(new ApiException("Bad Request", 400, null, "{\"message\":\"" + errorMessage + "\"}"));

        Exception expectedException = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.configureZookeeperToKraftMigration(apiClient, stack));
        assertEquals(errorMessage, expectedException.getMessage());

        verify(configService, times(0)).modifyRoleConfigGroup(eq(apiClient), eq(STACK_NAME), eq(KAFKA_SERVICE_NAME),
                eq(roleConfigGroupName), any());
    }

    @Test
    void testConfigureZookeeperToKraftMigrationWhenKafkaServiceNotFound() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(clouderaManagerApiFactory.getRoleConfigGroupsResourceApi(apiClient)).thenReturn(roleConfigGroupsResourceApi);
        when(servicesResourceApi.readServices(eq(STACK_NAME), anyString()))
                .thenReturn(new ApiServiceList().items(List.of()));

        assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.configureZookeeperToKraftMigration(apiClient, stack));
    }

    @ParameterizedTest(name = "external value: {0}, external default: {1}, base value: {2}, base default: {3} -> aligned: {4}")
    @MethodSource("alignKafkaBrokerMetadataStoreParameters")
    void testAlignKafkaBrokerMetadataStoreByEffectiveValues(String externalValue, String externalDefault, String baseValue, String baseDefault,
            boolean alignmentExpected) throws ApiException {
        stubBrokerRoleConfigGroups(BASE_BROKER_ROLE_CONFIG_GROUP, EXTERNAL_BROKER_ROLE_CONFIG_GROUP);
        stubBrokerRolesInRoleConfigGroups(BASE_BROKER_ROLE_CONFIG_GROUP);
        stubMetadataStore(EXTERNAL_BROKER_ROLE_CONFIG_GROUP, externalValue, externalDefault);
        stubMetadataStore(BASE_BROKER_ROLE_CONFIG_GROUP, baseValue, baseDefault);

        underTest.alignKafkaBrokerMetadataStore(apiClient, stack);

        if (alignmentExpected) {
            verify(configService).modifyRoleConfigGroup(apiClient, STACK_NAME, KAFKA_SERVICE_NAME, EXTERNAL_BROKER_ROLE_CONFIG_GROUP,
                    Map.of(METADATA_STORE, ZOOKEEPER));
        } else {
            verify(configService, never()).modifyRoleConfigGroup(any(), any(), any(), any(), any());
        }
    }

    static Stream<Arguments> alignKafkaBrokerMetadataStoreParameters() {
        return Stream.of(
                // The repro: EXTERNAL stores nothing and inherits the KRaft CSD default, BASE has the Zookeeper pinned by the CM upgrade
                Arguments.of(null, KRAFT, ZOOKEEPER, KRAFT, true),
                Arguments.of(KRAFT, KRAFT, null, ZOOKEEPER, true),
                Arguments.of(ZOOKEEPER, KRAFT, ZOOKEEPER, KRAFT, false),
                Arguments.of(null, ZOOKEEPER, null, ZOOKEEPER, false),
                Arguments.of(null, KRAFT, null, KRAFT, false),
                Arguments.of(null, KRAFT, KRAFT, ZOOKEEPER, false),
                Arguments.of(null, null, ZOOKEEPER, KRAFT, false)
        );
    }

    @Test
    @DisplayName("alignKafkaBrokerMetadataStore should align EXTERNAL when every other broker role config group is on Zookeeper")
    void testAlignKafkaBrokerMetadataStoreWithMultipleOtherBrokerGroups() throws ApiException {
        String customBrokerRoleConfigGroup = "kafka-KAFKA_BROKER-CUSTOM";
        stubBrokerRoleConfigGroups(BASE_BROKER_ROLE_CONFIG_GROUP, customBrokerRoleConfigGroup, EXTERNAL_BROKER_ROLE_CONFIG_GROUP);
        stubBrokerRolesInRoleConfigGroups(BASE_BROKER_ROLE_CONFIG_GROUP, customBrokerRoleConfigGroup);
        stubMetadataStore(EXTERNAL_BROKER_ROLE_CONFIG_GROUP, null, KRAFT);
        stubMetadataStore(BASE_BROKER_ROLE_CONFIG_GROUP, ZOOKEEPER, KRAFT);
        stubMetadataStore(customBrokerRoleConfigGroup, ZOOKEEPER, KRAFT);

        underTest.alignKafkaBrokerMetadataStore(apiClient, stack);

        verify(configService).modifyRoleConfigGroup(apiClient, STACK_NAME, KAFKA_SERVICE_NAME, EXTERNAL_BROKER_ROLE_CONFIG_GROUP,
                Map.of(METADATA_STORE, ZOOKEEPER));
    }

    @Test
    @DisplayName("alignKafkaBrokerMetadataStore should not align EXTERNAL when another broker role config group is not on Zookeeper")
    void testAlignKafkaBrokerMetadataStoreWhenOneOfMultipleOtherBrokerGroupsIsOnKraft() throws ApiException {
        String customBrokerRoleConfigGroup = "kafka-KAFKA_BROKER-CUSTOM";
        stubBrokerRoleConfigGroups(BASE_BROKER_ROLE_CONFIG_GROUP, customBrokerRoleConfigGroup, EXTERNAL_BROKER_ROLE_CONFIG_GROUP);
        stubBrokerRolesInRoleConfigGroups(BASE_BROKER_ROLE_CONFIG_GROUP, customBrokerRoleConfigGroup);
        stubMetadataStore(EXTERNAL_BROKER_ROLE_CONFIG_GROUP, null, KRAFT);
        stubMetadataStore(BASE_BROKER_ROLE_CONFIG_GROUP, ZOOKEEPER, KRAFT);
        stubMetadataStore(customBrokerRoleConfigGroup, null, KRAFT);

        underTest.alignKafkaBrokerMetadataStore(apiClient, stack);

        verify(configService, never()).modifyRoleConfigGroup(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("alignKafkaBrokerMetadataStore should treat EXTERNAL without a metadata.store config as not KRaft")
    void testAlignKafkaBrokerMetadataStoreWhenExternalHasNoMetadataStoreConfig() throws ApiException {
        stubBrokerRoleConfigGroups(BASE_BROKER_ROLE_CONFIG_GROUP, EXTERNAL_BROKER_ROLE_CONFIG_GROUP);
        stubBrokerRolesInRoleConfigGroups(BASE_BROKER_ROLE_CONFIG_GROUP);
        when(roleConfigGroupsResourceApi.readConfig(STACK_NAME, EXTERNAL_BROKER_ROLE_CONFIG_GROUP, KAFKA_SERVICE_NAME, FULL_VIEW))
                .thenReturn(new ApiConfigList().items(null));
        stubMetadataStore(BASE_BROKER_ROLE_CONFIG_GROUP, ZOOKEEPER, KRAFT);

        underTest.alignKafkaBrokerMetadataStore(apiClient, stack);

        verify(configService, never()).modifyRoleConfigGroup(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("alignKafkaBrokerMetadataStore should not align EXTERNAL when it has Kafka broker roles")
    void testAlignKafkaBrokerMetadataStoreWhenExternalHasRoles() throws ApiException {
        stubBrokerRoleConfigGroups(BASE_BROKER_ROLE_CONFIG_GROUP, EXTERNAL_BROKER_ROLE_CONFIG_GROUP);
        stubBrokerRolesInRoleConfigGroups(BASE_BROKER_ROLE_CONFIG_GROUP, EXTERNAL_BROKER_ROLE_CONFIG_GROUP);

        underTest.alignKafkaBrokerMetadataStore(apiClient, stack);

        verify(roleConfigGroupsResourceApi, never()).readConfig(any(), any(), any(), any());
        verify(configService, never()).modifyRoleConfigGroup(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("alignKafkaBrokerMetadataStore should do nothing when there is a single Kafka broker role config group")
    void testAlignKafkaBrokerMetadataStoreWithSingleBrokerGroup() throws ApiException {
        stubBrokerRoleConfigGroups(EXTERNAL_BROKER_ROLE_CONFIG_GROUP);

        underTest.alignKafkaBrokerMetadataStore(apiClient, stack);

        verify(configService, never()).getRoleConfigGroupNamesWithRoles(any(), any(), any(), any());
        verify(roleConfigGroupsResourceApi, never()).readConfig(any(), any(), any(), any());
        verify(configService, never()).modifyRoleConfigGroup(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("alignKafkaBrokerMetadataStore should do nothing when no Kafka broker role config group is named EXTERNAL")
    void testAlignKafkaBrokerMetadataStoreWithoutExternalBrokerGroup() throws ApiException {
        stubBrokerRoleConfigGroups(BASE_BROKER_ROLE_CONFIG_GROUP, "kafka-KAFKA_BROKER-CUSTOM");

        underTest.alignKafkaBrokerMetadataStore(apiClient, stack);

        verify(configService, never()).getRoleConfigGroupNamesWithRoles(any(), any(), any(), any());
        verify(roleConfigGroupsResourceApi, never()).readConfig(any(), any(), any(), any());
        verify(configService, never()).modifyRoleConfigGroup(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("alignKafkaBrokerMetadataStore should throw ClouderaManagerOperationFailedException when a CM call fails")
    void testAlignKafkaBrokerMetadataStoreWhenApiExceptionOccurs() throws ApiException {
        when(clouderaManagerApiFactory.getRoleConfigGroupsResourceApi(apiClient)).thenReturn(roleConfigGroupsResourceApi);
        when(configService.getRoleConfigGroupList(STACK_NAME, KAFKA_SERVICE_NAME, roleConfigGroupsResourceApi))
                .thenThrow(new ApiException("boom"));

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.alignKafkaBrokerMetadataStore(apiClient, stack));

        assertEquals("boom", exception.getMessage());
        verify(configService, never()).modifyRoleConfigGroup(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("alignKafkaBrokerMetadataStore should throw ClouderaManagerOperationFailedException when the Kafka service is missing")
    void testAlignKafkaBrokerMetadataStoreWhenKafkaServiceNotFound() throws ApiException {
        when(servicesResourceApi.readServices(eq(STACK_NAME), anyString())).thenReturn(new ApiServiceList().items(List.of()));

        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.alignKafkaBrokerMetadataStore(apiClient, stack));

        verify(configService, never()).modifyRoleConfigGroup(any(), any(), any(), any(), any());
    }

    private void stubBrokerRoleConfigGroups(String... brokerRoleConfigGroupNames) throws ApiException {
        when(clouderaManagerApiFactory.getRoleConfigGroupsResourceApi(apiClient)).thenReturn(roleConfigGroupsResourceApi);
        ApiRoleConfigGroupList roleConfigGroups = new ApiRoleConfigGroupList()
                .addItemsItem(new ApiRoleConfigGroup().name("kafka-GATEWAY-BASE").roleType("GATEWAY"));
        Arrays.stream(brokerRoleConfigGroupNames)
                .forEach(name -> roleConfigGroups.addItemsItem(new ApiRoleConfigGroup().name(name).roleType("KAFKA_BROKER")));
        when(configService.getRoleConfigGroupList(STACK_NAME, KAFKA_SERVICE_NAME, roleConfigGroupsResourceApi)).thenReturn(roleConfigGroups);
    }

    private void stubBrokerRolesInRoleConfigGroups(String... roleConfigGroupNames) throws ApiException {
        when(configService.getRoleConfigGroupNamesWithRoles(STACK_NAME, KAFKA_SERVICE_NAME, "KAFKA_BROKER", rolesResourceApi))
                .thenReturn(Set.of(roleConfigGroupNames));
    }

    private void stubMetadataStore(String roleConfigGroupName, String value, String defaultValue) throws ApiException {
        ApiConfig metadataStore = new ApiConfig().name(METADATA_STORE).value(value);
        metadataStore.setDefault(defaultValue);
        ApiConfigList configs = new ApiConfigList()
                .addItemsItem(new ApiConfig().name("ssl_enabled").value("true"))
                .addItemsItem(metadataStore);
        when(roleConfigGroupsResourceApi.readConfig(STACK_NAME, roleConfigGroupName, KAFKA_SERVICE_NAME, FULL_VIEW)).thenReturn(configs);
    }

    @Test
    void testMigrateZookeeperToKraft() throws ApiException {
        ApiCommand migrationCommand = new ApiCommand().id(COMMAND_ID);
        ExtendedPollingResult pollingResult = new ExtendedPollingResult.ExtendedPollingResultBuilder()
                .success()
                .build();

        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.serviceCommandByName(eq(STACK_NAME), eq("KRaftMigrationCommand"),
                eq(KAFKA_SERVICE_NAME))).thenReturn(migrationCommand);
        when(clouderaManagerPollingServiceProvider.startPollingZookeeperToKraftMigration(
                eq(stack), eq(apiClient), eq(COMMAND_ID))).thenReturn(pollingResult);

        underTest.migrateZookeeperToKraft(apiClient, stack);

        verify(servicesResourceApi).serviceCommandByName(eq(STACK_NAME), eq("KRaftMigrationCommand"),
                eq(KAFKA_SERVICE_NAME));
        verify(clouderaManagerPollingServiceProvider).startPollingZookeeperToKraftMigration(
                eq(stack), eq(apiClient), eq(COMMAND_ID));
    }

    @Test
    void testMigrateZookeeperToKraftWhenKafkaServiceNotFound() throws ApiException {
        when(servicesResourceApi.readServices(eq(STACK_NAME), anyString()))
                .thenReturn(new ApiServiceList().items(List.of()));

        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.migrateZookeeperToKraft(apiClient, stack));

        verify(servicesResourceApi, never()).serviceCommandByName(anyString(), anyString(), anyString());
    }

    @Test
    void testMigrateZookeeperToKraftWhenServiceLookupFails() throws ApiException {
        String errorMessage = "CM API unavailable";
        when(servicesResourceApi.readServices(eq(STACK_NAME), anyString()))
                .thenThrow(new ApiException(errorMessage));

        Exception expectedException = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.migrateZookeeperToKraft(apiClient, stack));
        assertEquals(errorMessage, expectedException.getMessage());

        verify(servicesResourceApi, never()).serviceCommandByName(anyString(), anyString(), anyString());
    }

    @Test
    void testMigrateZookeeperToKraftWhenCommandIsAlreadyRunning() throws ApiException, CloudbreakException {
        ApiCommand previousMigrationCommand = new ApiCommand().id(COMMAND_ID).active(true).success(false).canRetry(true);

        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(clouderaManagerApiFactory.getClustersResourceApi(apiClient)).thenReturn(clustersResourceApi);
        when(syncApiCommandRetriever.getCommandId("KRaftMigrationCommand", clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(previousMigrationCommand);

        underTest.migrateZookeeperToKraft(apiClient, stack);

        verifyNoMoreInteractions(clouderaManagerCommandsService);
        verifyNoMoreInteractions(clouderaManagerPollingServiceProvider);
    }

    @Test
    void testMigrateZookeeperToKraftWhenPollingTimeout() throws ApiException {
        ApiCommand migrationCommand = new ApiCommand().id(COMMAND_ID);
        ExtendedPollingResult pollingResult = new ExtendedPollingResult.ExtendedPollingResultBuilder()
                .timeout()
                .build();

        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.serviceCommandByName(eq(STACK_NAME), eq("KRaftMigrationCommand"),
                eq(KAFKA_SERVICE_NAME))).thenReturn(migrationCommand);
        when(clouderaManagerPollingServiceProvider.startPollingZookeeperToKraftMigration(
                eq(stack), eq(apiClient), eq(COMMAND_ID))).thenReturn(pollingResult);

        Exception expectedException = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.migrateZookeeperToKraft(apiClient, stack));
        assertEquals("Timeout during waiting for command API to be available (Zookeeper to KRaft migration)",
                expectedException.getMessage());
    }

    @Test
    void testFinalizeZookeeperToKraftMigration() throws ApiException {
        ApiCommand migrationCommand = new ApiCommand().id(COMMAND_ID);
        ExtendedPollingResult pollingResult = new ExtendedPollingResult.ExtendedPollingResultBuilder()
                .success()
                .build();

        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.serviceCommandByName(eq(STACK_NAME), eq("KRaftFinalizeMigrationCommand"),
                eq(KAFKA_SERVICE_NAME))).thenReturn(migrationCommand);
        when(clouderaManagerPollingServiceProvider.startPollingFinalizeZookeeperToKraftMigration(
                eq(stack), eq(apiClient), eq(COMMAND_ID))).thenReturn(pollingResult);

        underTest.finalizeZookeeperToKraftMigration(apiClient, stack);

        verify(servicesResourceApi).serviceCommandByName(eq(STACK_NAME), eq("KRaftFinalizeMigrationCommand"),
                eq(KAFKA_SERVICE_NAME));
        verify(clouderaManagerPollingServiceProvider).startPollingFinalizeZookeeperToKraftMigration(
                eq(stack), eq(apiClient), eq(COMMAND_ID));
    }

    @Test
    void testFinalizeZookeeperToKraftMigrationWhenPollingTimeout() throws ApiException {
        ApiCommand migrationCommand = new ApiCommand().id(COMMAND_ID);
        ExtendedPollingResult pollingResult = new ExtendedPollingResult.ExtendedPollingResultBuilder()
                .timeout()
                .build();

        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.serviceCommandByName(eq(STACK_NAME), eq("KRaftFinalizeMigrationCommand"),
                eq(KAFKA_SERVICE_NAME))).thenReturn(migrationCommand);
        when(clouderaManagerPollingServiceProvider.startPollingFinalizeZookeeperToKraftMigration(
                eq(stack), eq(apiClient), eq(COMMAND_ID))).thenReturn(pollingResult);

        Exception expectedException = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.finalizeZookeeperToKraftMigration(apiClient, stack));
        assertEquals("Timeout during waiting for command API to be available (Zookeeper to KRaft migration finalization)",
                expectedException.getMessage());
    }

    @Test
    void testRollbackZookeeperToKraftMigration() throws ApiException {
        ApiCommand migrationCommand = new ApiCommand().id(COMMAND_ID);
        ExtendedPollingResult pollingResult = new ExtendedPollingResult.ExtendedPollingResultBuilder()
                .success()
                .build();

        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.serviceCommandByName(eq(STACK_NAME), eq("KRaftRollbackMigrationCommand"),
                eq(KAFKA_SERVICE_NAME))).thenReturn(migrationCommand);
        when(clouderaManagerPollingServiceProvider.startPollingRollbackZookeeperToKraftMigration(
                eq(stack), eq(apiClient), eq(COMMAND_ID))).thenReturn(pollingResult);

        underTest.rollbackZookeeperToKraftMigration(apiClient, stack);

        verify(servicesResourceApi).serviceCommandByName(eq(STACK_NAME), eq("KRaftRollbackMigrationCommand"),
                eq(KAFKA_SERVICE_NAME));
        verify(clouderaManagerPollingServiceProvider).startPollingRollbackZookeeperToKraftMigration(
                eq(stack), eq(apiClient), eq(COMMAND_ID));
    }

    @Test
    void testRollbackZookeeperToKraftMigrationWhenPollingTimeout() throws ApiException {
        ApiCommand migrationCommand = new ApiCommand().id(COMMAND_ID);
        ExtendedPollingResult pollingResult = new ExtendedPollingResult.ExtendedPollingResultBuilder()
                .timeout()
                .build();

        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.serviceCommandByName(eq(STACK_NAME), eq("KRaftRollbackMigrationCommand"),
                eq(KAFKA_SERVICE_NAME))).thenReturn(migrationCommand);
        when(clouderaManagerPollingServiceProvider.startPollingRollbackZookeeperToKraftMigration(
                eq(stack), eq(apiClient), eq(COMMAND_ID))).thenReturn(pollingResult);

        Exception expectedException = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.rollbackZookeeperToKraftMigration(apiClient, stack));
        assertEquals("Timeout during waiting for command API to be available (Zookeeper to KRaft migration rollback)",
                expectedException.getMessage());
    }

    @Test
    @DisplayName("Rollback retries when CM rejects with 'KRaft roles with an unstable state' then succeeds (CB-33722)")
    void testRollbackRetriesOnUnstableRolePrecheckThenSucceeds() throws ApiException {
        ApiCommand rollbackCommand = new ApiCommand().id(COMMAND_ID);
        ExtendedPollingResult success = new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build();

        when(servicesResourceApi.serviceCommandByName(eq(STACK_NAME), eq("KRaftRollbackMigrationCommand"), eq(KAFKA_SERVICE_NAME)))
                .thenReturn(rollbackCommand);
        when(clouderaManagerPollingServiceProvider.startPollingRollbackZookeeperToKraftMigration(eq(stack), eq(apiClient), eq(COMMAND_ID)))
                .thenThrow(new ClouderaManagerOperationFailedException("There are KRaft roles with an unstable state. Ensure that KRaft roles have a "
                        + "running, stopped, failed, or exited state, and then retry."))
                .thenReturn(success);

        underTest.rollbackZookeeperToKraftMigration(apiClient, stack);

        verify(servicesResourceApi, times(2)).serviceCommandByName(eq(STACK_NAME), eq("KRaftRollbackMigrationCommand"), eq(KAFKA_SERVICE_NAME));
        verify(clouderaManagerPollingServiceProvider, times(2)).startPollingRollbackZookeeperToKraftMigration(eq(stack), eq(apiClient), eq(COMMAND_ID));
    }

    @Test
    @DisplayName("Migration does not retry on a 'stale state, revert the configuration changes' rejection (CB-34460: genuine config staleness, not transient)")
    void testMigrateDoesNotRetryOnStaleStatePrecheck() throws ApiException {
        ApiCommand migrationCommand = new ApiCommand().id(COMMAND_ID);

        when(servicesResourceApi.serviceCommandByName(eq(STACK_NAME), eq("KRaftMigrationCommand"), eq(KAFKA_SERVICE_NAME)))
                .thenReturn(migrationCommand);
        when(clouderaManagerPollingServiceProvider.startPollingZookeeperToKraftMigration(eq(stack), eq(apiClient), eq(COMMAND_ID)))
                .thenThrow(new ClouderaManagerOperationFailedException("There are Kafka roles with stale state. Revert the configuration changes, "
                        + "then retry the command."));

        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.migrateZookeeperToKraft(apiClient, stack));

        verify(servicesResourceApi, times(1)).serviceCommandByName(eq(STACK_NAME), eq("KRaftMigrationCommand"), eq(KAFKA_SERVICE_NAME));
        verify(clouderaManagerPollingServiceProvider, times(1)).startPollingZookeeperToKraftMigration(eq(stack), eq(apiClient), eq(COMMAND_ID));
    }

    @Test
    @DisplayName("Migration does not retry on a non-transient command failure")
    void testMigrateDoesNotRetryOnNonTransientFailure() throws ApiException {
        ApiCommand migrationCommand = new ApiCommand().id(COMMAND_ID);

        when(servicesResourceApi.serviceCommandByName(eq(STACK_NAME), eq("KRaftMigrationCommand"), eq(KAFKA_SERVICE_NAME)))
                .thenReturn(migrationCommand);
        when(clouderaManagerPollingServiceProvider.startPollingZookeeperToKraftMigration(eq(stack), eq(apiClient), eq(COMMAND_ID)))
                .thenThrow(new ClouderaManagerOperationFailedException("Command KRaftMigrationCommand failed for an unrelated reason."));

        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.migrateZookeeperToKraft(apiClient, stack));

        verify(servicesResourceApi, times(1)).serviceCommandByName(eq(STACK_NAME), eq("KRaftMigrationCommand"), eq(KAFKA_SERVICE_NAME));
        verify(clouderaManagerPollingServiceProvider, times(1)).startPollingZookeeperToKraftMigration(eq(stack), eq(apiClient), eq(COMMAND_ID));
    }

    @Test
    @DisplayName("Migration stops retrying after exhausting the configured attempts")
    void testMigrateStopsRetryingAfterExhaustingAttempts() throws ApiException {
        ApiCommand migrationCommand = new ApiCommand().id(COMMAND_ID);

        when(servicesResourceApi.serviceCommandByName(eq(STACK_NAME), eq("KRaftMigrationCommand"), eq(KAFKA_SERVICE_NAME)))
                .thenReturn(migrationCommand);
        when(clouderaManagerPollingServiceProvider.startPollingZookeeperToKraftMigration(eq(stack), eq(apiClient), eq(COMMAND_ID)))
                .thenThrow(new ClouderaManagerOperationFailedException("There are KRaft roles with an unstable state. Ensure that KRaft roles have a "
                        + "running, stopped, failed, or exited state, and then retry."));

        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.migrateZookeeperToKraft(apiClient, stack));

        // transientPrecheckRetryCount=2 -> 3 total attempts
        verify(servicesResourceApi, times(3)).serviceCommandByName(eq(STACK_NAME), eq("KRaftMigrationCommand"), eq(KAFKA_SERVICE_NAME));
        verify(clouderaManagerPollingServiceProvider, times(3)).startPollingZookeeperToKraftMigration(eq(stack), eq(apiClient), eq(COMMAND_ID));
    }

    @Test
    @DisplayName("Rollback waits for transitioning KRaft roles to settle before issuing the command (CB-33722)")
    void testRollbackWaitsForTransitioningRolesToSettle() throws ApiException {
        ApiCommand rollbackCommand = new ApiCommand().id(COMMAND_ID);
        ExtendedPollingResult success = new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build();

        when(rolesResourceApi.readRoles(eq(STACK_NAME), eq(KAFKA_SERVICE_NAME), eq("type==KRAFT"), anyString()))
                .thenReturn(new ApiRoleList().items(List.of(new ApiRole().roleState(ApiRoleState.STARTING))))
                .thenReturn(new ApiRoleList().items(List.of(new ApiRole().roleState(ApiRoleState.STARTED))));
        when(servicesResourceApi.serviceCommandByName(eq(STACK_NAME), eq("KRaftRollbackMigrationCommand"), eq(KAFKA_SERVICE_NAME)))
                .thenReturn(rollbackCommand);
        when(clouderaManagerPollingServiceProvider.startPollingRollbackZookeeperToKraftMigration(eq(stack), eq(apiClient), eq(COMMAND_ID)))
                .thenReturn(success);

        underTest.rollbackZookeeperToKraftMigration(apiClient, stack);

        verify(rolesResourceApi, times(2)).readRoles(eq(STACK_NAME), eq(KAFKA_SERVICE_NAME), eq("type==KRAFT"), anyString());
        verify(servicesResourceApi, times(1)).serviceCommandByName(eq(STACK_NAME), eq("KRaftRollbackMigrationCommand"), eq(KAFKA_SERVICE_NAME));
    }

    @Test
    @DisplayName("Rollback fails when Kafka roles do not stabilize within the wait window (CB-33722)")
    void testRollbackFailsWhenRolesDoNotStabilizeWithinWaitWindow() throws ApiException {
        when(rolesResourceApi.readRoles(eq(STACK_NAME), eq(KAFKA_SERVICE_NAME), eq("type==KRAFT"), anyString()))
                .thenReturn(new ApiRoleList().items(List.of(new ApiRole().roleState(ApiRoleState.STARTING))));

        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.rollbackZookeeperToKraftMigration(apiClient, stack));

        verify(servicesResourceApi, never()).serviceCommandByName(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("Rollback waits for an in-flight KRaftMigrationCommand to finish before issuing the command (CB-33722)")
    void testRollbackWaitsForActiveMigrationCommandToFinish() throws ApiException, CloudbreakException {
        long migrationCommandId = 99L;
        ApiCommand rollbackCommand = new ApiCommand().id(COMMAND_ID);
        ExtendedPollingResult success = new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build();

        when(servicesResourceApi.serviceCommandByName(eq(STACK_NAME), eq("KRaftRollbackMigrationCommand"), eq(KAFKA_SERVICE_NAME)))
                .thenReturn(rollbackCommand);
        when(clouderaManagerPollingServiceProvider.startPollingRollbackZookeeperToKraftMigration(eq(stack), eq(apiClient), eq(COMMAND_ID)))
                .thenReturn(success);
        when(syncApiCommandRetriever.getCommandId("KRaftRollbackMigrationCommand", clustersResourceApi, stack)).thenReturn(Optional.empty());
        when(syncApiCommandRetriever.getCommandId("KRaftMigrationCommand", clustersResourceApi, stack)).thenReturn(Optional.of(migrationCommandId));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, migrationCommandId))
                .thenReturn(new ApiCommand().id(migrationCommandId).active(true))
                .thenReturn(new ApiCommand().id(migrationCommandId).active(false));

        underTest.rollbackZookeeperToKraftMigration(apiClient, stack);

        verify(clouderaManagerCommandsService, times(2)).getApiCommand(apiClient, migrationCommandId);
        verify(servicesResourceApi, times(1)).serviceCommandByName(eq(STACK_NAME), eq("KRaftRollbackMigrationCommand"), eq(KAFKA_SERVICE_NAME));
    }

    @Test
    @DisplayName("installKraftAsStopped should create KRaft role per Zookeeper host")
    void installKraftAsStoppedCreatesKraftRolePerZookeeperHost() throws Exception {
        stubKafkaAndZookeeperServices("kafka-1", "zookeeper-1");

        ApiHostRef h1 = new ApiHostRef().hostname("host-1.example");
        ApiHostRef h2 = new ApiHostRef().hostname("host-2.example");
        when(rolesResourceApi.readRoles(eq(STACK_NAME), eq("zookeeper-1"), isNull(), anyString()))
                .thenReturn(new ApiRoleList().items(List.of(
                        new ApiRole().hostRef(h1),
                        new ApiRole().hostRef(h2)
                )));
        when(rolesResourceApi.readRoles(eq(STACK_NAME), eq("kafka-1"), eq("type==KRAFT"), anyString()))
                .thenReturn(new ApiRoleList().items(List.of()));

        underTest.installKraftAsStopped(apiClient, stack);

        ArgumentCaptor<ApiRoleList> roleListCaptor = ArgumentCaptor.forClass(ApiRoleList.class);
        verify(rolesResourceApi).createRoles(eq(STACK_NAME), eq("kafka-1"), roleListCaptor.capture());

        ApiRoleList created = roleListCaptor.getValue();
        assertThat(created).isNotNull();
        assertThat(created.getItems()).hasSize(2);

        ApiRole r1 = created.getItems().get(0);
        assertEquals(KRAFT_ROLE_TYPE, r1.getType());
        assertEquals(ApiRoleState.STOPPED, r1.getRoleState());
        assertEquals("host-1.example", r1.getHostRef().getHostname());
        assertEquals(STACK_NAME, r1.getServiceRef().getClusterName());
        assertEquals("kafka-1", r1.getServiceRef().getServiceName());

        ApiRole r2 = created.getItems().get(1);
        assertEquals(KRAFT_ROLE_TYPE, r2.getType());
        assertEquals(ApiRoleState.STOPPED, r2.getRoleState());
        assertEquals("host-2.example", r2.getHostRef().getHostname());
        assertEquals(STACK_NAME, r2.getServiceRef().getClusterName());
        assertEquals("kafka-1", r2.getServiceRef().getServiceName());
    }

    @Test
    @DisplayName("installKraftAsStopped should fail when Kafka service is missing")
    void installKraftAsStoppedWhenKafkaMissing() throws ApiException {
        when(servicesResourceApi.readServices(eq(STACK_NAME), anyString()))
                .thenReturn(new ApiServiceList().items(List.of()));

        CloudbreakException ex = assertThrows(CloudbreakException.class, () -> underTest.installKraftAsStopped(apiClient, stack));

        assertThat(ex.getCause()).isInstanceOf(ClouderaManagerOperationFailedException.class);
        assertEquals("Service of type: KAFKA is not found", ex.getCause().getMessage());
    }

    @Test
    @DisplayName("installKraftAsStopped should fail when Zookeeper service is missing")
    void installKraftAsStoppedZookeeperMissing() throws ApiException {
        when(servicesResourceApi.readServices(eq(STACK_NAME), anyString()))
                .thenReturn(kafkaServiceList("kafka-1"));

        CloudbreakException ex = assertThrows(CloudbreakException.class, () -> underTest.installKraftAsStopped(apiClient, stack));

        assertThat(ex.getCause()).isInstanceOf(ClouderaManagerOperationFailedException.class);
        assertEquals("Service of type: ZOOKEEPER is not found", ex.getCause().getMessage());
    }

    @Test
    @DisplayName("installKraftAsStopped should not create KRaft role when no Zookeeper hosts are present")
    void installKraftAsStoppedNoZookeeperHosts() throws Exception {
        stubKafkaAndZookeeperServices("kafka-1", "zookeeper-1");

        when(rolesResourceApi.readRoles(eq(STACK_NAME), eq("zookeeper-1"), isNull(), anyString()))
                .thenReturn(new ApiRoleList().items(List.of()));

        underTest.installKraftAsStopped(apiClient, stack);

        verify(rolesResourceApi, never()).readRoles(eq(STACK_NAME), eq("kafka-1"), eq("type==KRAFT"), anyString());
        verify(rolesResourceApi, never()).createRoles(anyString(), anyString(), any(ApiRoleList.class));
    }

    @Test
    @DisplayName("installKraftAsStopped should skip KRaft role creation when roles already exist on all Zookeeper hosts")
    void installKraftAsStoppedSkipsWhenKraftRolesAlreadyExist() throws Exception {
        stubKafkaAndZookeeperServices("kafka-1", "zookeeper-1");

        ApiHostRef h1 = new ApiHostRef().hostname("host-1.example");
        ApiHostRef h2 = new ApiHostRef().hostname("host-2.example");
        when(rolesResourceApi.readRoles(eq(STACK_NAME), eq("zookeeper-1"), isNull(), anyString()))
                .thenReturn(new ApiRoleList().items(List.of(
                        new ApiRole().hostRef(h1),
                        new ApiRole().hostRef(h2)
                )));
        when(rolesResourceApi.readRoles(eq(STACK_NAME), eq("kafka-1"), eq("type==KRAFT"), anyString()))
                .thenReturn(new ApiRoleList().items(List.of(
                        new ApiRole().type(KRAFT_ROLE_TYPE).hostRef(h1),
                        new ApiRole().type(KRAFT_ROLE_TYPE).hostRef(h2)
                )));

        underTest.installKraftAsStopped(apiClient, stack);

        verify(rolesResourceApi, never()).createRoles(anyString(), anyString(), any(ApiRoleList.class));
    }

    @Test
    @DisplayName("installKraftAsStopped should create KRaft role only on hosts missing an existing KRaft role")
    void installKraftAsStoppedCreatesOnlyMissingKraftRoles() throws Exception {
        stubKafkaAndZookeeperServices("kafka-1", "zookeeper-1");

        ApiHostRef h1 = new ApiHostRef().hostname("host-1.example");
        ApiHostRef h2 = new ApiHostRef().hostname("host-2.example");
        when(rolesResourceApi.readRoles(eq(STACK_NAME), eq("zookeeper-1"), isNull(), anyString()))
                .thenReturn(new ApiRoleList().items(List.of(
                        new ApiRole().hostRef(h1),
                        new ApiRole().hostRef(h2)
                )));
        when(rolesResourceApi.readRoles(eq(STACK_NAME), eq("kafka-1"), eq("type==KRAFT"), anyString()))
                .thenReturn(new ApiRoleList().items(List.of(
                        new ApiRole().type(KRAFT_ROLE_TYPE).hostRef(h1)
                )));

        underTest.installKraftAsStopped(apiClient, stack);

        ArgumentCaptor<ApiRoleList> roleListCaptor = ArgumentCaptor.forClass(ApiRoleList.class);
        verify(rolesResourceApi).createRoles(eq(STACK_NAME), eq("kafka-1"), roleListCaptor.capture());
        assertThat(roleListCaptor.getValue().getItems()).hasSize(1);
        assertEquals("host-2.example", roleListCaptor.getValue().getItems().get(0).getHostRef().getHostname());
    }

    @Test
    @DisplayName("installKraftAsStopped should throw CloudbreakException when readRoles throws ApiException")
    void installKraftAsStoppedReadRolesThrowsApiException() throws Exception {
        stubKafkaAndZookeeperServices("kafka-1", "zookeeper-1");

        ApiException apiException = new ApiException("boom");
        when(rolesResourceApi.readRoles(eq(STACK_NAME), eq("zookeeper-1"), isNull(), anyString())).thenThrow(apiException);

        CloudbreakException ex = assertThrows(CloudbreakException.class, () -> underTest.installKraftAsStopped(apiClient, stack));
        assertThat(ex.getCause()).isSameAs(apiException);
    }

    @Test
    @DisplayName("installKraftAsStopped should throw CloudbreakException when createRoles throws ApiException")
    void installKraftAsStoppedCreateRolesThrowsApiException() throws Exception {
        stubKafkaAndZookeeperServices("kafka-1", "zookeeper-1");

        ApiHostRef h1 = new ApiHostRef().hostname("host-1.example");
        when(rolesResourceApi.readRoles(eq(STACK_NAME), eq("zookeeper-1"), isNull(), anyString()))
                .thenReturn(new ApiRoleList().items(List.of(new ApiRole().hostRef(h1))));
        when(rolesResourceApi.readRoles(eq(STACK_NAME), eq("kafka-1"), eq("type==KRAFT"), anyString()))
                .thenReturn(new ApiRoleList().items(List.of()));

        ApiException apiException = new ApiException("boom");
        when(rolesResourceApi.createRoles(eq(STACK_NAME), eq("kafka-1"), any(ApiRoleList.class))).thenThrow(apiException);

        CloudbreakException ex = assertThrows(CloudbreakException.class, () -> underTest.installKraftAsStopped(apiClient, stack));
        assertThat(ex.getCause()).isSameAs(apiException);
    }
}
