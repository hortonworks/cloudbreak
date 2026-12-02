package com.sequenceiq.it.cloudbreak.util.aws;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.StackV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.instancegroup.InstanceGroupV4Response;
import com.sequenceiq.cloudbreak.cloud.model.VolumeSetAttributes;
import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.microservice.CloudbreakClient;
import com.sequenceiq.it.cloudbreak.util.CloudFunctionality;
import com.sequenceiq.it.cloudbreak.util.aws.amazonec2.AmazonEC2Util;
import com.sequenceiq.it.cloudbreak.util.aws.amazonrgt.AmazonResourceGroupTaggingUtil;
import com.sequenceiq.it.cloudbreak.util.aws.amazons3.AmazonS3Util;
import com.sequenceiq.it.cloudbreak.util.aws.resourcestate.AwsResourceStateActions;
import com.sequenceiq.it.cloudbreak.util.ssh.action.SshEnaDriverCheckActions;
import com.sequenceiq.it.cloudbreak.util.ssh.action.SshJClientActions;

@Component
public class AwsCloudFunctionality implements CloudFunctionality {

    private static final Logger LOGGER = LoggerFactory.getLogger(AwsCloudFunctionality.class);

    private static final String EPHEMERAL_MOUNT_DIR_PREFIX = "ephfs";

    @Inject
    private AmazonEC2Util amazonEC2Util;

    @Inject
    private AmazonResourceGroupTaggingUtil amazonResourceGroupTaggingUtil;

    @Inject
    private AmazonS3Util amazonS3Util;

    @Inject
    private AwsResourceStateActions awsResourceStateActions;

    @Inject
    private SshEnaDriverCheckActions sshEnaDriverCheckActions;

    @Inject
    private SshJClientActions sshJClientActions;

    @Override
    public List<String> listInstancesVolumeIds(String clusterName, List<String> instanceIds) {
        return amazonEC2Util.listInstancesVolumeIds(instanceIds);
    }

    @Override
    public List<String> listInstancesRootVolumeIds(String clusterName, List<String> instanceIds) {
        return amazonEC2Util.listInstancesRootVolumeIds(instanceIds);
    }

    @Override
    public Map<String, Set<String>> listInstanceVolumeIds(String clusterName, String instanceId) {
        return amazonEC2Util.listInstanceVolumeIds(instanceId);
    }

    @Override
    public List<String> listInstanceTypes(String clusterName, List<String> instanceIds) {
        return amazonEC2Util.listInstanceTypes(instanceIds);
    }

    @Override
    public List<String> listVolumeEncryptionKeyIds(String clusterName, String resourceGroupName, List<String> instanceIds) {
        return amazonEC2Util.listVolumeKmsKeyIds(instanceIds);
    }

    @Override
    public Map<String, Map<String, String>> listTagsByInstanceId(String clusterName, List<String> instanceIds) {
        return amazonEC2Util.listTagsByInstanceId(instanceIds);
    }

    @Override
    public void deleteInstances(String clusterName, List<String> instanceIds) {
        amazonEC2Util.deleteHostGroupInstances(instanceIds);
    }

    @Override
    public void deleteInstances(String clusterName, Map<String, String> instances) {
        deleteInstances(clusterName, List.copyOf(instances.keySet()));
    }

    @Override
    public void stopInstances(String clusterName, List<String> instanceIds) {
        amazonEC2Util.stopHostGroupInstances(instanceIds);
    }

    @Override
    public void cloudStorageInitialize() {
        LOGGER.debug("cloudStorageInitialize: nothing to do for AWS");
    }

    @Override
    public void cloudStorageListContainer(String baseLocation, String selectedObject, boolean zeroContent) {
        amazonS3Util.listBucketSelectedObject(baseLocation, selectedObject, zeroContent);
    }

    @Override
    public void cloudStorageListContainerFreeIpa(String baseLocation, String clusterName, String crn) {
        amazonS3Util.listFreeIpaObject(baseLocation);
    }

    @Override
    public void cloudStorageListContainerDataLake(String baseLocation, String clusterName, String crn) {
        amazonS3Util.listDataLakeObject(baseLocation);
    }

    @Override
    public List<String> cloudStorageListObjectNames(String baseLocation, String relativePath) {
        return amazonS3Util.listObjectNames(baseLocation, relativePath);
    }

    @Override
    public void cloudStorageDeleteContainer(String baseLocation) {
        amazonS3Util.deleteNonVersionedBucket(baseLocation);
    }

    @Override
    public Map<String, Boolean> enaSupport(List<String> instanceIds) {
        return amazonEC2Util.enaSupport(instanceIds);
    }

    @Override
    public Map<String, String> getInstanceSubnetMap(List<String> instanceIds) {
        return amazonEC2Util.instanceSubnet(instanceIds);
    }

    @Override
    public String getFreeIpaLogsUrl(String clusterName, String crn, String baseLocation) {
        return amazonS3Util.getFreeIpaLogsUrl(clusterName, crn, baseLocation);
    }

    @Override
    public String getDataLakeLogsUrl(String clusterName, String crn, String baseLocation) {
        return amazonS3Util.getDataLakeLogsUrl(clusterName, crn, baseLocation);
    }

    @Override
    public String getDataHubLogsUrl(String clusterName, String crn, String baseLocation) {
        return amazonS3Util.getDataHubLogsUrl(clusterName, crn, baseLocation);
    }

    @Override
    public void verifyEnaDriver(StackV4Response stackV4Response, CloudbreakClient cloudbreakClient, TestContext testContext) {
        sshEnaDriverCheckActions.checkEnaDriverOnAws(stackV4Response, cloudbreakClient, testContext);
    }

    @Override
    public void checkMountedDisks(List<InstanceGroupV4Response> instanceGroups, List<String> hostGroupNames) {
        sshJClientActions.checkAwsEphemeralDisksMounted(instanceGroups, hostGroupNames, EPHEMERAL_MOUNT_DIR_PREFIX);
    }

    @Override
    public Set<String> getVolumeMountPoints(List<InstanceGroupV4Response> instanceGroups, List<String> hostGroupNames) {
        return sshJClientActions.getAwsEphemeralVolumeMountPoints(instanceGroups, hostGroupNames);
    }

    @Override
    public Map<String, String> getLaunchTemplateUserData(String name) {
        return amazonEC2Util.listLaunchTemplatesUserData(name);
    }

    @Override
    public Boolean isCloudFormationExistForStack(String name) {
        return amazonEC2Util.isCloudFormationExistForStack(name);
    }

    @Override
    public Boolean isFreeipaCfStackExistForEnvironment(String environmentCrn) {
        return !amazonEC2Util.listStacksByEnvironmentCrn(environmentCrn).isEmpty();
    }

    @Override
    public List<com.sequenceiq.cloudbreak.cloud.model.Volume> describeVolumes(List<String> volumeIds) {
        return amazonEC2Util.describeVolumes(volumeIds);
    }

    public String calculateDevicePath(VolumeSetAttributes.Volume volume) {
        return volume.getId() != null ? "/dev/disk/by-id/nvme-Amazon_Elastic_Block_Store_" + volume.getId().replace("-", "") : "";
    }

    @Override
    public Map<String, String> listAvailabilityZonesForVms(String clusterName, Map<String, String> instanceZoneMap) {
        return amazonEC2Util.listAvailabilityZonesForVms(instanceZoneMap);
    }

    @Override
    public Map<String, Map<String, String>> getAllResourcesAndTagsForEnvironment(String envCrn) {
        return amazonResourceGroupTaggingUtil.getAllResourcesAndTagsForEnvironment(envCrn);
    }

    @Override
    public Map<String, String> getStatesOfExistingResources(Collection<String> resourceIds) {
        return awsResourceStateActions.getStatesOfExistingResources(resourceIds);
    }
}
