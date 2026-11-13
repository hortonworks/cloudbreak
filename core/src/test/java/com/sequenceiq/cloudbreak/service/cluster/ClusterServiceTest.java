package com.sequenceiq.cloudbreak.service.cluster;

import static com.sequenceiq.cloudbreak.common.type.HealthCheckResult.HEALTHY;
import static com.sequenceiq.cloudbreak.common.type.HealthCheckResult.UNHEALTHY;
import static com.sequenceiq.common.api.type.CertExpirationState.HOST_CERT_EXPIRING;
import static com.sequenceiq.common.api.type.CertExpirationState.VALID;
import static com.sequenceiq.common.api.type.ConfigStalenessState.RESTART_IN_PROGRESS;
import static com.sequenceiq.common.api.type.ConfigStalenessState.STALE;
import static com.sequenceiq.common.api.type.ConfigStalenessState.UP_TO_DATE;
import static java.util.Collections.emptySet;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.google.common.collect.Sets;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus;
import com.sequenceiq.cloudbreak.cloud.model.HostName;
import com.sequenceiq.cloudbreak.cluster.api.ClusterApi;
import com.sequenceiq.cloudbreak.cluster.api.ClusterModificationService;
import com.sequenceiq.cloudbreak.cluster.api.ClusterStatusService;
import com.sequenceiq.cloudbreak.cluster.status.ExtendedHostStatuses;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.service.TransactionService;
import com.sequenceiq.cloudbreak.common.type.HealthCheck;
import com.sequenceiq.cloudbreak.common.type.HealthCheckResult;
import com.sequenceiq.cloudbreak.common.type.HealthCheckType;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.cluster.Cluster;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceMetaData;
import com.sequenceiq.cloudbreak.dto.DatabaseSslDetails;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.dto.StackDtoDelegate;
import com.sequenceiq.cloudbreak.event.ResourceEvent;
import com.sequenceiq.cloudbreak.message.CloudbreakMessagesService;
import com.sequenceiq.cloudbreak.repository.cluster.ClusterRepository;
import com.sequenceiq.cloudbreak.service.hostgroup.HostGroupService;
import com.sequenceiq.cloudbreak.service.stack.InstanceMetaDataService;
import com.sequenceiq.cloudbreak.service.stack.RuntimeVersionService;
import com.sequenceiq.cloudbreak.service.stack.StackDtoService;
import com.sequenceiq.cloudbreak.structuredevent.event.CloudbreakEventService;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;
import com.sequenceiq.common.api.type.CertExpirationState;
import com.sequenceiq.common.api.type.ConfigStalenessState;

@ExtendWith(MockitoExtension.class)
class ClusterServiceTest {

    private static final long STACK_ID = 1L;

    private static final long CLUSTER_ID = 12L;

    private static final String STATUS_REASON_SERVER = "statusReasonFromServer";

    private static final String STATUS_REASON_ORIGINAL = "statusReasonOriginal";

    private static final String FQDN1 = "hostname1";

    private static final String INSTANCE_INSTANCE_ID = "instance1";

    private static final Long INSTANCE_ID = 1L;

    private static final String CLUSTER_NAME = "test-cluster-name";

    private static final String RANGER_RAZ = "RANGER_RAZ";

    @Mock
    private StackDtoService stackDtoService;

    @Mock
    private ClusterApiConnectors clusterApiConnectors;

    @Mock
    private InstanceMetaDataService instanceMetaDataService;

    @Mock
    private HostGroupService hostGroupService;

    @Mock
    private ClusterRepository repository;

    @Mock
    private CloudbreakEventService eventService;

    @Mock
    private CloudbreakMessagesService messagesService;

    @Mock
    private TransactionService transactionService;

    @Mock
    private RuntimeVersionService runtimeVersionService;

    @InjectMocks
    private ClusterService underTest;

    static Object[][] updateClusterCertExpirationStateScenarios() {
        return new Object[][]{
                // name, currentState, currentDetails, hostCertificateExpiring, stateChanged, newState, incomingDetails
                {"Change from valid to expiring", VALID, null, Boolean.TRUE, Boolean.TRUE, HOST_CERT_EXPIRING,
                        "Certificate of Cloudera Manager Agent will expire within 364 days. Warning threshold: 366."},
                {"Change from expiring to valid", HOST_CERT_EXPIRING, "old details", Boolean.FALSE, Boolean.TRUE, VALID, ""},
                {"No change when valid", VALID, null, Boolean.FALSE, Boolean.FALSE, null, ""},
                {"Update message when already expiring and details changed", HOST_CERT_EXPIRING,
                        "Certificate of Cloudera Manager Agent will expire within 364 days. Warning threshold: 366.",
                        Boolean.TRUE, Boolean.TRUE, HOST_CERT_EXPIRING,
                        "Certificate of Cloudera Manager Agent will expire within 363 days. Warning threshold: 366."},
                // When certs are still expiring and the message has not changed, no update should happen.
                {"No change when already expiring and details unchanged", HOST_CERT_EXPIRING,
                        "Certificate of Cloudera Manager Agent will expire within 363 days. Warning threshold: 366.",
                        Boolean.TRUE, Boolean.FALSE, null,
                        "Certificate of Cloudera Manager Agent will expire within 363 days. Warning threshold: 366."}
        };
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("updateClusterCertExpirationStateScenarios")
    public void testUpdateClusterCertExpirationState(String name, CertExpirationState current, String currentDetails, Boolean hostCertificateExpiring,
            Boolean stateChanged, CertExpirationState newState, String incomingDetails) {
        Cluster cluster = new Cluster();
        cluster.setId(1L);
        cluster.setCertExpirationState(current);
        cluster.setCertExpirationDetails(currentDetails);

        underTest.updateClusterCertExpirationState(cluster, hostCertificateExpiring, incomingDetails);

        if (stateChanged) {
            verify(repository, times(1)).updateCertExpirationState(cluster.getId(), newState, incomingDetails);
        } else {
            verifyNoInteractions(repository);
        }
    }

    static Object[][] updateClusterMetadataScenarios() {
        return new Object[][]{
                {"CM returns HEALTHY", HEALTHY, InstanceStatus.SERVICES_HEALTHY, "", 1},
                {"CM returns UNHEALTHY", UNHEALTHY, InstanceStatus.SERVICES_UNHEALTHY, STATUS_REASON_SERVER, 1},
                {"CM returns no data for the host", null, InstanceStatus.SERVICES_RUNNING, STATUS_REASON_ORIGINAL, 0},
        };
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("updateClusterConfigurationStalenessScenarios")
    public void testUpdateClusterConfigurationStaleness(String name, ConfigStalenessState current, Boolean configStaleness, Boolean stateChanged,
            ConfigStalenessState newState, String configStalenessDetails) {
        Cluster cluster = new Cluster();
        cluster.setId(1L);
        cluster.setConfigStalenessState(current);

        underTest.updateClusterConfigurationStaleness(cluster, configStaleness, configStalenessDetails);

        if (stateChanged) {
            verify(repository, times(1)).updateConfigStalenessState(cluster.getId(), newState, configStalenessDetails);
        } else {
            verifyNoInteractions(repository);
        }
    }

    static Object[][] updateClusterConfigurationStalenessScenarios() {
        return new Object[][]{
                {"Change from fresh to stale", UP_TO_DATE, Boolean.TRUE, Boolean.TRUE, STALE, "There are services with stale configuration: ranger"},
                {"Change from stale to fresh", STALE, Boolean.FALSE, Boolean.TRUE, UP_TO_DATE, ""},
                {"No change when fresh", UP_TO_DATE, Boolean.FALSE, Boolean.FALSE, null, ""},
                {"No change when stale", STALE, Boolean.TRUE, Boolean.FALSE, null, ""}
        };
    }

    @Test
    void testUpdateClusterConfigurationStalenessByStackId() {
        Stack stack = mock(Stack.class);
        when(stack.getClusterId()).thenReturn(CLUSTER_ID);
        when(stackDtoService.getStackReferenceById(STACK_ID)).thenReturn(stack);

        underTest.updateClusterConfigurationStalenessByStackId(STACK_ID, RESTART_IN_PROGRESS, "Restart in progress");

        verify(repository, times(1)).updateConfigStalenessState(CLUSTER_ID, RESTART_IN_PROGRESS, "Restart in progress");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("updateClusterMetadataScenarios")
    public void testUpdateClusterMetadataWhenCmReachable(
            String name, HealthCheckResult healthCheckResult, InstanceStatus expectedInstanceStatus, String expectedStatusReason, int expectedCount) {
        when(runtimeVersionService.getRuntimeVersion(anyLong())).thenReturn(Optional.of("7.2.11"));
        StackDto stack = setupStack(STACK_ID);
        setupClusterApi(healthCheckResult, expectedStatusReason);
        setupInstanceMetadata(stack);

        underTest.updateClusterMetadata(STACK_ID);

        if (expectedInstanceStatus == InstanceStatus.SERVICES_HEALTHY) {
            ArgumentCaptor<List<Long>> captor = ArgumentCaptor.forClass(List.class);
            verify(instanceMetaDataService).updateInstanceStatuses(captor.capture(), eq(expectedInstanceStatus), any());
            assertEquals(INSTANCE_ID, captor.getValue().getFirst());
        } else {
            ArgumentCaptor<InstanceMetadataView> captor = ArgumentCaptor.forClass(InstanceMetadataView.class);
            verify(instanceMetaDataService, times(expectedCount)).updateInstanceStatus(captor.capture(), eq(expectedInstanceStatus), eq(expectedStatusReason));
            if (expectedCount > 0) {
                assertEquals(FQDN1, captor.getValue().getDiscoveryFQDN());
            }
        }
    }

    @Test
    void testIsRangerRazEnabledOnClusterReturnsTrueWhenCmIsRunning() {
        StackDto stack = setupStack(STACK_ID);
        ClusterApi clusterApi = mock(ClusterApi.class);
        ClusterStatusService clusterStatusService = mock(ClusterStatusService.class);
        ClusterModificationService clusterModificationService = mock(ClusterModificationService.class);
        when(clusterApiConnectors.getConnector(stack)).thenReturn(clusterApi);
        when(clusterApi.clusterStatusService()).thenReturn(clusterStatusService);
        when(clusterApi.clusterModificationService()).thenReturn(clusterModificationService);
        when(clusterStatusService.isClusterManagerRunning()).thenReturn(true);
        when(clusterModificationService.isServicePresent(anyString(), eq(RANGER_RAZ))).thenReturn(true);

        assertTrue(underTest.isRangerRazEnabledOnCluster(stack));
    }

    @Test
    void testIsRangerRazEnabledOnClusterThrowsExceptionIfCmIsNotRunning() {
        StackDto stack = setupStack(STACK_ID);
        ClusterApi clusterApi = mock(ClusterApi.class);
        ClusterStatusService clusterStatusService = mock(ClusterStatusService.class);
        when(clusterApiConnectors.getConnector(stack)).thenReturn(clusterApi);
        when(clusterApi.clusterStatusService()).thenReturn(clusterStatusService);
        when(clusterStatusService.isClusterManagerRunning()).thenReturn(false);

        BadRequestException exception = assertThrows(BadRequestException.class, () -> underTest.isRangerRazEnabledOnCluster(stack));
        assertEquals(String.format("Cloudera Manager is not running for cluster: %s", CLUSTER_NAME), exception.getMessage());
    }

    @Test
    void testIsRangerRazEnabledOnClusterReturnsFalseIfCmIsRunning() {
        StackDto stack = setupStack(STACK_ID);
        ClusterApi clusterApi = mock(ClusterApi.class);
        ClusterStatusService clusterStatusService = mock(ClusterStatusService.class);
        ClusterModificationService clusterModificationService = mock(ClusterModificationService.class);
        when(clusterApiConnectors.getConnector(stack)).thenReturn(clusterApi);
        when(clusterApi.clusterStatusService()).thenReturn(clusterStatusService);
        when(clusterApi.clusterModificationService()).thenReturn(clusterModificationService);
        when(clusterStatusService.isClusterManagerRunning()).thenReturn(true);
        when(clusterModificationService.isServicePresent(anyString(), eq(RANGER_RAZ))).thenReturn(false);

        assertFalse(underTest.isRangerRazEnabledOnCluster(stack));
    }

    @Test
    void testUpdateDbSslCertWhenCertIsEmpty() {
        DatabaseSslDetails sslDetails = new DatabaseSslDetails(emptySet(), false);

        underTest.updateDbSslCert(CLUSTER_ID, sslDetails);

        verify(repository).updateDbSslCert(CLUSTER_ID, "", false);
    }

    @Test
    void testUpdateDbSslCertWhenHasCertsButDisabled() {
        Set<String> certs = new LinkedHashSet<>();
        certs.add("cert1");
        certs.add("cert2");
        DatabaseSslDetails sslDetails = new DatabaseSslDetails(certs, false);

        underTest.updateDbSslCert(CLUSTER_ID, sslDetails);

        verify(repository).updateDbSslCert(CLUSTER_ID, "cert1\ncert2", false);
    }

    @Test
    void testUpdateDbSslCertWhenHasCertsAndEnabled() {
        Set<String> certs = new LinkedHashSet<>();
        certs.add("cert1");
        certs.add("cert2");
        DatabaseSslDetails sslDetails = new DatabaseSslDetails(certs, true);

        underTest.updateDbSslCert(CLUSTER_ID, sslDetails);

        verify(repository).updateDbSslCert(CLUSTER_ID, "cert1\ncert2", true);
    }

    @Test
    void testUpdateInstancesToZombieByInstanceIds() {
        String reason = "Cloudera Manager failed to add the node to the cluster during the upscale operation.";
        when(messagesService.getMessage(ResourceEvent.CLUSTER_NODE_FAILURE_REASON_CM_UPSCALE_FAILED.getMessage())).thenReturn(reason);
        when(instanceMetaDataService.getAllAvailableInstanceMetadataViewsByStackId(eq(STACK_ID))).thenReturn(List.of(createInstanceMetadata()));
        underTest.updateInstancesToZombieByInstanceIds(STACK_ID, Set.of(INSTANCE_INSTANCE_ID), ResourceEvent.CLUSTER_NODE_FAILURE_REASON_CM_UPSCALE_FAILED);
        verify(instanceMetaDataService, times(1)).getAllAvailableInstanceMetadataViewsByStackId(eq(STACK_ID));
        verify(instanceMetaDataService, times(1)).updateAllInstancesToStatus(eq(List.of(INSTANCE_ID)), eq(InstanceStatus.ZOMBIE), eq(reason));
        verify(eventService, times(1)).fireCloudbreakEvent(eq(STACK_ID), eq(Status.UPDATE_IN_PROGRESS.name()),
                eq(ResourceEvent.CLUSTER_NODES_MARKED_AS_ZOMBIE), eq(List.of(FQDN1, reason)));
    }

    @Test
    void testUpdateInstancesToZombieByInstanceIdsWhenNoMatchingInstanceThenNoNotification() {
        String reason = "Cloudera Manager failed to add the node to the cluster during the upscale operation.";
        when(messagesService.getMessage(ResourceEvent.CLUSTER_NODE_FAILURE_REASON_CM_UPSCALE_FAILED.getMessage())).thenReturn(reason);
        when(instanceMetaDataService.getAllAvailableInstanceMetadataViewsByStackId(eq(STACK_ID))).thenReturn(List.of(createInstanceMetadata()));
        underTest.updateInstancesToZombieByInstanceIds(STACK_ID, Set.of("not-existing-instance-id"),
                ResourceEvent.CLUSTER_NODE_FAILURE_REASON_CM_UPSCALE_FAILED);
        verify(instanceMetaDataService, times(1)).updateAllInstancesToStatus(eq(List.of()), eq(InstanceStatus.ZOMBIE), eq(reason));
        verifyNoInteractions(eventService);
    }

    @Test
    void testUpdateInstancesToOrchestrationFailedByInstanceIds() {
        when(instanceMetaDataService.getAllAvailableInstanceMetadataViewsByStackId(eq(STACK_ID))).thenReturn(List.of(createInstanceMetadata()));
        underTest.updateInstancesToOrchestrationFailedByInstanceIds(STACK_ID, Set.of(INSTANCE_INSTANCE_ID));
        verify(instanceMetaDataService, times(1)).getAllAvailableInstanceMetadataViewsByStackId(eq(STACK_ID));
        verify(instanceMetaDataService, times(1)).updateAllInstancesToStatus(eq(List.of(INSTANCE_ID)),
                eq(InstanceStatus.ORCHESTRATION_FAILED), contains("ORCHESTRATION_FAILED"));
    }

    @Test
    void testFindAllClusterNamesByRecipeIdsWithoutRecipeAttachment() {
        when(hostGroupService.findAllHostGroupIdsByRecipeId(eq(1L))).thenReturn(Set.of());
        Set<String> clusterNames = underTest.findAllClusterNamesByRecipeId(1L);
        assertEquals(0, clusterNames.size());
    }

    @Test
    void testFindAllClusterNamesByRecipeIdsWithASingleCluster() {
        when(hostGroupService.findAllHostGroupIdsByRecipeId(eq(1L))).thenReturn(Set.of(2L));
        when(repository.findAllClusterNamesByHostGroupIds(eq(Set.of(2L)))).thenReturn(Set.of("cluster-name"));
        Set<String> clusterNames = underTest.findAllClusterNamesByRecipeId(1L);
        assertEquals(Set.of("cluster-name"), clusterNames);
    }

    @Test
    void testGetAllClusterNamesUsingEncryptionProfileForwardsCrnAndAccountId() {
        String encryptionProfileCrn = "crn:cdp:environments:us-west-1:acc1:encryptionprofile:ep1";
        String accountId = "acc1";
        when(repository.findAllClusterNamesByEncryptionProfileCrn(eq(encryptionProfileCrn), eq(accountId)))
                .thenReturn(List.of("cluster1", "cluster2"));

        List<String> result = underTest.getAllClusterNamesUsingEncryptionProfile(encryptionProfileCrn, accountId);

        assertEquals(List.of("cluster1", "cluster2"), result);
        verify(repository).findAllClusterNamesByEncryptionProfileCrn(encryptionProfileCrn, accountId);
    }

    @Test
    void testRemoveEncryptionProfileCrn() {
        underTest.disableEncryptionProfile(CLUSTER_ID);

        verify(repository).removeEncryptionProfileCrn(CLUSTER_ID);
    }

    private StackDto setupStack(long stackId) {
        StackDto stackDto = mock(StackDto.class);
        lenient().when(stackDto.getId()).thenReturn(stackId);
        lenient().when(stackDto.getStatus()).thenReturn(Status.AVAILABLE);
        Stack stack = new Stack();
        stack.setId(stackId);
        Cluster cluster = new Cluster();
        cluster.setId(2L);
        cluster.setName(CLUSTER_NAME);
        lenient().when(stackDto.getStack()).thenReturn(stack);
        lenient().when(stackDto.getCluster()).thenReturn(cluster);
        lenient().when(stackDtoService.getById(anyLong())).thenReturn(stackDto);
        return stackDto;
    }

    private void setupInstanceMetadata(StackDto stack) {
        InstanceMetaData instanceMetadata = createInstanceMetadata();
        when(stack.getNotTerminatedInstanceMetaData()).thenReturn(List.of(instanceMetadata));
    }

    private static InstanceMetaData createInstanceMetadata() {
        InstanceMetaData instanceMetadata = new InstanceMetaData();
        instanceMetadata.setId(INSTANCE_ID);
        instanceMetadata.setInstanceId(INSTANCE_INSTANCE_ID);
        instanceMetadata.setDiscoveryFQDN(FQDN1);
        instanceMetadata.setInstanceStatus(InstanceStatus.SERVICES_RUNNING);
        instanceMetadata.setStatusReason(STATUS_REASON_ORIGINAL);
        return instanceMetadata;
    }

    private void setupClusterApi(HealthCheckResult healthCheckResult, String statusReason) {
        ClusterApi connector = mock(ClusterApi.class);
        ClusterStatusService clusterStatusService = mock(ClusterStatusService.class);
        when(clusterStatusService.isClusterManagerRunning()).thenReturn(true);
        when(connector.clusterStatusService()).thenReturn(clusterStatusService);

        Map<HostName, Set<HealthCheck>> clusterManagerStateMap = new HashMap<>();
        if (healthCheckResult != null) {
            clusterManagerStateMap.put(HostName.hostName(FQDN1),
                    Sets.newHashSet(new HealthCheck(HealthCheckType.HOST, healthCheckResult, Optional.ofNullable(statusReason), List.of())));
        }
        ExtendedHostStatuses extendedHostStatuses = new ExtendedHostStatuses(clusterManagerStateMap);
        when(clusterStatusService.getExtendedHostStatuses(any())).thenReturn(extendedHostStatuses);
        when(clusterApiConnectors.getConnector(any(StackDtoDelegate.class))).thenReturn(connector);
    }

    @Test
    void pureDeleteShouldDeleteTheManagedInstanceAndClearTheInverseSide() {
        Cluster detached = new Cluster();
        detached.setId(1L);
        Stack detachedStack = new Stack();
        detachedStack.setId(2L);
        detachedStack.setCluster(detached);
        detached.setStack(detachedStack);

        Cluster managed = new Cluster();
        managed.setId(1L);
        Stack managedStack = new Stack();
        managedStack.setId(2L);
        managedStack.setCluster(managed);
        managed.setStack(managedStack);

        when(repository.findById(1L)).thenReturn(Optional.of(managed));

        underTest.pureDelete(detached);

        // Assert on identity, not equality: Cluster equals by value, so both instances compare equal here.
        // What matters is that the managed instance is the one removed, which keeps the delete a plain
        // remove rather than a merge of the detached one.
        ArgumentCaptor<Cluster> deleted = ArgumentCaptor.forClass(Cluster.class);
        verify(repository).delete(deleted.capture());
        assertSame(managed, deleted.getValue());
        assertNull(managedStack.getCluster());
    }

    @Test
    void pureDeleteShouldDelegateNullStraightToTheRepository() {
        underTest.pureDelete(null);

        // Delegated rather than short-circuited, so a null entity keeps failing the way it did before.
        verify(repository).delete((Cluster) null);
        verify(repository, times(0)).findById(any());
    }

    @Test
    void pureDeleteShouldDelegateAnUnsavedClusterStraightToTheRepository() {
        Cluster unsaved = new Cluster();

        underTest.pureDelete(unsaved);

        verify(repository).delete(unsaved);
        verify(repository, times(0)).findById(any());
    }

    @Test
    void pureDeleteShouldNotDeleteWhenTheRowIsAlreadyGone() {
        Cluster detached = new Cluster();
        detached.setId(1L);
        when(repository.findById(1L)).thenReturn(Optional.empty());

        underTest.pureDelete(detached);

        verify(repository, times(0)).delete(any(Cluster.class));
    }

}
