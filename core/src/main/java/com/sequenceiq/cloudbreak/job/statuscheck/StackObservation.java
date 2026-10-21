package com.sequenceiq.cloudbreak.job.statuscheck;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.sequenceiq.cloudbreak.view.InstanceMetadataView;
import com.sequenceiq.cloudbreak.view.StackView;

public record StackObservation(StackView stack, List<InstanceMetadataView> instances, Optional<ClusterManagerObservation> clusterManager,
        ProviderObservation provider, Set<String> computeGroups) {
}
