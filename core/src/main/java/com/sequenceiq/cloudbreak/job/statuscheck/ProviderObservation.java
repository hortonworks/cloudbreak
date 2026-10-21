package com.sequenceiq.cloudbreak.job.statuscheck;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceStatus;
import com.sequenceiq.cloudbreak.service.stack.flow.InstanceSyncState;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;

public final class ProviderObservation {

    private static final Set<InstanceSyncState> DELETED_STATES = EnumSet.of(InstanceSyncState.DELETED, InstanceSyncState.DELETED_ON_PROVIDER_SIDE,
            InstanceSyncState.DELETED_BY_PROVIDER);

    private final InstanceSyncState defaultState;

    private final boolean unreachable;

    private final Map<String, InstanceSyncState> syncStatesByInstanceId;

    public ProviderObservation(List<CloudVmInstanceStatus> instanceStatuses, InstanceSyncState defaultState, boolean unreachable) {
        this.defaultState = defaultState;
        this.unreachable = unreachable;
        syncStatesByInstanceId = instanceStatuses.stream()
                .collect(Collectors.toMap(instanceStatus -> instanceStatus.getCloudInstance().getInstanceId(),
                        instanceStatus -> InstanceSyncState.getInstanceSyncState(instanceStatus.getStatus())));
    }

    public InstanceSyncState getSyncState(InstanceMetadataView instance) {
        return instance.getInstanceId() == null
                ? InstanceSyncState.DELETED_ON_PROVIDER_SIDE
                : syncStatesByInstanceId.getOrDefault(instance.getInstanceId(), defaultState);
    }

    public boolean isDeleted(InstanceSyncState syncState) {
        return DELETED_STATES.contains(syncState);
    }

    public boolean isAnyInstanceRunning() {
        return syncStatesByInstanceId.containsValue(InstanceSyncState.RUNNING);
    }

    public boolean isUnreachable() {
        return unreachable;
    }
}
