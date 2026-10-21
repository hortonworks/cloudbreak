package com.sequenceiq.cloudbreak.job.statuscheck;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.cloud.model.CloudInstance;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceStatus;
import com.sequenceiq.cloudbreak.cloud.model.InstanceStatus;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceMetaData;
import com.sequenceiq.cloudbreak.service.stack.flow.InstanceSyncState;

class ProviderObservationTest {

    @Test
    void syncStatesAreMappedFromTheProviderStatuses() {
        ProviderObservation underTest = new ProviderObservation(List.of(providerStatus("running", InstanceStatus.STARTED),
                providerStatus("stopped", InstanceStatus.STOPPED), providerStatus("terminated", InstanceStatus.TERMINATED),
                providerStatus("failed", InstanceStatus.FAILED), providerStatus("deletedByProvider", InstanceStatus.TERMINATED_BY_PROVIDER)),
                InstanceSyncState.RUNNING, false);

        assertTrue(underTest.isAnyInstanceRunning());
        assertEquals(InstanceSyncState.RUNNING, underTest.getSyncState(instance("running")));
        assertEquals(InstanceSyncState.STOPPED, underTest.getSyncState(instance("stopped")));
        assertTrue(underTest.isDeleted(underTest.getSyncState(instance("terminated"))));
        assertTrue(underTest.isDeleted(underTest.getSyncState(instance("failed"))));
        assertTrue(underTest.isDeleted(underTest.getSyncState(instance("deletedByProvider"))));
        assertFalse(underTest.isDeleted(underTest.getSyncState(instance("stopped"))));
    }

    @Test
    void instanceMissingFromTheResponseGetsTheDefaultStateAndInstanceWithoutIdIsDeleted() {
        ProviderObservation underTest = new ProviderObservation(List.of(providerStatus("stopped", InstanceStatus.STOPPED)),
                InstanceSyncState.DELETED_ON_PROVIDER_SIDE, false);

        assertFalse(underTest.isAnyInstanceRunning());
        assertEquals(InstanceSyncState.DELETED_ON_PROVIDER_SIDE, underTest.getSyncState(instance("missing")));
        assertEquals(InstanceSyncState.DELETED_ON_PROVIDER_SIDE, underTest.getSyncState(instance(null)));
    }

    private InstanceMetaData instance(String instanceId) {
        InstanceMetaData instance = new InstanceMetaData();
        instance.setInstanceId(instanceId);
        return instance;
    }

    private CloudVmInstanceStatus providerStatus(String instanceId, InstanceStatus instanceStatus) {
        return new CloudVmInstanceStatus(new CloudInstance(instanceId, null, null, "subnet-1", "az1"), instanceStatus);
    }
}
