package com.sequenceiq.cloudbreak.service.stack.flow;

import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status.AVAILABLE;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status.STALE;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status.STOPPED;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status.STOP_REQUESTED;
import static com.sequenceiq.cloudbreak.common.mappable.CloudPlatform.AWS;
import static com.sequenceiq.cloudbreak.common.mappable.CloudPlatform.AZURE;
import static com.sequenceiq.cloudbreak.common.mappable.CloudPlatform.GCP;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.STACK_START_IGNORED;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.STACK_STOP_IGNORED;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.STACK_STOP_REQUESTED;
import static java.lang.Math.abs;
import static java.lang.String.format;
import static org.apache.commons.collections4.CollectionUtils.isEmpty;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.WebApplicationException;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Service;

import com.google.common.annotations.VisibleForTesting;
import com.sequenceiq.cloudbreak.api.endpoint.v4.autoscales.base.ScalingStrategy;
import com.sequenceiq.cloudbreak.api.endpoint.v4.autoscales.request.InstanceGroupAdjustmentV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.StackType;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.api.endpoint.v4.database.base.DatabaseType;
import com.sequenceiq.cloudbreak.api.endpoint.v4.dto.NameOrCrn;
import com.sequenceiq.cloudbreak.api.endpoint.v4.rotation.requests.StackDatabaseServerCertificateStatusV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.rotation.response.StackDatabaseServerCertificateStatusV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.rotation.response.StackDatabaseServerCertificateStatusV4Responses;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.StatusRequest;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.DiskModificationRequest;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.DiskUpdateRequest;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.ResourceUpdateRequest;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.SetDefaultJavaVersionRequest;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.ResourceUpdateResponse;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.SaltPasswordStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.resetjvmparams.ResetJvmParamsV4Response;
import com.sequenceiq.cloudbreak.api.model.RotateSaltPasswordReason;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.auth.crn.Crn;
import com.sequenceiq.cloudbreak.cloud.azure.AzureDiskType;
import com.sequenceiq.cloudbreak.cloud.gcp.GcpDiskType;
import com.sequenceiq.cloudbreak.cloud.gcp.tag.CloudPlatformTagKeyNormalizerProvider;
import com.sequenceiq.cloudbreak.cloud.init.CloudPlatformConnectors;
import com.sequenceiq.cloudbreak.cloud.model.CloudPlatformVariant;
import com.sequenceiq.cloudbreak.cloud.model.StackTags;
import com.sequenceiq.cloudbreak.cloud.model.Volume;
import com.sequenceiq.cloudbreak.cloud.model.VolumeSetAttributes;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.exception.CloudbreakServiceException;
import com.sequenceiq.cloudbreak.common.exception.WebApplicationExceptionMessageExtractor;
import com.sequenceiq.cloudbreak.common.mappable.CloudPlatform;
import com.sequenceiq.cloudbreak.common.notification.NotificationState;
import com.sequenceiq.cloudbreak.common.service.TransactionService;
import com.sequenceiq.cloudbreak.common.service.TransactionService.TransactionExecutionException;
import com.sequenceiq.cloudbreak.common.service.TransactionService.TransactionRuntimeExecutionException;
import com.sequenceiq.cloudbreak.core.flow2.externaldatabase.ExternalDatabaseService;
import com.sequenceiq.cloudbreak.core.flow2.externaldatabase.user.ExternalDatabaseUserOperation;
import com.sequenceiq.cloudbreak.core.flow2.service.ReactorFlowManager;
import com.sequenceiq.cloudbreak.domain.StopRestrictionReason;
import com.sequenceiq.cloudbreak.domain.VolumeTemplate;
import com.sequenceiq.cloudbreak.domain.stack.ManualClusterRepairMode;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceMetaData;
import com.sequenceiq.cloudbreak.domain.view.StackApiView;
import com.sequenceiq.cloudbreak.dto.InstanceGroupDto;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.logger.MDCBuilder;
import com.sequenceiq.cloudbreak.quartz.model.StaleAwareJobRescheduler;
import com.sequenceiq.cloudbreak.service.StackUpdater;
import com.sequenceiq.cloudbreak.service.VerticalScalingValidatorService;
import com.sequenceiq.cloudbreak.service.cluster.ClusterReallocateMemoryService;
import com.sequenceiq.cloudbreak.service.cluster.ClusterRepairService;
import com.sequenceiq.cloudbreak.service.cluster.ClusterService;
import com.sequenceiq.cloudbreak.service.cluster.flow.ClusterOperationService;
import com.sequenceiq.cloudbreak.service.cluster.model.HostGroupName;
import com.sequenceiq.cloudbreak.service.cluster.model.RepairValidation;
import com.sequenceiq.cloudbreak.service.cluster.model.Result;
import com.sequenceiq.cloudbreak.service.datalake.DataLakeStatusCheckerService;
import com.sequenceiq.cloudbreak.service.diskupdate.DiskUpdateService;
import com.sequenceiq.cloudbreak.service.encryptionprofile.EncryptionProfileService;
import com.sequenceiq.cloudbreak.service.environment.EnvironmentService;
import com.sequenceiq.cloudbreak.service.image.ImageChangeDto;
import com.sequenceiq.cloudbreak.service.migration.kraft.KraftMigrationService;
import com.sequenceiq.cloudbreak.service.network.NetworkService;
import com.sequenceiq.cloudbreak.service.notification.StackNotificationService;
import com.sequenceiq.cloudbreak.service.rdsconfig.RedbeamsClientService;
import com.sequenceiq.cloudbreak.service.salt.RotateSaltPasswordTriggerService;
import com.sequenceiq.cloudbreak.service.salt.RotateSaltPasswordValidator;
import com.sequenceiq.cloudbreak.service.salt.SaltPasswordStatusService;
import com.sequenceiq.cloudbreak.service.spot.SpotInstanceUsageCondition;
import com.sequenceiq.cloudbreak.service.stack.StackApiViewService;
import com.sequenceiq.cloudbreak.service.stack.StackDtoService;
import com.sequenceiq.cloudbreak.service.stack.StackService;
import com.sequenceiq.cloudbreak.service.stack.StackStopRestrictionService;
import com.sequenceiq.cloudbreak.service.stack.TargetedUpscaleSupportService;
import com.sequenceiq.cloudbreak.service.validation.EncryptionProfileValidator;
import com.sequenceiq.cloudbreak.service.validation.UpdatePublicDnsEntriesInPemValidator;
import com.sequenceiq.cloudbreak.service.validation.ZookeeperToKraftMigrationValidator;
import com.sequenceiq.cloudbreak.structuredevent.event.CloudbreakEventService;
import com.sequenceiq.cloudbreak.tag.UserDefinedTagValidator;
import com.sequenceiq.cloudbreak.util.NotAllowedStatusUpdate;
import com.sequenceiq.cloudbreak.validation.ValidationResult;
import com.sequenceiq.cloudbreak.validation.ValidationResult.ValidationResultBuilder;
import com.sequenceiq.cloudbreak.view.ClusterView;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;
import com.sequenceiq.cloudbreak.view.StackView;
import com.sequenceiq.common.model.AwsDiskType;
import com.sequenceiq.common.model.SeLinux;
import com.sequenceiq.distrox.api.v1.distrox.model.KraftMigrationStatusResponse;
import com.sequenceiq.environment.api.v1.environment.model.response.EnvironmentStatus;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.requests.ClusterDatabaseServerCertificateStatusV4Request;
import com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.responses.ClusterDatabaseServerCertificateStatusV4Response;
import com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.responses.ClusterDatabaseServerCertificateStatusV4Responses;
import com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.responses.DatabaseServerV4Response;

@Service
public class StackOperationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(StackOperationService.class);

    private static final Map<String, List<String>> PLATFORM_DISK_TYPE_MAP = Map.of(
            AWS.name(), Arrays.stream(AwsDiskType.values()).map(AwsDiskType::value).toList(),
            AZURE.name(), Arrays.stream(AzureDiskType.values()).map(AzureDiskType::value).toList(),
            GCP.name(), Arrays.stream(GcpDiskType.values()).map(GcpDiskType::value).toList());

    @Inject
    private ReactorFlowManager flowManager;

    @Inject
    private ClusterReallocateMemoryService clusterReallocateMemoryService;

    @Inject
    private StackUpdater stackUpdater;

    @Inject
    private CloudbreakEventService eventService;

    @Inject
    private TransactionService transactionService;

    @Inject
    private StackDtoService stackDtoService;

    @Inject
    private StackService stackService;

    @Inject
    private ClusterService clusterService;

    @Inject
    private ClusterOperationService clusterOperationService;

    @Inject
    private UpdateNodeCountValidator updateNodeCountValidator;

    @Inject
    private EnvironmentService environmentService;

    @Inject
    private DataLakeStatusCheckerService dataLakeStatusCheckerService;

    @Inject
    private SpotInstanceUsageCondition spotInstanceUsageCondition;

    @Inject
    private StackStopRestrictionService stackStopRestrictionService;

    @Inject
    private StackApiViewService stackApiViewService;

    @Inject
    private ExternalDatabaseService externalDatabaseService;

    @Inject
    private TargetedUpscaleSupportService targetedUpscaleSupportService;

    @Inject
    private RotateSaltPasswordTriggerService rotateSaltPasswordTriggerService;

    @Inject
    private RotateSaltPasswordValidator rotateSaltPasswordValidator;

    @Inject
    private SaltPasswordStatusService saltPasswordStatusService;

    @Inject
    private RedbeamsClientService redbeamsClient;

    @Inject
    private WebApplicationExceptionMessageExtractor webApplicationExceptionMessageExtractor;

    @Inject
    private RootDiskValidationService rootDiskValidationService;

    @Inject
    private DiskUpdateService diskUpdateService;

    @Inject
    private VerticalScalingValidatorService verticalScalingValidatorService;

    @Inject
    private DefaultJavaVersionUpdateValidator defaultJavaVersionUpdateValidator;

    @Inject
    private ClusterRepairService clusterRepairService;

    @Inject
    private List<StaleAwareJobRescheduler> staleAwareJobReschedulers;

    @Inject
    private ZookeeperToKraftMigrationValidator zookeeperToKraftMigrationValidator;

    @Inject
    private UpdatePublicDnsEntriesInPemValidator updatePublicDnsEntriesInPemValidator;

    @Inject
    private KraftMigrationService kraftMigrationService;

    @Inject
    private EncryptionProfileValidator encryptionProfileValidator;

    @Inject
    private EncryptionProfileService encryptionProfileService;

    @Inject
    private StackNotificationService stackNotificationService;

    @Inject
    private EntitlementService entitlementService;

    @Inject
    private UserDefinedTagValidator userDefinedTagValidator;

    @Inject
    private CloudPlatformTagKeyNormalizerProvider tagKeyNormalizerProvider;

    @Inject
    private CloudPlatformConnectors cloudPlatformConnectors;

    @Inject
    private NetworkService networkService;

    public FlowIdentifier removeInstance(StackDto stack, String instanceId, boolean forced) {
        InstanceMetaData metaData = updateNodeCountValidator.validateInstanceForDownscale(instanceId, stack.getStack());
        String instanceGroupName = metaData.getInstanceGroupName();
        int scalingAdjustment = -1;
        updateNodeCountValidator.validateServiceRoles(stack, instanceGroupName, scalingAdjustment, forced);
        if (!forced) {
            updateNodeCountValidator.validateScalabilityOfInstanceGroup(stack, instanceGroupName, scalingAdjustment);
            updateNodeCountValidator.validateScalingAdjustment(instanceGroupName, scalingAdjustment, stack);
        }
        return flowManager.triggerStackRemoveInstance(stack.getId(), instanceGroupName, metaData.getPrivateId(), forced);
    }

    public FlowIdentifier removeInstances(StackDto stack, Collection<String> instanceIds, boolean forced) {
        Map<String, Set<Long>> instanceIdsByHostgroupMap = new HashMap<>();
        for (String instanceId : instanceIds) {
            InstanceMetaData metaData = updateNodeCountValidator.validateInstanceForDownscale(instanceId, stack.getStack());
            instanceIdsByHostgroupMap.computeIfAbsent(metaData.getInstanceGroupName(), s -> new LinkedHashSet<>()).add(metaData.getPrivateId());
        }
        updateNodeCountValidator.validateServiceRoles(stack, instanceIdsByHostgroupMap.entrySet()
                .stream()
                .collect(Collectors.toMap(Entry::getKey, e -> e.getValue().size() * -1)), forced);
        if (!forced) {
            for (Map.Entry<String, Set<Long>> entry : instanceIdsByHostgroupMap.entrySet()) {
                String instanceGroupName = entry.getKey();
                int scalingAdjustment = entry.getValue().size() * -1;
                updateNodeCountValidator.validateScalabilityOfInstanceGroup(stack, instanceGroupName, scalingAdjustment);
                updateNodeCountValidator.validateScalingAdjustment(instanceGroupName, scalingAdjustment, stack);
            }
        }
        stackUpdater.updateStackStatus(stack.getId(), DetailedStackStatus.DOWNSCALE_REQUESTED,
                String.format("Requested node count for downscaling: %s, instance group(s): %s",
                        instanceIds.size(), instanceIdsByHostgroupMap.keySet()));
        return flowManager.triggerStackRemoveInstances(stack.getId(), instanceIdsByHostgroupMap, forced);
    }

    public FlowIdentifier stopInstances(StackDto stackDto, Collection<String> instanceIds, boolean forced) {
        LOGGER.info("Received stop instances request for instanceIds: [{}]", instanceIds);

        if (instanceIds == null || instanceIds.isEmpty()) {
            throw new BadRequestException("Stop request cannot process an empty instanceIds collection");
        }
        StackView stack = stackDto.getStack();
        Map<String, Set<Long>> instanceIdsByHostgroupMap = new HashMap<>();
        Set<String> instanceIdsWithoutMetadata = new HashSet<>();
        for (String instanceId : instanceIds) {
            InstanceMetaData metaData = updateNodeCountValidator.validateInstanceForStop(instanceId, stack);
            if (metaData != null) {
                instanceIdsByHostgroupMap.computeIfAbsent(metaData.getInstanceGroupName(), s -> new LinkedHashSet<>()).add(metaData.getPrivateId());
            } else {
                instanceIdsWithoutMetadata.add(instanceId);
            }
        }
        if (instanceIdsByHostgroupMap.size() > 1) {
            throw new BadRequestException("Downscale via Instance Stop cannot process more than one host group");
        }
        updateNodeCountValidator.validateInstanceGroup(stackDto, instanceIdsByHostgroupMap.keySet().iterator().next());
        updateNodeCountValidator.validateStackStatusForStopStartHostGroup(stackDto, instanceIdsByHostgroupMap.keySet().iterator().next(),
                -instanceIdsByHostgroupMap.size());
        LOGGER.info("InstanceIds without metadata: [{}]", instanceIdsWithoutMetadata);
        updateNodeCountValidator.validateServiceRoles(stackDto, instanceIdsByHostgroupMap.entrySet()
                .stream()
                .collect(Collectors.toMap(Entry::getKey, e -> e.getValue().size() * -1)), forced);
        updateNodeCountValidator.validateInstanceGroupForStopStart(stackDto, instanceIdsByHostgroupMap.keySet().iterator().next(),
                instanceIdsByHostgroupMap.entrySet().iterator().next().getValue().size() * -1);
        LOGGER.info("Stopping the following instances: {}", instanceIdsByHostgroupMap);
        if (!forced) {
            for (Entry<String, Set<Long>> entry : instanceIdsByHostgroupMap.entrySet()) {
                String instanceGroupName = entry.getKey();
                int scalingAdjustment = entry.getValue().size() * -1;
                updateNodeCountValidator.validateScalabilityOfInstanceGroup(stackDto, instanceGroupName, scalingAdjustment);
                updateNodeCountValidator.validateScalingAdjustment(instanceGroupName, scalingAdjustment, stackDto);
            }
        }
        stackUpdater.updateStackStatus(stack.getId(), DetailedStackStatus.DOWNSCALE_BY_STOP_REQUESTED,
                "Requested node count for downscaling (stopstart): " + instanceIds.size());
        return flowManager.triggerStopStartStackDownscale(stack.getId(), instanceIdsByHostgroupMap, forced);
    }

    public FlowIdentifier restartInstances(StackDto stackDto, List<String> instanceIds) {
        if (calculateIfRdsRestartIsRequired(stackDto)) {
            LOGGER.info("Starting RDS instances required");
            return flowManager.triggerRestartInstances(stackDto.getId(), instanceIds, true);
        }
        return flowManager.triggerRestartInstances(stackDto.getId(), instanceIds, false);
    }

    public FlowIdentifier updateImage(ImageChangeDto imageChangeDto) {
        return flowManager.triggerStackImageUpdate(imageChangeDto);
    }

    public FlowIdentifier updateStatus(StackDto stackDto, StatusRequest status, boolean updateCluster) {
        return switch (status) {
            case SYNC -> sync(stackDto.getStack(), false);
            case FULL_SYNC -> sync(stackDto.getStack(), true);
            case REPAIR_FAILED_NODES -> repairFailedNodes(stackDto.getId());
            case STOPPED -> stop(stackDto, updateCluster);
            case STARTED -> start(stackDto.getStack());
            default -> throw new BadRequestException("Cannot update the status of stack because status request not valid.");
        };
    }

    @VisibleForTesting
    FlowIdentifier triggerStackStopIfNeeded(StackDto stackDto, ClusterView cluster, boolean updateCluster) {
        if (!isStopNeeded(stackDto)) {
            return FlowIdentifier.notTriggered();
        }
        if (spotInstanceUsageCondition.isStackRunsOnSpotInstances(stackDto)) {
            throw new BadRequestException(format("Cannot update the status of stack '%s' to STOPPED, because it runs on spot instances", stackDto.getName()));
        }
        StackView stack = stackDto.getStack();
        environmentService.checkEnvironmentStatus(stack, EnvironmentStatus.stoppable());
        checkForZombieInstances(stackDto);
        if (cluster != null && !stack.isStopped() && !stack.isStopFailed()) {
            if (!updateCluster) {
                throw NotAllowedStatusUpdate
                        .stack(stack)
                        .to(STOPPED)
                        .badRequest();
            } else if (stack.isReadyForStop() || stack.isStopFailed()) {
                sendStopRequestedEvent(stack);
                return clusterOperationService.updateStatus(stackDto.getId(), StatusRequest.STOPPED);
            } else {
                throw NotAllowedStatusUpdate
                        .cluster(stack)
                        .to(STOPPED)
                        .badRequest();
            }
        } else {
            return flowManager.triggerStackStop(stackDto.getId());
        }
    }

    private void checkForZombieInstances(StackDto stack) {
        List<InstanceMetadataView> zombieInstanceMetaDataSet = stack.getZombieInstanceMetaData();
        if (!zombieInstanceMetaDataSet.isEmpty()) {
            Set<String> zombieInstanceIds = zombieInstanceMetaDataSet.stream().map(im -> im.getInstanceId()).collect(Collectors.toSet());
            LOGGER.warn("Cannot stop cluster, because there are nodes in ZOMBIE status: {}", zombieInstanceIds);
            throw new BadRequestException(format("Cannot stop cluster, because there are nodes in ZOMBIE status: %s. Please delete these nodes and try again.",
                    zombieInstanceIds));
        }
    }

    private FlowIdentifier repairFailedNodes(Long stackId) {
        LOGGER.debug("Received request to replace failed nodes: {}", stackId);
        return flowManager.triggerManualRepairFlow(stackId);
    }

    private FlowIdentifier sync(StackView stack, boolean full) {
        // TODO: is it a good condition?
        if (!stack.isDeleteInProgress() && !stack.isStackInDeletionPhase() && !stack.isModificationInProgress()) {
            if (full) {
                return flowManager.triggerFullSync(stack.getId());
            } else {
                return flowManager.triggerStackSync(stack.getId());
            }
        } else {
            LOGGER.debug("Stack could not be synchronized in {} state!", stack.getStatus());
            return FlowIdentifier.notTriggered();
        }
    }

    public FlowIdentifier syncComponentVersionsFromCm(StackView stack, Set<String> candidateImageUuids) {
        return flowManager.triggerSyncComponentVersionsFromCm(stack.getId(), candidateImageUuids);
    }

    private FlowIdentifier stop(StackDto stackDto, boolean updateCluster) {
        ClusterView cluster = stackDto.getCluster();
        StackView stack = stackDto.getStack();
        if (cluster != null && stack.isStopInProgress()) {
            sendStopRequestedEvent(stack);
            return FlowIdentifier.notTriggered();
        } else {
            return triggerStackStopIfNeeded(stackDto, cluster, updateCluster);
        }
    }

    public FlowIdentifier updateNodeCountStartInstances(StackDto stackDto, InstanceGroupAdjustmentV4Request instanceGroupAdjustmentJson,
            boolean withClusterEvent, ScalingStrategy scalingStrategy) {

        if (instanceGroupAdjustmentJson.getScalingAdjustment() == 0) {
            throw new BadRequestException("Attempting to upscale zero instances");
        }
        if (instanceGroupAdjustmentJson.getScalingAdjustment() < 0) {
            throw new BadRequestException("Attempting to downscale via the start instances method. (File a bug)");
        }

        StackView stack = stackDto.getStack();
        try {
            return transactionService.required(() -> {
                updateNodeCountValidator.validateServiceRoles(stackDto, instanceGroupAdjustmentJson);
                updateNodeCountValidator.validateStackStatusForStopStartHostGroup(stackDto, instanceGroupAdjustmentJson.getInstanceGroup(),
                        instanceGroupAdjustmentJson.getScalingAdjustment());
                updateNodeCountValidator.validateInstanceGroup(stackDto, instanceGroupAdjustmentJson.getInstanceGroup());
                updateNodeCountValidator.validateInstanceGroupForStopStart(stackDto,
                        instanceGroupAdjustmentJson.getInstanceGroup(), instanceGroupAdjustmentJson.getScalingAdjustment());
                updateNodeCountValidator.validateScalabilityOfInstanceGroup(stackDto, instanceGroupAdjustmentJson);
                updateNodeCountValidator.validateScalingAdjustment(instanceGroupAdjustmentJson, stackDto);
                if (withClusterEvent) {
                    updateNodeCountValidator.validateHostGroupIsPresent(instanceGroupAdjustmentJson, stackDto);
                    updateNodeCountValidator.validateCMStatus(stackDto);
                }
                stackUpdater.updateStackStatus(stackDto.getId(), DetailedStackStatus.UPSCALE_BY_START_REQUESTED,
                        "Requested node count for upscaling (stopstart): " + instanceGroupAdjustmentJson.getScalingAdjustment());
                return flowManager.triggerStopStartStackUpscale(
                        stackDto.getId(),
                        instanceGroupAdjustmentJson,
                        withClusterEvent);
            });
        } catch (TransactionExecutionException e) {
            if (e.getCause() instanceof BadRequestException) {
                throw e.getCause();
            }
            throw new TransactionRuntimeExecutionException(e);
        }
    }

    public FlowIdentifier updateNodeCount(StackDto stackDto, InstanceGroupAdjustmentV4Request instanceGroupAdjustmentJson, boolean withClusterEvent) {
        StackView stack = stackDto.getStack();
        environmentService.checkEnvironmentStatus(stack, EnvironmentStatus.upscalable());
        try {
            return transactionService.required(() -> {
                boolean upscale = instanceGroupAdjustmentJson.getScalingAdjustment() > 0;
                dataLakeStatusCheckerService.validateScaleOperationBasedOnDatalake(stack.getType(), stack.getEnvironmentCrn(), upscale);
                updateNodeCountValidator.validateServiceRoles(stackDto, instanceGroupAdjustmentJson);
                updateNodeCountValidator.validateStackStatus(stack, upscale);
                updateNodeCountValidator.validateInstanceGroup(stackDto, instanceGroupAdjustmentJson.getInstanceGroup());
                updateNodeCountValidator.validateScalabilityOfInstanceGroup(stackDto, instanceGroupAdjustmentJson);
                updateNodeCountValidator.validateScalingAdjustment(instanceGroupAdjustmentJson, stackDto);
                boolean instanceStatusValidationNeeded = !upscale || !targetedUpscaleSupportService.targetedUpscaleOperationSupported(stack);
                if (instanceStatusValidationNeeded) {
                    updateNodeCountValidator.validateInstanceStatuses(stackDto, instanceGroupAdjustmentJson);
                }
                if (withClusterEvent) {
                    updateNodeCountValidator.validateClusterStatus(stack, upscale);
                    updateNodeCountValidator.validateHostGroupIsPresent(instanceGroupAdjustmentJson, stackDto);
                    if (instanceStatusValidationNeeded) {
                        updateNodeCountValidator.validataHostMetadataStatuses(stackDto, instanceGroupAdjustmentJson);
                    }
                }
                if (upscale) {

                    stackUpdater.updateStackStatus(stackDto.getId(), DetailedStackStatus.UPSCALE_REQUESTED,
                            String.format("Requested node count for upscaling: %s, instance group: %s",
                                    instanceGroupAdjustmentJson.getScalingAdjustment(), instanceGroupAdjustmentJson.getInstanceGroup()));
                    return flowManager.triggerStackUpscale(
                            stackDto.getId(),
                            instanceGroupAdjustmentJson,
                            withClusterEvent);
                } else {
                    stackUpdater.updateStackStatus(stackDto.getId(), DetailedStackStatus.DOWNSCALE_REQUESTED,
                            String.format("Requested node count for downscaling: %s, instance group: %s",
                                    abs(instanceGroupAdjustmentJson.getScalingAdjustment()), instanceGroupAdjustmentJson.getInstanceGroup()));
                    return flowManager.triggerStackDownscale(stackDto.getId(), instanceGroupAdjustmentJson);
                }
            });
        } catch (TransactionExecutionException e) {
            if (e.getCause() instanceof ConcurrencyFailureException) {
                LOGGER.info("A concurrent update arrived to this cluster.", e.getCause());
                throw new BadRequestException("A concurrent update arrived to this cluster. Please try again later.");
            }
            if (e.getCause() instanceof BadRequestException) {
                throw e.getCause();
            }
            throw new TransactionRuntimeExecutionException(e);
        }
    }

    @VisibleForTesting
    FlowIdentifier start(StackView stack) {
        FlowIdentifier flowIdentifier = FlowIdentifier.notTriggered();
        environmentService.checkEnvironmentStatus(stack, EnvironmentStatus.startable());
        dataLakeStatusCheckerService.validateStartOperationBasedOnDatalake(stack);
        if (stack.isAvailable()) {
            eventService.fireCloudbreakEvent(stack.getId(), AVAILABLE.name(), STACK_START_IGNORED);
        } else if (stack.isReadyForStart() || stack.isStartFailed()) {
            if (stack.getStatus() == STALE) {
                LOGGER.debug("Reschedule quartz jobs for stale cluster.");
                if (staleAwareJobReschedulers != null) {
                    staleAwareJobReschedulers.forEach(staleAwareJobRescheduler -> staleAwareJobRescheduler.rescheduleForStaleCluster(stack.getId()));
                }
            }
            flowIdentifier = flowManager.triggerStackStart(stack.getId());
        } else {
            throw new BadRequestException(String.format("Can't start the cluster because it is in %s state.", Optional.ofNullable(stack.getStatus())
                    .map(Status::name)
                    .orElse("N/A")));
        }
        return flowIdentifier;
    }

    public FlowIdentifier renewCertificate(String stackName, String accountId) {
        StackView stack = stackDtoService.getStackViewByName(stackName, accountId);
        return renewCertificate(stack.getId());
    }

    public FlowIdentifier renewInternalCertificate(String stackCrn) {
        StackView stack = stackDtoService.getStackViewByCrn(stackCrn);
        return renewCertificate(stack.getId());
    }

    public FlowIdentifier renewInternalCertificate(NameOrCrn nameOrCrn, StackType stackType) {
        StackApiView stackApiView = stackApiViewService.retrieveStackByCrnAndType(nameOrCrn.getCrn(), stackType);
        return renewCertificate(stackApiView.getId());
    }

    public FlowIdentifier renewCertificate(Long stackId) {
        return flowManager.triggerClusterCertificationRenewal(stackId);
    }

    private boolean isStopNeeded(StackDto stackDto) {
        boolean result = true;
        StopRestrictionReason reason = stackStopRestrictionService.isInfrastructureStoppable(stackDto);
        StackView stack = stackDto.getStack();
        if (stack.isStopped()) {
            eventService.fireCloudbreakEvent(stack.getId(), STOPPED.name(), STACK_STOP_IGNORED);
            result = false;
        } else if (reason != StopRestrictionReason.NONE) {
            throw new BadRequestException(
                    format("Cannot stop a stack '%s'. Reason: %s", stack.getName(), reason.getReason()));
        } else if (!stack.isAvailable() && !stack.isStopFailed()
                && !stack.isAvailableWithStoppedInstances() && !stack.hasNodeFailure()) {
            throw NotAllowedStatusUpdate
                    .stack(stack)
                    .to(STOPPED)
                    .badRequest();
        }
        return result;
    }

    public boolean rangerRazEnabled(String crn) {
        StackDto stack = stackDtoService.getByCrn(crn);
        return clusterService.isRangerRazEnabledOnCluster(stack);
    }

    private void sendStopRequestedEvent(StackView stack) {
        eventService.fireCloudbreakEvent(stack.getId(), STOP_REQUESTED.name(), STACK_STOP_REQUESTED);
    }

    public FlowIdentifier reRegisterClusterProxyConfig(@NotNull NameOrCrn nameOrCrn, String accountId, boolean skipFullReRegistration, String originalCrn) {
        StackView stack = stackDtoService.getStackViewByNameOrCrn(nameOrCrn, accountId);
        return flowManager.triggerClusterProxyConfigReRegistration(stack.getId(), skipFullReRegistration, originalCrn);
    }

    public FlowIdentifier rotateSaltPassword(@NotNull NameOrCrn nameOrCrn, String accountId, RotateSaltPasswordReason reason) {
        StackDto stack = stackDtoService.getByNameOrCrn(nameOrCrn, accountId);
        MDCBuilder.buildMdcContext(stack);
        rotateSaltPasswordValidator.validateRotateSaltPassword(stack);
        return rotateSaltPasswordTriggerService.triggerRotateSaltPassword(stack, reason);
    }

    public SaltPasswordStatus getSaltPasswordStatus(@NotNull NameOrCrn nameOrCrn, String accountId) {
        StackDto stack = stackDtoService.getByNameOrCrn(nameOrCrn, accountId);
        MDCBuilder.buildMdcContext(stack);
        return saltPasswordStatusService.getSaltPasswordStatus(stack);
    }

    public FlowIdentifier modifyProxyConfig(NameOrCrn nameOrCrn, String accountId, String previousProxyConfigCrn) {
        StackDto stack = stackDtoService.getByNameOrCrn(nameOrCrn, accountId);
        MDCBuilder.buildMdcContext(stack);
        return flowManager.triggerModifyProxyConfig(stack.getId(), previousProxyConfigCrn);
    }

    public FlowIdentifier triggerServicesRestart(String crn, boolean rollingRestart, boolean restartStaleServices) {
        StackView stack = stackDtoService.getStackViewByCrn(crn);
        return flowManager.triggerClusterServicesRestart(stack.getId(), false, rollingRestart, restartStaleServices);
    }

    public FlowIdentifier stackUpdateDisks(NameOrCrn nameOrCrn, DiskUpdateRequest updateRequest, String accountId) {
        convertInputGroupToLowerCase(updateRequest);
        StackDto stack = getStackDtoWithResources(nameOrCrn);
        return updateDisks(updateRequest, stack);
    }

    private StackDto getStackDtoWithResources(NameOrCrn nameOrCrn) {
        Long stackId;
        if (Crn.isCrn(nameOrCrn.getNameOrCrn())) {
            stackId = stackService.getResourceIdByResourceCrn(nameOrCrn.getCrn());
        } else {
            stackId = stackService.getResourceIdByResourceName(nameOrCrn.getName());
        }
        StackDto stack = stackDtoService.getById(stackId);
        return stack;
    }

    private FlowIdentifier updateDisks(DiskUpdateRequest updateRequest, StackDto stack) {
        boolean diskTypeChangeRequested = validateDiskUpdate(updateRequest, stack);
        return flowManager.triggerStackUpdateDisks(stack, updateRequest, diskTypeChangeRequested);
    }

    public FlowIdentifier datalakeUpdateDisks(DiskModificationRequest diskModificationRequest) {
        DiskUpdateRequest updateRequest = diskModificationRequest.getDiskUpdateRequest();
        convertInputGroupToLowerCase(updateRequest);
        StackDto stack = stackDtoService.getById(diskModificationRequest.getStackId());
        return updateDisks(updateRequest, stack);
    }

    public void validateStackDiskUpdate(NameOrCrn nameOrCrn, DiskUpdateRequest updateRequest, String accountId) {
        convertInputGroupToLowerCase(updateRequest);
        StackDto stack = getStackDtoWithResources(nameOrCrn);
        validateDiskUpdate(updateRequest, stack);
    }

    private boolean validateDiskUpdate(DiskUpdateRequest updateRequest, StackDto stack) {
        boolean diskTypeChangeRequested = isDiskTypeChangeRequested(stack, updateRequest);
        validatePlatformAndRequest(diskTypeChangeRequested, updateRequest.getVolumeType(), updateRequest.getSize(), stack.getCloudPlatform());
        rejectRequestsTheFlowWouldRejectLater(stack, updateRequest);
        return diskTypeChangeRequested;
    }

    // Fail fast at the API on the same checks the disk-update flow used to run ~30s in (CB-32862).
    private void rejectRequestsTheFlowWouldRejectLater(StackDto stack, DiskUpdateRequest updateRequest) {
        String group = updateRequest.getGroup();
        String cloudPlatform = stack.getCloudPlatform();
        if (!diskUpdateService.isDiskTypeChangeSupported(cloudPlatform)) {
            LOGGER.warn("Rejecting disk update for group {}: disk type change/resize is not supported on platform {}.", group, cloudPlatform);
            throw new BadRequestException(String.format("Disk Type Change / Resize not supported for the %s platform", cloudPlatform));
        }
        rejectUnknownGroup(stack, group);
        rejectUnreachableInstances(stack, group);
        String diskType = updateRequest.getDiskType() == null ? null : updateRequest.getDiskType().name();
        List<VolumeSetAttributes.Volume> attachedVolumesToUpdate = diskUpdateService.getAttachedVolumesToUpdate(stack, group,
                updateRequest.getSize(), updateRequest.getVolumeType(), diskType);
        diskUpdateService.validateDiskDownsize(updateRequest, attachedVolumesToUpdate);
        List<Volume> volumesToBeUpdated = diskUpdateService.toUpdatableVolumes(attachedVolumesToUpdate);
        if (volumesToBeUpdated.isEmpty()) {
            String reason = diskUpdateService.explainNoVolumesToUpdate(stack, group, updateRequest.getSize(),
                    updateRequest.getVolumeType(), diskType);
            LOGGER.warn("Rejecting disk update for group {}: requested size {}GB resolves to no volume to update: {}",
                    group, updateRequest.getSize(), reason);
            throw new BadRequestException(reason);
        }
        Stack stackEntity = stackService.getByIdWithLists(stack.getId());
        ValidationResult validationResult = verticalScalingValidatorService.validateAddVolumesRequest(stackEntity, volumesToBeUpdated,
                group, diskType, updateRequest.getVolumeType(), updateRequest.getSize());
        if (validationResult.hasError()) {
            LOGGER.warn("Rejecting disk update for group {}: vertical-scale validation failed: {}", group, validationResult.getFormattedErrors());
            throw new BadRequestException(validationResult.getFormattedErrors());
        }
    }

    // Runs before the disk-type checks so a typo'd group name reports "unknown group" rather than being misreported
    // as e.g. "no database disk found" by a check that cannot tell an absent group from one with no matching disk.
    private void rejectUnknownGroup(StackDto stack, String group) {
        if (stack.getInstanceGroupByInstanceGroupName(group) == null) {
            LOGGER.warn("Rejecting disk update: unknown instance group {}.", group);
            throw new BadRequestException("Unknown Instance Group: Instance Group provided in the request is not present on Stack.");
        }
    }

    private void rejectUnreachableInstances(StackDto stack, String group) {
        List<String> unreachableInstances = stack.getInstanceGroupByInstanceGroupName(group).getNotDeletedInstanceMetaData().stream()
                .filter(instance -> !instance.isReachable())
                .map(instance -> String.format("%s (%s)",
                        Optional.ofNullable(instance.getDiscoveryFQDN()).orElse(instance.getInstanceId()), instance.getInstanceStatus()))
                .sorted()
                .toList();
        if (!unreachableInstances.isEmpty()) {
            LOGGER.warn("Rejecting disk update for group {}: unreachable instances {}", group, unreachableInstances);
            throw new BadRequestException(String.format("Disk update requires every instance in group '%s' to be reachable, because the "
                    + "disks are resized on each instance of the group. Unreachable instances: %s. Repair or restart these "
                    + "instances and try again.", group, String.join(", ", unreachableInstances)));
        }
    }

    private void validatePlatformAndRequest(boolean diskTypeChangeRequested, String volumeType, int size, String cloudPlatform) {
        if (diskTypeChangeRequested) {
            // The disk update flow is not enabled for Azure yet, so keep blocking the actual type change there.
            if (AZURE.name().equalsIgnoreCase(cloudPlatform)) {
                throw new BadRequestException("Changing Volume Type is not supported for " + cloudPlatform + ".");
            }
            // A GCP type change stops the cluster to recreate the disks, so reject a missing size up front - before any
            // stop - instead of failing later inside the flow (which would leave the cluster stopped).
            if (GCP.name().equalsIgnoreCase(cloudPlatform) && size <= 0) {
                throw new BadRequestException("Disk Size must be specified for GCP disk type change.");
            }
            // Value validation is defined for all providers so it is ready when the flow is enabled for the others.
            List<String> allowedVolumeTypes = PLATFORM_DISK_TYPE_MAP.get(cloudPlatform);
            if (allowedVolumeTypes == null || !allowedVolumeTypes.contains(volumeType)) {
                throw new BadRequestException("Volume type '" + volumeType + "' is not supported for " + cloudPlatform
                        + ". Supported types: " + allowedVolumeTypes + ".");
            }
        }
    }

    /**
     * A disk update is a type change (as opposed to a bare size resize) when a volume type is requested and at least
     * one of the group's disks currently has a different type.
     */
    private boolean isDiskTypeChangeRequested(StackDto stack, DiskUpdateRequest updateRequest) {
        String requestedVolumeType = updateRequest.getVolumeType();
        if (StringUtils.isEmpty(requestedVolumeType)) {
            return false;
        }
        List<String> currentVolumeTypes = currentVolumeTypes(stack, updateRequest.getGroup());
        if (currentVolumeTypes.isEmpty()) {
            LOGGER.warn("Could not resolve the current volume type(s) for group {} on stack {}; treating the disk update as a size-only change.",
                    updateRequest.getGroup(), stack.getName());
            return false;
        }
        return currentVolumeTypes.stream().anyMatch(currentType -> !requestedVolumeType.equalsIgnoreCase(currentType));
    }

    private List<String> currentVolumeTypes(StackDto stack, String group) {
        InstanceGroupDto instanceGroup = stack.getInstanceGroupByInstanceGroupName(group);
        if (instanceGroup == null || instanceGroup.getInstanceGroup() == null || instanceGroup.getInstanceGroup().getTemplate() == null) {
            return List.of();
        }
        return instanceGroup.getInstanceGroup().getTemplate().getVolumeTemplates().stream()
                .map(VolumeTemplate::getVolumeType)
                .filter(StringUtils::isNotEmpty)
                .toList();
    }

    public FlowIdentifier triggerSkuMigration(NameOrCrn name, String accountId, boolean force) {
        StackDto stack = stackDtoService.getByNameOrCrn(name, accountId);
        CloudPlatform cloudPlatform = CloudPlatform.valueOf(stack.getCloudPlatform());
        if (!AZURE.equals(cloudPlatform)) {
            throw new BadRequestException("SKU migration is only supported on DataHubs running on the Azure platform");
        }

        return flowManager.triggerSkuMigration(stack.getId(), force);
    }

    public FlowIdentifier triggerZookeeperToKraftMigration(NameOrCrn name, String accountId) {
        StackDto stack = stackDtoService.getByNameOrCrn(name, accountId);
        MDCBuilder.buildMdcContext(stack);
        zookeeperToKraftMigrationValidator.validateZookeeperToKraftMigrationEligibility(stack, accountId);
        zookeeperToKraftMigrationValidator.validateZookeeperToKraftMigrationRuntimeVersion(stack);
        zookeeperToKraftMigrationValidator.validateKraftInstancesForMigration(stack);
        return flowManager.triggerZookeeperToKraftMigration(stack.getId());
    }

    public FlowIdentifier triggerZookeeperToKraftMigrationFinalization(NameOrCrn name, String accountId) {
        StackDto stack = stackDtoService.getByNameOrCrn(name, accountId);
        MDCBuilder.buildMdcContext(stack);
        zookeeperToKraftMigrationValidator.validateZookeeperToKraftMigrationEligibility(stack, accountId);
        return flowManager.triggerZookeeperToKraftMigrationFinalization(stack.getId());
    }

    public FlowIdentifier triggerZookeeperToKraftMigrationRollback(NameOrCrn name, String accountId) {
        StackDto stack = stackDtoService.getByNameOrCrn(name, accountId);
        MDCBuilder.buildMdcContext(stack);
        zookeeperToKraftMigrationValidator.validateZookeeperToKraftMigrationEligibility(stack, accountId);
        return flowManager.triggerZookeeperToKraftMigrationRollback(stack.getId());
    }

    public KraftMigrationStatusResponse getKraftMigrationStatus(NameOrCrn name, String accountId) {
        StackDto stack = stackDtoService.getByNameOrCrn(name, accountId);
        MDCBuilder.buildMdcContext(stack);
        return kraftMigrationService.getKraftMigrationStatusResponse(stack);
    }

    public StackDatabaseServerCertificateStatusV4Responses listDatabaseServersCertificateStatus(StackDatabaseServerCertificateStatusV4Request request,
            String userCrn) {
        try {
            StackDatabaseServerCertificateStatusV4Responses responses = new StackDatabaseServerCertificateStatusV4Responses();
            if (!isEmpty(request.getCrns())) {
                ClusterDatabaseServerCertificateStatusV4Request databaseServerCertificateStatusV4Request = new ClusterDatabaseServerCertificateStatusV4Request();
                databaseServerCertificateStatusV4Request.setCrns(request.getCrns());

                ClusterDatabaseServerCertificateStatusV4Responses clusterDatabaseServerCertificateStatusV4Responses =
                        redbeamsClient.listDatabaseServersCertificateStatusByStackCrns(databaseServerCertificateStatusV4Request, userCrn);

                for (ClusterDatabaseServerCertificateStatusV4Response response : clusterDatabaseServerCertificateStatusV4Responses.getResponses()) {
                    StackDatabaseServerCertificateStatusV4Response databaseServerCertificateStatusV4Response
                            = new StackDatabaseServerCertificateStatusV4Response();
                    databaseServerCertificateStatusV4Response.setSslStatus(response.getSslStatus());
                    databaseServerCertificateStatusV4Response.setCrn(response.getCrn());
                    responses.getResponses().add(databaseServerCertificateStatusV4Response);
                }
            } else {
                LOGGER.info("No Database Server CRNs provided, returning empty response.");
            }
            return responses;
        } catch (WebApplicationException e) {
            String errorMessage = webApplicationExceptionMessageExtractor.getErrorMessage(e);
            LOGGER.error("Failed to get DatabaseServersCertificateStatus for clusters '{}' due to: '{}'", request.getCrns(), errorMessage, e);
            throw new BadRequestException("Could not query database certificate status for clusters. " + errorMessage);
        }
    }

    public FlowIdentifier rootVolumeDiskUpdate(NameOrCrn nameOrCrn, DiskUpdateRequest updateRequest, String accountId) {
        convertInputGroupToLowerCase(updateRequest);
        StackDto stack = stackDtoService.getByNameOrCrn(nameOrCrn, accountId);
        InstanceGroupDto instanceGroupDto = validateRootVolumeDiskUpdateRequest(stack, updateRequest);
        Set<String> selectedNodes = instanceGroupDto.getInstanceMetadataViews().stream().map(InstanceMetadataView::getInstanceId).collect(Collectors.toSet());
        // clusterRepairService.validateRepair(...) runs only on the actual trigger, not in the shared validate-only path
        // (validateRootVolumeDiskUpdate), because it mutates the stack status as a side effect and a dry-run validation must not.
        Result<Map<HostGroupName, Set<InstanceMetaData>>, RepairValidation> repairValidationResult = clusterRepairService.validateRepair(
                ManualClusterRepairMode.NODE_ID, stack.getId(), selectedNodes, false);
        if (repairValidationResult.isError()) {
            throw new BadRequestException(String.join(" ", repairValidationResult.getError().getValidationErrors()));
        }
        List<String> discoveryFqdnList = stack.getAllAvailableAndProviderDeletedInstances()
                .stream()
                .filter(instanceMetadataView -> instanceMetadataView.getInstanceGroupName().equals(updateRequest.getGroup()))
                .map(InstanceMetadataView::getDiscoveryFQDN)
                .toList();
        Map<String, List<String>> updatedNodesMap = Map.of(updateRequest.getGroup(), discoveryFqdnList);
        return flowManager.triggerRootVolumeUpdateFlow(stack.getId(), updatedNodesMap, updateRequest);
    }

    public void validateRootVolumeDiskUpdate(NameOrCrn nameOrCrn, DiskUpdateRequest updateRequest, String accountId) {
        convertInputGroupToLowerCase(updateRequest);
        StackDto stack = stackDtoService.getByNameOrCrn(nameOrCrn, accountId);
        validateRootVolumeDiskUpdateRequest(stack, updateRequest);
    }

    private InstanceGroupDto validateRootVolumeDiskUpdateRequest(StackDto stack, DiskUpdateRequest updateRequest) {
        InstanceGroupDto instanceGroupDto = stack.getInstanceGroupByInstanceGroupName(updateRequest.getGroup());
        if (instanceGroupDto == null) {
            throw new BadRequestException("Unknown Instance Group: Instance Group provided in the request is not present on Stack.");
        }
        rootDiskValidationService.validateRootDiskResourcesForGroup(
                stack,
                updateRequest.getGroup(),
                updateRequest.getVolumeType(),
                updateRequest.getSize()
        );
        return instanceGroupDto;
    }

    public FlowIdentifier triggerSetDefaultJavaVersion(NameOrCrn nameOrCrn, String accountId, SetDefaultJavaVersionRequest request) {
        LOGGER.info("Triggering default Java update on stack ('{}')", nameOrCrn);
        StackDto stack = stackDtoService.getByNameOrCrn(nameOrCrn, accountId);
        defaultJavaVersionUpdateValidator.validate(stack, request);
        return flowManager.triggerSetDefaultJavaVersion(stack.getId(), request.getDefaultJavaVersion(), request.isRestartServices(),
                request.isRestartCM(), request.isRollingRestart());
    }

    public ResetJvmParamsV4Response resetJvmParams(NameOrCrn nameOrCrn, String accountId, boolean dryRun) {
        StackDto stack = stackDtoService.getByNameOrCrn(nameOrCrn, accountId);
        return clusterReallocateMemoryService.resetJvmParams(stack, dryRun);
    }

    public FlowIdentifier triggerModifySELinux(NameOrCrn nameOrCrn, String accountId, SeLinux selinuxMode) {
        LOGGER.info("Triggering enable selinux update on stack ('{}')", nameOrCrn);
        StackDto stack = stackDtoService.getByNameOrCrn(nameOrCrn, accountId);
        return flowManager.triggerModifySelinux(stack.getId(), selinuxMode);
    }

    public void validateDefaultJavaVersionUpdate(NameOrCrn nameOrCrn, String accountId, SetDefaultJavaVersionRequest request) {
        StackDto stack = stackDtoService.getByNameOrCrn(nameOrCrn, accountId);
        defaultJavaVersionUpdateValidator.validate(stack, request);
    }

    public FlowIdentifier triggerUpdatePublicDnsEntries(NameOrCrn nameOrCrn, String accountId) {
        LOGGER.info("Triggering update of public DNS entries on stack ('{}')", nameOrCrn);
        StackDto stack = stackDtoService.getByNameOrCrn(nameOrCrn, accountId);
        MDCBuilder.buildMdcContext(stack);
        updatePublicDnsEntriesInPemValidator.validate(stack);
        return flowManager.triggerUpdatePublicDnsEntriesInPem(stack.getId());
    }

    private boolean calculateIfRdsRestartIsRequired(StackDto stack) {
        Optional<DatabaseServerV4Response> existingDatabase = externalDatabaseService.findExistingDatabase(stack);
        if (existingDatabase.isEmpty()) {
            LOGGER.info("No External Database found for cluster, no need to start.");
            return false;
        }
        return existingDatabase.get().getStatus().isStopped();
    }

    public FlowIdentifier manageDatabaseUser(String crn, String dbUser, String dbType, String operation) {
        StackDto stack = stackDtoService.getByCrn(crn);
        if (!stack.isAvailable()) {
            throw new BadRequestException("Database user operation should be executed on available cluster!");
        }
        return flowManager.triggerExternalDatabaseUserOperation(stack.getId(), stack.getResourceName(), stack.getResourceCrn(),
                ExternalDatabaseUserOperation.valueOf(operation), DatabaseType.valueOf(dbType), dbUser);
    }

    public List<String> listAvailableJavaVersions(NameOrCrn nameOrCrn, String accountId) {
        StackDto stack = stackDtoService.getByNameOrCrn(nameOrCrn, accountId);
        return defaultJavaVersionUpdateValidator.listAvailableJavaVersions(stack);
    }

    public void sendNotification(NameOrCrn nameOrCrn, Status status, DetailedStackStatus detailedStackStatus, String statusReason, String accountId) {
        StackDto stackDto = stackDtoService.getByNameOrCrn(nameOrCrn, accountId);
        Stack stack = stackService.getById(stackDto.getId());
        stackNotificationService.notify(stack, status, detailedStackStatus, statusReason);
    }

    public void modifyNotificationStatus(NameOrCrn nameOrCrn, String accountId, NotificationState notificationState) {
        LOGGER.info("NotificationState update request received for stack ('{}').", notificationState);
        StackDto stack = stackDtoService.getByNameOrCrn(nameOrCrn, accountId);
        stackUpdater.updateStackNotificationState(notificationState, stack.getId());
    }

    public FlowIdentifier triggerUserDefinedTagsUpdate(String crn, String accountId, Map<String, String> userDefinedTags) {
        LOGGER.info("Triggering user defined tags update on stack ('{}')", crn);
        StackDto stack = stackDtoService.getByCrnWithMdcContext(crn);
        validateUserDefinedTagsAgainstDefaultTags(stack, userDefinedTags);
        return flowManager.triggerUserDefinedTagsUpdate(stack.getId(), userDefinedTags);
    }

    public FlowIdentifier triggerUserDefinedTagsDelete(String crn, Set<String> tagKeys) {
        LOGGER.info("Triggering user defined tags deletion on stack ('{}')", crn);
        StackDto stack = stackDtoService.getByCrnWithMdcContext(crn);
        validateTagKeysToRemove(stack, tagKeys);
        return flowManager.triggerUserDefinedTagsDelete(stack.getId(), tagKeys);
    }

    private void validateUserDefinedTagsAgainstDefaultTags(StackDto stack, Map<String, String> userDefinedTags) {
        if (stack.getTags() != null) {
            StackTags stackTags = stack.getTags().getUnchecked(StackTags.class);
            ValidationResult validationResult = userDefinedTagValidator.validateAgainstDefaultTags(userDefinedTags, stackTags.getDefaultTags());
            if (validationResult.hasError()) {
                throw new BadRequestException(validationResult.getFormattedErrors());
            }
        }
    }

    private void validateTagKeysToRemove(StackDto stack, Set<String> tagKeys) {
        Optional<StackTags> stackTags = Optional.ofNullable(stack.getTags()).map(tags -> tags.getUnchecked(StackTags.class));
        String cloudPlatform = stack.getStack().getCloudPlatform();
        ValidationResultBuilder validationResultBuilder = ValidationResult.builder();
        Optional.ofNullable(cloudPlatformConnectors.get(new CloudPlatformVariant(cloudPlatform, stack.getPlatformVariant())).parameters().tagValidator())
                .map(tagValidator -> tagValidator.validateTagKeyLengths(tagKeys))
                .ifPresent(validationResultBuilder::merge);
        validationResultBuilder.merge(userDefinedTagValidator.validateTagKeysToRemove(tagKeys,
                stackTags.map(StackTags::getDefaultTags).orElse(Map.of()),
                stackTags.map(StackTags::getApplicationTags).orElse(Map.of()),
                cloudPlatform, tagKeyNormalizerProvider.forPlatform(cloudPlatform)));
        ValidationResult validationResult = validationResultBuilder.build();
        if (validationResult.hasError()) {
            throw new BadRequestException(validationResult.getFormattedErrors());
        }
    }

    private void convertInputGroupToLowerCase(DiskUpdateRequest updateRequest) {
        updateRequest.getGroup().toLowerCase(Locale.ROOT);
    }

    public FlowIdentifier enableEncryptionProfileOnCluster(NameOrCrn nameOrCrn, String accountId, String encryptionProfileNameOrCrn) {
        LOGGER.info("Triggering enable encryption profile on stack ('{}')", nameOrCrn.getNameOrCrn());
        StackDto stack = stackDtoService.getByNameOrCrn(nameOrCrn, accountId);
        String encryptionProfileCrn = null;
        if (StringUtils.isNotEmpty(encryptionProfileNameOrCrn)) {
            encryptionProfileCrn = encryptionProfileService
                    .getEncryptionProfileOrThrowException(encryptionProfileNameOrCrn).getCrn();
        }
        encryptionProfileValidator.validate(stack);
        return flowManager.triggerEnableEncryptionProfileOnCluster(stack.getId(), encryptionProfileCrn);
    }

    public FlowIdentifier disableEncryptionProfile(NameOrCrn nameOrCrn, String accountId) {
        if (!entitlementService.isChangeEncryptionProfileEnabled(accountId)) {
            throw new ForbiddenException("Disable encryption profile is not granted to the account. " +
                    "Please contact your CDP administrator to enable it.");
        }
        StackDto stack = stackDtoService.getByNameOrCrn(nameOrCrn, accountId);
        if (!stack.getStatus().isEncryptionProfileDisableAllowed()) {
            throw new BadRequestException(format("Cluster '%s' needs to be in AVAILABLE or UPDATE_FAILED state to disable encryption profile. "
                    + "Current status: %s", stack.getName(), stack.getStatus()));
        }
        return flowManager.triggerDisableEncryptionProfileChain(stack.getId());
    }

    public ResourceUpdateResponse updateVolumeResourcesByCrn(ResourceUpdateRequest request, String accountId) {
        if (!entitlementService.isUpdateResourceAttributesEnabled(accountId)) {
            throw new CloudbreakServiceException("Updating resources is not granted to the account. " +
                    "Please contact your CDP administrator to enable it.");
        }
        LOGGER.debug("Triggering volume resources update on stack ('{}')", request.getCrn());
        StackDto stack = stackDtoService.getByCrn(request.getCrn());
        request.setResourceId(stack.getId());
        FlowIdentifier flowIdentifier = flowManager.triggerVolumeResourcesUpdateByCrn(request);
        return new ResourceUpdateResponse(flowIdentifier);
    }

    public void updateNetworkCidrsForEnvironment(String environmentCrn, List<String> networkCidrs) {
        try {
            transactionService.required(() -> networkService.updateNetworkCidrsByEnvironmentCrn(environmentCrn, networkCidrs));
        } catch (TransactionExecutionException e) {
            throw new TransactionRuntimeExecutionException(e);
        }
    }
}
