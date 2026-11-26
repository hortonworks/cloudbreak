package com.sequenceiq.cloudbreak.cm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.cloudera.api.swagger.ClouderaManagerResourceApi;
import com.cloudera.api.swagger.RoleConfigGroupsResourceApi;
import com.cloudera.api.swagger.RolesResourceApi;
import com.cloudera.api.swagger.ServicesResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiConfig;
import com.cloudera.api.swagger.model.ApiConfigList;
import com.cloudera.api.swagger.model.ApiRoleConfigGroup;
import com.cloudera.api.swagger.model.ApiRoleConfigGroupList;
import com.sequenceiq.cloudbreak.client.HttpClientConfig;
import com.sequenceiq.cloudbreak.cluster.service.ClusterClientInitException;
import com.sequenceiq.cloudbreak.cluster.status.KraftMigrationStatus;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerApiClientProvider;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerClientInitException;
import com.sequenceiq.cloudbreak.cm.client.retry.ClouderaManagerApiFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.cluster.Cluster;

@ExtendWith(MockitoExtension.class)
public class ClouderaManagerClusterKraftMigrationStatusServiceTest {

    private static final String CLUSTER_NAME = "clusterName";

    private static final String SERVICE_NAME = "kafka";

    private static final String BASE_BROKER_ROLE_CONFIG_GROUP = "kafka-KAFKA_BROKER-BASE";

    private static final String EXTERNAL_BROKER_ROLE_CONFIG_GROUP = "kafka-KAFKA_BROKER-EXTERNAL";

    private static final String MIGRATION_ENABLED_CONFIG = "zookeeper.metadata.migration.enable=true";

    private final HttpClientConfig clientConfig = new HttpClientConfig("1.2.3.4", null, null, null);

    @Mock
    private ApiClient client;

    @Mock
    private ClouderaManagerApiFactory clouderaManagerApiFactory;

    @Mock
    private ClouderaManagerApiClientProvider clouderaManagerApiClientProvider;

    @Mock
    private ClouderaManagerResourceApi clouderaManagerResourceApi;

    @Mock
    private ServicesResourceApi servicesResourceApi;

    @Mock
    private RoleConfigGroupsResourceApi roleConfigGroupsResourceApi;

    @Mock
    private RolesResourceApi rolesResourceApi;

    @Mock
    private ClouderaManagerConfigService configService;

    private ClouderaManagerClusterKraftMigrationStatusService subject;

    @BeforeEach
    public void init() throws ClouderaManagerClientInitException, ClusterClientInitException {
        Cluster cluster = new Cluster();
        cluster.setName(CLUSTER_NAME);
        Stack stack = new Stack();
        stack.setName(CLUSTER_NAME);
        stack.setCluster(cluster);

        subject = new ClouderaManagerClusterKraftMigrationStatusService(stack, clientConfig);
        ReflectionTestUtils.setField(subject, "clouderaManagerApiClientProvider", clouderaManagerApiClientProvider);
        ReflectionTestUtils.setField(subject, "clouderaManagerApiFactory", clouderaManagerApiFactory);
        ReflectionTestUtils.setField(subject, "configService", configService);
        when(clouderaManagerApiClientProvider.getV31Client(stack.getGatewayPort(), cluster.getCloudbreakClusterManagerUser(),
                cluster.getPassword(), clientConfig)).thenReturn(client);
        lenient().when(clouderaManagerApiFactory.getClouderaManagerResourceApi(client)).thenReturn(clouderaManagerResourceApi);
        lenient().when(clouderaManagerApiFactory.getServicesResourceApi(client)).thenReturn(servicesResourceApi);
        lenient().when(clouderaManagerApiFactory.getRoleConfigGroupsResourceApi(client)).thenReturn(roleConfigGroupsResourceApi);
        lenient().when(clouderaManagerApiFactory.getRolesResourceApi(client)).thenReturn(rolesResourceApi);
        subject.initApiClient();
    }

    @ParameterizedTest
    @MethodSource("testGetKraftMigrationStatusParameters")
    void testGetKraftMigrationStatus(String metadataStore,
            String kafkaBrokerSafetyValve,
            String kraftSafetyValve,
            KraftMigrationStatus expectedStatus) throws ApiException {
        String serviceName = "serviceName";
        String kraftRoleConfigGroupName = "kraftRoleConfigGroupName";
        String kafkaRoleConfigGroupName = "kafkaRoleConfigGroupName";

        when(configService.getServiceName(CLUSTER_NAME, "KAFKA", servicesResourceApi)).thenReturn(Optional.of(serviceName));

        ApiConfigList kraftConfigList = new ApiConfigList();
        kraftConfigList.addItemsItem(apiConfig("kraft.properties_role_safety_valve", kraftSafetyValve));

        ApiConfigList kafkaConfigList = new ApiConfigList();
        kafkaConfigList.addItemsItem(apiConfig("metadata.store", metadataStore));
        kafkaConfigList.addItemsItem(apiConfig("kafka.properties_role_safety_valve", kafkaBrokerSafetyValve));

        ApiRoleConfigGroupList apiRoleConfigGroupList = new ApiRoleConfigGroupList()
                .addItemsItem(new ApiRoleConfigGroup().roleType("KRAFT").name(kraftRoleConfigGroupName).config(kraftConfigList))
                .addItemsItem(new ApiRoleConfigGroup().roleType("KAFKA_BROKER").name(kafkaRoleConfigGroupName).config(kafkaConfigList));
        when(configService.getRoleConfigGroupList(CLUSTER_NAME, serviceName, roleConfigGroupsResourceApi))
                .thenReturn(apiRoleConfigGroupList);

        assertEquals(expectedStatus, subject.getKraftMigrationStatus());
        verify(configService, never()).getRoleConfigGroupNamesWithRoles(any(), any(), any(), any());
    }

    @Test
    void testGetKraftMigrationStatusReadsTheBrokerGroupWithRolesWhenTheEmptyExternalGroupIsReturnedFirst() throws ApiException {
        stubBrokerRoleConfigGroups("",
                brokerRoleConfigGroup(EXTERNAL_BROKER_ROLE_CONFIG_GROUP, "KRaft", ""),
                brokerRoleConfigGroup(BASE_BROKER_ROLE_CONFIG_GROUP, "Zookeeper", ""));
        when(configService.getRoleConfigGroupNamesWithRoles(CLUSTER_NAME, SERVICE_NAME, "KAFKA_BROKER", rolesResourceApi))
                .thenReturn(Set.of(BASE_BROKER_ROLE_CONFIG_GROUP));

        assertEquals(KraftMigrationStatus.ZOOKEEPER_INSTALLED, subject.getKraftMigrationStatus());
    }

    @Test
    void testGetKraftMigrationStatusReadsTheMigratedBrokerGroupWithRolesWhenTheEmptyExternalGroupIsReturnedFirst() throws ApiException {
        stubBrokerRoleConfigGroups(MIGRATION_ENABLED_CONFIG,
                brokerRoleConfigGroup(EXTERNAL_BROKER_ROLE_CONFIG_GROUP, null, null),
                brokerRoleConfigGroup(BASE_BROKER_ROLE_CONFIG_GROUP, "KRaft", MIGRATION_ENABLED_CONFIG));
        when(configService.getRoleConfigGroupNamesWithRoles(CLUSTER_NAME, SERVICE_NAME, "KAFKA_BROKER", rolesResourceApi))
                .thenReturn(Set.of(BASE_BROKER_ROLE_CONFIG_GROUP));

        assertEquals(KraftMigrationStatus.BROKERS_IN_KRAFT, subject.getKraftMigrationStatus());
    }

    @Test
    void testGetKraftMigrationStatusReadsTheFirstBrokerGroupWhenNoneHasRoles() throws ApiException {
        stubBrokerRoleConfigGroups("",
                brokerRoleConfigGroup(EXTERNAL_BROKER_ROLE_CONFIG_GROUP, "KRaft", ""),
                brokerRoleConfigGroup(BASE_BROKER_ROLE_CONFIG_GROUP, "Zookeeper", ""));
        when(configService.getRoleConfigGroupNamesWithRoles(CLUSTER_NAME, SERVICE_NAME, "KAFKA_BROKER", rolesResourceApi)).thenReturn(Set.of());

        assertEquals(KraftMigrationStatus.KRAFT_INSTALLED, subject.getKraftMigrationStatus());
    }

    @Test
    void testGetKraftMigrationStatusWhenServiceNameNotFound() {
        when(configService.getServiceName(CLUSTER_NAME, "KAFKA", servicesResourceApi)).thenReturn(Optional.empty());

        Exception expectedException = assertThrows(ClouderaManagerOperationFailedException.class, () -> subject.getKraftMigrationStatus());
        assertEquals("Failed to get KRaft migration status. No KAFKA service type found for cluster " + CLUSTER_NAME, expectedException.getMessage());
    }

    @Test
    void testGetKraftMigrationStatusWhenApiExceptionOccurs() throws ApiException {
        String serviceName = "serviceName";
        String kraftRoleConfigGroupName = "kraftRoleConfigGroupName";
        String kafkaRoleConfigGroupName = "kafkaRoleConfigGroupName";

        when(configService.getServiceName(CLUSTER_NAME, "KAFKA", servicesResourceApi)).thenReturn(Optional.of(serviceName));
        when(configService.getRoleConfigGroupList(CLUSTER_NAME, serviceName, roleConfigGroupsResourceApi))
                .thenThrow(ApiException.class);

        Exception expectedException = assertThrows(ClouderaManagerOperationFailedException.class, () -> subject.getKraftMigrationStatus());
        assertEquals("Exception occurred while retrieving KRaft migration status", expectedException.getMessage());
    }

    private static Stream<Arguments> testGetKraftMigrationStatusParameters() {
        String migrationEnabledConfig = "zookeeper.metadata.migration.enable=true";

        return Stream.of(
                Arguments.of("Zookeeper", "", "", KraftMigrationStatus.ZOOKEEPER_INSTALLED),
                Arguments.of("Zookeeper", "", migrationEnabledConfig, KraftMigrationStatus.PRE_MIGRATION),
                Arguments.of("Zookeeper", migrationEnabledConfig, migrationEnabledConfig, KraftMigrationStatus.BROKERS_IN_MIGRATION),
                Arguments.of("KRaft", migrationEnabledConfig, migrationEnabledConfig, KraftMigrationStatus.BROKERS_IN_KRAFT),
                Arguments.of("KRaft", "", "", KraftMigrationStatus.KRAFT_INSTALLED)
        );
    }

    private void stubBrokerRoleConfigGroups(String kraftSafetyValve, ApiRoleConfigGroup... brokerRoleConfigGroups) throws ApiException {
        when(configService.getServiceName(CLUSTER_NAME, "KAFKA", servicesResourceApi)).thenReturn(Optional.of(SERVICE_NAME));
        ApiRoleConfigGroupList roleConfigGroupList = new ApiRoleConfigGroupList().addItemsItem(new ApiRoleConfigGroup().roleType("KRAFT")
                .name("kafka-KRAFT-BASE").config(new ApiConfigList().addItemsItem(apiConfig("kraft.properties_role_safety_valve", kraftSafetyValve))));
        Arrays.stream(brokerRoleConfigGroups).forEach(roleConfigGroupList::addItemsItem);
        when(configService.getRoleConfigGroupList(CLUSTER_NAME, SERVICE_NAME, roleConfigGroupsResourceApi)).thenReturn(roleConfigGroupList);
    }

    private ApiRoleConfigGroup brokerRoleConfigGroup(String name, String metadataStore, String safetyValve) {
        ApiConfigList configs = new ApiConfigList();
        if (metadataStore != null) {
            configs.addItemsItem(apiConfig("metadata.store", metadataStore));
        }
        if (safetyValve != null) {
            configs.addItemsItem(apiConfig("kafka.properties_role_safety_valve", safetyValve));
        }
        return new ApiRoleConfigGroup().roleType("KAFKA_BROKER").name(name).config(configs);
    }

    private ApiConfig apiConfig(String key, String value) {
        return new ApiConfig().name(key).value(value);
    }
}

