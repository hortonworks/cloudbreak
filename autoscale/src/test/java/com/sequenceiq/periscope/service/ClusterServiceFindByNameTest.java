package com.sequenceiq.periscope.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.periscope.api.model.ClusterState;
import com.sequenceiq.periscope.domain.Cluster;
import com.sequenceiq.periscope.repository.ClusterRepository;

@ExtendWith(MockitoExtension.class)
class ClusterServiceFindByNameTest {

    private static final String STACK_NAME = "dh-cluster";

    private static final String TENANT = "tenant-id";

    private static final String LIVE_STACK_CRN = "crn:cdp:datahub:us-west-1:default:cluster:b30acd9c-ef27-4ef5-9adf-205e87bd61f6";

    @Mock
    private ClusterRepository clusterRepository;

    @InjectMocks
    private ClusterService clusterService;

    @Test
    void findsSingleClusterByNameAndTenant() {
        Cluster cluster = clusterWithId(1L, LIVE_STACK_CRN, ClusterState.RUNNING);
        when(clusterRepository.findAllByStackNameAndTenant(STACK_NAME, TENANT)).thenReturn(List.of(cluster));

        assertThat(clusterService.findOneByStackNameAndTenant(STACK_NAME, TENANT)).contains(cluster);
    }

    @Test
    void ignoresDeletedClustersWithSameName() {
        Cluster deleted = clusterWithId(1L, "crn:old", ClusterState.DELETED);
        Cluster running = clusterWithId(2L, LIVE_STACK_CRN, ClusterState.RUNNING);
        when(clusterRepository.findAllByStackNameAndTenant(STACK_NAME, TENANT)).thenReturn(List.of(deleted, running));

        assertThat(clusterService.findOneByStackNameAndTenant(STACK_NAME, TENANT)).contains(running);
    }

    @Test
    void returnsEmptyWhenMultipleNonDeletedClustersShareName() {
        Cluster stale = clusterWithId(1L, "crn:stale", ClusterState.PENDING);
        Cluster live = clusterWithId(2L, LIVE_STACK_CRN, ClusterState.PENDING);
        when(clusterRepository.findAllByStackNameAndTenant(STACK_NAME, TENANT)).thenReturn(List.of(stale, live));

        assertThat(clusterService.findOneByStackNameAndTenant(STACK_NAME, TENANT)).isEmpty();
    }

    @Test
    void returnsEmptyWhenNoNonDeletedClusterExists() {
        when(clusterRepository.findAllByStackNameAndTenant(STACK_NAME, TENANT)).thenReturn(List.of());

        assertThat(clusterService.findOneByStackNameAndTenant(STACK_NAME, TENANT)).isEmpty();
    }

    private static Cluster clusterWithId(long id, String stackCrn, ClusterState state) {
        Cluster cluster = new Cluster(id);
        cluster.setStackCrn(stackCrn);
        cluster.setStackName(STACK_NAME);
        cluster.setState(state);
        return cluster;
    }
}