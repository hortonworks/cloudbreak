package com.sequenceiq.periscope.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.periscope.domain.Cluster;
import com.sequenceiq.periscope.monitor.handler.ClusterDeleteHandler;
import com.sequenceiq.periscope.service.ClusterService;

@ExtendWith(MockitoExtension.class)
public class DistroXAutoScaleClusterV1ControllerTest {

    private static final String CLUSTER_CRN = "crn:cdp:datahub:us-west-1:tenant:cluster:878605d9-f9e9-44c6-9da6-e4bce9570ef5";

    @Mock
    private ClusterService clusterService;

    @Mock
    private ClusterDeleteHandler clusterDeleteHandler;

    @InjectMocks
    private DistroXAutoScaleClusterV1Controller underTest;

    @Test
    public void testDeleteClusterInternalDeletesTheClusterWhenItExists() {
        Cluster cluster = new Cluster();
        cluster.setStackCrn(CLUSTER_CRN);
        when(clusterService.findOneByStackCrn(CLUSTER_CRN)).thenReturn(Optional.of(cluster));

        underTest.deleteClusterInternal(CLUSTER_CRN);

        verify(clusterDeleteHandler).deleteCluster(cluster);
    }

    @Test
    public void testDeleteClusterInternalDoesNothingWhenTheClusterDoesNotExist() {
        when(clusterService.findOneByStackCrn(CLUSTER_CRN)).thenReturn(Optional.empty());

        underTest.deleteClusterInternal(CLUSTER_CRN);

        verify(clusterDeleteHandler, never()).deleteCluster(any());
    }

}
