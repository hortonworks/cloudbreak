package com.sequenceiq.cloudbreak.service.diskupdate;

import static com.sequenceiq.cloudbreak.constant.AzureConstants.LUN_DEVICE_PATH_PREFIX;
import static com.sequenceiq.cloudbreak.constant.AzureConstants.LUN_DEVICE_PATH_PREFIX_NVME;
import static java.util.stream.Collectors.toMap;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.commons.collections4.MultiValuedMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.google.common.annotations.VisibleForTesting;
import com.sequenceiq.cloudbreak.cloud.CloudConnector;
import com.sequenceiq.cloudbreak.cloud.model.CloudConnectResources;
import com.sequenceiq.cloudbreak.cloud.model.VolumeRecord;
import com.sequenceiq.cloudbreak.common.mappable.CloudPlatform;
import com.sequenceiq.cloudbreak.common.orchestration.Node;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.job.disk.model.InstanceResourceDto;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorFailedException;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.service.GatewayConfigService;
import com.sequenceiq.cloudbreak.service.stack.flow.diskvalidator.LsblkFetcher;
import com.sequenceiq.cloudbreak.util.CloudConnectorHelper;
import com.sequenceiq.cloudbreak.util.ResourceSyncUtil;
import com.sequenceiq.cloudbreak.util.StackUtil;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;

@Service
public class DiskInstanceInfoCollector {

    private static final Logger LOGGER = LoggerFactory.getLogger(DiskInstanceInfoCollector.class);

    private static final int LUN_INDEX = 3;

    @Inject
    private LsblkFetcher lsblkFetcher;

    @Inject
    private ResourceSyncUtil resourceSyncUtil;

    @Inject
    private GatewayConfigService gatewayConfigService;

    @Inject
    private StackUtil stackUtil;

    @Inject
    private CloudConnectorHelper cloudConnectorHelper;

    public Map<String, InstanceResourceDto> getAndParseSaltInfo(StackDto stackDto,
        Map<String, String> fqdnInstanceIdMap, Map<String, List<VolumeRecord>> cloudMetadata, String cloudPlatform)
        throws CloudbreakOrchestratorFailedException {
        Map<String, String> saltFstabInfo = resourceSyncUtil.getFstabInformation(stackDto.getId());
        LOGGER.info("Collected fstab for stack: {}, fstab - {}", stackDto.getId(), saltFstabInfo);
        List<GatewayConfig> allGatewayConfigs = gatewayConfigService.getAllGatewayConfigs(stackDto);
        Set<String> allNodes = stackUtil.collectNodes(stackDto).stream().map(Node::getHostname).collect(Collectors.toSet());
        MultiValuedMap<String, InstanceResourceDto.VolumeDto> saltLsblkInfo = lsblkFetcher.getLsblkResults(allGatewayConfigs, allNodes);
        LOGGER.info("Collected lsblk for stack: {}, fstab - {}", stackDto.getId(), saltLsblkInfo);
        Map<String, Map<String, String>> azureDataDiskLuns = CloudPlatform.AZURE.toString().equals(cloudPlatform)
                ? getAzureNvmeDataDiskLuns(allGatewayConfigs, saltLsblkInfo)
                : Collections.emptyMap();
        return saltFstabInfo.keySet().stream().map(key -> {
            Collection<InstanceResourceDto.VolumeDto> lsblkLines = saltLsblkInfo.get(key);
            String fstabFromInstance = saltFstabInfo.get(key).trim();
            String instanceId = fqdnInstanceIdMap.get(key);
            if (instanceId == null) {
                return null;
            }
            InstanceResourceDto instanceResourceDto = getInstanceResourceDto(lsblkLines, cloudMetadata, instanceId, cloudPlatform,
                    azureDataDiskLuns.getOrDefault(key, Collections.emptyMap()));
            instanceResourceDto.setFstab(fstabFromInstance);
            return instanceResourceDto;
        })
        .filter(Objects::nonNull)
        .collect(toMap(InstanceResourceDto::getInstanceId, d -> d));
    }

    private Map<String, Map<String, String>> getAzureNvmeDataDiskLuns(List<GatewayConfig> allGatewayConfigs,
            MultiValuedMap<String, InstanceResourceDto.VolumeDto> saltLsblkInfo) {
        Set<String> nvmeHosts = saltLsblkInfo.asMap().entrySet().stream()
                .filter(entry -> entry.getValue().stream().anyMatch(volume -> volume.deviceName() != null && volume.deviceName().startsWith("nvme")))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
        if (nvmeHosts.isEmpty()) {
            return Collections.emptyMap();
        }
        try {
            return lsblkFetcher.getAzureDataDiskLuns(allGatewayConfigs, nvmeHosts);
        } catch (Exception e) {
            LOGGER.warn("Failed to collect the Azure data disk LUNs of the NVMe hosts {}, NVMe disks will not be mapped to cloud volumes", nvmeHosts, e);
            return Collections.emptyMap();
        }
    }

    @VisibleForTesting
    InstanceResourceDto getInstanceResourceDto(Collection<InstanceResourceDto.VolumeDto> lsblkLines,
        Map<String, List<VolumeRecord>> cloudMetadata, String instanceId, String cloudPlatform, Map<String, String> deviceToLun) {
        InstanceResourceDto instanceResourceDto = new InstanceResourceDto();
        List<InstanceResourceDto.VolumeDto> volumesFromLsblk = filter(lsblkLines, deviceToLun);

        Map<String, InstanceResourceDto.VolumeDto> diskMap = volumesFromLsblk.stream()
                .flatMap(volume -> resolveDiskKey(volume, cloudPlatform, instanceId, deviceToLun).map(key -> Map.entry(key, volume)).stream())
                .collect(toMap(Map.Entry::getKey, Map.Entry::getValue, (first, second) -> first));

        instanceResourceDto.setInstanceId(instanceId);

        List<InstanceResourceDto.VolumeDto> updatedVolumes = new ArrayList<>();
        for (VolumeRecord vol : cloudMetadata.getOrDefault(instanceId, Collections.emptyList())) {
            String key = cloudPlatform.equals(CloudPlatform.AWS.toString()) ? vol.id() : vol.device();
            if (diskMap.containsKey(key)) {
                InstanceResourceDto.VolumeDto existing = diskMap.get(key);
                InstanceResourceDto.VolumeDto updatedVolume = new InstanceResourceDto.VolumeDto(vol.id(),
                        vol.device(), existing.mountPoint(), existing.size(), vol.type(), existing.uuid(),
                        existing.serial(), existing.hctl(), existing.fsType());
                updatedVolumes.add(updatedVolume);
            }
        }
        instanceResourceDto.setVolumes(updatedVolumes);
        return instanceResourceDto;
    }

    private Optional<String> resolveDiskKey(InstanceResourceDto.VolumeDto volume, String cloudPlatform, String instanceId,
            Map<String, String> deviceToLun) {
        if (cloudPlatform.equals(CloudPlatform.AZURE.toString())) {
            return resolveAzureDiskKey(volume, instanceId, deviceToLun);
        }
        if (cloudPlatform.equals(CloudPlatform.AWS.toString()) && volume.serial() != null) {
            return Optional.of(volume.serial().replaceFirst("^vol", "vol-"));
        }
        return Optional.ofNullable(volume.deviceName());
    }

    private Optional<String> resolveAzureDiskKey(InstanceResourceDto.VolumeDto volume, String instanceId, Map<String, String> deviceToLun) {
        String hctl = volume.hctl();
        String[] hctlParts = hctl == null ? null : hctl.split(":");
        if (hasScsiLun(hctlParts)) {
            return Optional.of(LUN_DEVICE_PATH_PREFIX + hctlParts[LUN_INDEX]);
        }
        String lun = deviceToLun.get(volume.deviceName());
        if (lun != null) {
            return Optional.of(LUN_DEVICE_PATH_PREFIX_NVME + lun);
        }
        LOGGER.debug("Skipping disk on instance {}: no SCSI HCTL and not an Azure data disk by-lun target (likely local ephemeral disk) "
                + "(hctl='{}', device='{}')", instanceId, hctl, volume.deviceName());
        return Optional.empty();
    }

    private boolean hasScsiLun(String[] hctlParts) {
        return hctlParts != null && hctlParts.length > LUN_INDEX;
    }

    private List<InstanceResourceDto.VolumeDto> filter(Collection<InstanceResourceDto.VolumeDto> lsblkLines, Map<String, String> deviceToLun) {
        return lsblkLines.stream()
            .filter(line -> line.uuid() != null && !"".equals(line.uuid()))
            .filter(line -> line.mountPoint().contains("/hadoopfs/") || line.mountPoint().contains("/dbfs"))
            .filter(line -> "disk".equalsIgnoreCase(line.volumeType()))
            .filter(line -> line.hctl() != null || line.serial() != null || deviceToLun.containsKey(line.deviceName()))
            .collect(Collectors.toList());
    }

    public Map<String, List<VolumeRecord>> getCloudMetadataMap(StackDto stack) {
        CloudConnectResources cloudConnectResources = cloudConnectorHelper.getCloudConnectorResources(stack);
        CloudConnector cloudConnector = cloudConnectResources.getCloudConnector();
        List<String> instanceIds = stack.getInstanceGroupDtos().stream().flatMap(i -> i.getNotTerminateAndNotZombieInstanceMetaData().stream())
                .map(InstanceMetadataView::getInstanceId).toList();
        return cloudConnector.volumeConnector().describeAttachedVolumes(cloudConnectResources.getAuthenticatedContext(),
                cloudConnectResources.getCloudStack(), instanceIds);
    }
}
