package com.sequenceiq.it.cloudbreak.util;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.collections.CollectionUtils;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;

import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.StackV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.instancegroup.InstanceGroupV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.resource.ResourceV4Response;
import com.sequenceiq.cloudbreak.auth.crn.Crn;
import com.sequenceiq.cloudbreak.cloud.model.Volume;
import com.sequenceiq.cloudbreak.cloud.model.VolumeSetAttributes;
import com.sequenceiq.cloudbreak.util.NullUtil;
import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.exception.TestFailException;
import com.sequenceiq.it.cloudbreak.microservice.CloudbreakClient;

public interface CloudFunctionality {

    int MAX_DELAY = 5000;

    int DELAY = 2000;

    int MULTIPLIER = 2;

    int ATTEMPTS = 5;

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    List<String> listInstancesVolumeIds(String clusterName, List<String> instanceIds);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    default List<String> listInstancesRootVolumeIds(String clusterName, List<String> instanceIds) {
        throw new TestFailException("Not implemented for Cloud Provider!");
    }

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    Map<String, Set<String>> listInstanceVolumeIds(String clusterName, String instanceId);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    List<String> listInstanceTypes(String clusterName, List<String> instanceIds);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    List<String> listVolumeEncryptionKeyIds(String clusterName, String resourceGroupName, List<String> instanceIds);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    Map<String, Map<String, String>> listTagsByInstanceId(String clusterName, List<String> instanceIds);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    void deleteInstances(String clusterName, List<String> instanceIds);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    default void deleteInstances(String clusterName, Map<String, String> instances) {

    }

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    void stopInstances(String clusterName, List<String> instanceIds);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    void cloudStorageInitialize();

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    void cloudStorageListContainer(String baseLocation, String selectedObject, boolean zeroContent);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    void cloudStorageListContainerFreeIpa(String baseLocation, String clusterName, String crn);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    void cloudStorageListContainerDataLake(String baseLocation, String clusterName, String crn);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    List<String> cloudStorageListObjectNames(String baseLocation, String relativePath);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    void cloudStorageDeleteContainer(String baseLocation);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    Map<String, Boolean> enaSupport(List<String> instanceIds);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    Map<String, String> getInstanceSubnetMap(List<String> instanceIds);

    default String transformTagKeyOrValue(String originalValue) {
        return originalValue;
    }

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    default String getFreeIpaLogsUrl(String clusterName, String crn, String baseLocation) {
        return "/cluster-logs/freeipa/" + clusterName + "_" + Crn.fromString(crn).getResource();
    }

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    default String getDataLakeLogsUrl(String clusterName, String crn, String baseLocation) {
        return "/cluster-logs/datalake/" + clusterName + "_" + Crn.fromString(crn).getResource();
    }

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    default String getDataHubLogsUrl(String clusterName, String crn, String baseLocation) {
        return "/cluster-logs/datahub/" + clusterName + "_" + Crn.fromString(crn).getResource();
    }

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    void checkMountedDisks(List<InstanceGroupV4Response> instanceGroups, List<String> hostGroupNames);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    Set<String> getVolumeMountPoints(List<InstanceGroupV4Response> instanceGroups, List<String> hostGroupNames);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    void verifyEnaDriver(StackV4Response stackV4Response, CloudbreakClient cloudbreakClient, TestContext testContext);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    Map<String, String> getLaunchTemplateUserData(String name);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    Boolean isCloudFormationExistForStack(String name);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    Boolean isFreeipaCfStackExistForEnvironment(String environmentCrn);

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    default Map<String, Set<String>> listAvailabilityZonesForVms(String clusterName, List<String> instanceIds) {
        return Map.of();
    }

    default Map<String, String> listAvailabilityZonesForVms(String clusterName, Map<String, String> instanceZoneMap) {
        return listAvailabilityZonesForVms(clusterName, new ArrayList<>(instanceZoneMap.keySet())).entrySet().stream()
                .collect(Collectors.toMap(entry -> entry.getKey(),
                        entry -> CollectionUtils.isNotEmpty(entry.getValue()) ?  entry.getValue().iterator().next() : null));
    }

    @Retryable(
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    default List<Volume> describeVolumes(List<String> volumeIds) {
        return List.of();
    }

    default String calculateDevicePath(VolumeSetAttributes.Volume volume) {
        return NullUtil.getIfNotNullOtherwise(volume.getDevice(), "");
    }

    default Map<String, Map<String, String>> getAllResourcesAndTagsForEnvironment(String envCrn) {
        throw new TestFailException("Not implemented for Cloud Provider!");
    }

    /**
     * Looks up every resource by its id through the provider's own API, so a deleted resource is not reported as existing.
     *
     * @param resourceIds provider side resource ids, as returned by {@link #getAllResourcesAndTagsForEnvironment(String)}
     * @return the provider side state of every resource that still exists by resource id; the deleted resources are not part of the result
     * @throws TestFailException if the state of a resource cannot be got due to a non-transient error, e.g. unsupported resource type
     */
    @Retryable(
            noRetryFor = TestFailException.class,
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    default Map<String, String> getStatesOfExistingResources(Collection<String> resourceIds) {
        throw new TestFailException("Not implemented for Cloud Provider!");
    }

    /**
     * Maps the resources recorded by Cloudbreak to the ids used by {@link #getAllResourcesAndTagsForEnvironment(String)} and
     * {@link #getStatesOfExistingResources(Collection)}, but only the ones which that tag based listing cannot find, because they have no tags.
     * Nothing is needed by default, because the tag based listing finds everything.
     *
     * @param recordedResources the resources of a Data Lake or Data Hub, as recorded by Cloudbreak
     * @return the provider side ids of the recorded resources which have no tags
     * @throws TestFailException if the ids cannot be got due to a non-transient error
     */
    @Retryable(
            noRetryFor = TestFailException.class,
            maxAttempts = ATTEMPTS,
            backoff = @Backoff(delay = DELAY, multiplier = MULTIPLIER, maxDelay = MAX_DELAY)
    )
    default Set<String> getProviderResourceIdsOfUntaggedResources(List<ResourceV4Response> recordedResources) {
        return Set.of();
    }
}
