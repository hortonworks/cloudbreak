package com.sequenceiq.datalake.service.sdx;

import java.util.Collections;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.WebApplicationException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.StackV4Endpoint;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.DiskUpdateRequest;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.StackAddVolumesRequest;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.StackVerticalScaleV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.UpdateFallbackInstanceTypesV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.StackV4Response;
import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.exception.WebApplicationExceptionMessageExtractor;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.cloudbreak.eventbus.Promise;
import com.sequenceiq.cloudbreak.logger.MDCBuilder;
import com.sequenceiq.datalake.entity.DatalakeStatusEnum;
import com.sequenceiq.datalake.entity.SdxCluster;
import com.sequenceiq.datalake.flow.SdxReactorFlowManager;
import com.sequenceiq.datalake.flow.verticalscale.event.DatalakeVerticalScaleEvent;
import com.sequenceiq.datalake.flow.verticalscale.event.DatalakeVerticalScaleStateSelectors;
import com.sequenceiq.datalake.service.sdx.flowcheck.CloudbreakFlowService;
import com.sequenceiq.datalake.service.sdx.flowwait.SdxWaitService;
import com.sequenceiq.datalake.service.sdx.status.SdxStatusService;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.flow.core.FlowConstants;
import com.sequenceiq.flow.core.FlowLogService;
import com.sequenceiq.flow.reactor.api.event.EventSender;

@Service
public class VerticalScaleService {

    public static final int DELETE_FAILED_RETRY_COUNT = 3;

    private static final Logger LOGGER = LoggerFactory.getLogger(VerticalScaleService.class);

    private static final Long WORKSPACE_ID = 0L;

    @Inject
    private SdxService sdxService;

    @Inject
    private SdxStatusService sdxStatusService;

    @Inject
    private StackV4Endpoint stackV4Endpoint;

    @Inject
    private WebApplicationExceptionMessageExtractor webApplicationExceptionMessageExtractor;

    @Inject
    private EventSender eventSender;

    @Inject
    private SdxReactorFlowManager sdxReactorFlowManager;

    @Inject
    private SdxWaitService sdxWaitService;

    @Inject
    private CloudbreakFlowService cloudbreakFlowService;

    @Inject
    private FlowLogService flowLogService;

    public FlowIdentifier verticalScaleDatalake(SdxCluster sdxCluster, StackVerticalScaleV4Request request, String userCrn) {
        MDCBuilder.buildMdcContext(sdxCluster);
        validateVerticalScale(sdxCluster, request, userCrn);
        LOGGER.info("Data Lake Cluster Vertical Scale flow triggered for environment {}", sdxCluster.getName());
        DatalakeStatusEnum preOperationDlStatus = sdxStatusService.getActualStatusForSdx(sdxCluster.getId()).getStatus();
        LOGGER.debug("Captured pre-operation DL status: {} for cluster {}", preOperationDlStatus, sdxCluster.getName());
        DatalakeVerticalScaleEvent environmentVerticalScaleEvent = DatalakeVerticalScaleEvent.builder()
                .withAccepted(new Promise<>())
                .withResourceCrn(sdxCluster.getResourceCrn())
                .withResourceId(sdxCluster.getId())
                .withResourceName(sdxCluster.getName())
                .withVerticalScaleRequest(request)
                .withStackCrn(sdxCluster.getStackCrn())
                .withPreOperationDlStatus(preOperationDlStatus)
                .withSelector(DatalakeVerticalScaleStateSelectors.VERTICAL_SCALING_DATALAKE_VALIDATION_EVENT.selector())
                .build();
        FlowIdentifier flowIdentifier = eventSender.sendEvent(environmentVerticalScaleEvent, new Event.Headers(getFlowTriggerUsercrn(userCrn)));
        LOGGER.debug("Data Lake Cluster Vertical Scale flow trigger event sent for environment {}", sdxCluster.getName());
        return flowIdentifier;
    }

    private void validateVerticalScale(SdxCluster sdxCluster, StackVerticalScaleV4Request request, String userCrn) {
        validateOnCore(sdxCluster, "Vertical scale",
                () -> stackV4Endpoint.verticalScalingValidateByName(WORKSPACE_ID, sdxCluster.getClusterName(), userCrn, request));
    }

    /**
     * Runs a core validation endpoint as the internal actor and normalizes any {@link WebApplicationException} the core
     * raised into a {@link BadRequestException} carrying the extracted error message, so the caller returns 400 to the user.
     */
    private void validateOnCore(SdxCluster sdxCluster, String operation, Runnable validation) {
        callCore(sdxCluster, operation + " validation", validation);
    }

    private void callCore(SdxCluster sdxCluster, String operation, Runnable coreCall) {
        try {
            ThreadBasedUserCrnProvider.doAsInternalActor(coreCall::run);
        } catch (WebApplicationException e) {
            String errorMessage = webApplicationExceptionMessageExtractor.getErrorMessage(e);
            LOGGER.info("{} failed for Data Lake {}: {}", operation, sdxCluster.getClusterName(), errorMessage, e);
            throw new BadRequestException(errorMessage, e);
        }
    }

    public void updateFallbackInstanceTypes(SdxCluster sdxCluster, UpdateFallbackInstanceTypesV4Request request, String userCrn) {
        MDCBuilder.buildMdcContext(sdxCluster);
        if (flowLogService.isOtherFlowRunning(sdxCluster.getId())) {
            throw new BadRequestException(String.format("Operation is running for cluster '%s'. Please try again later.", sdxCluster.getName()));
        }
        LOGGER.info("Updating the fallback instance types of Data Lake {} with request: {}", sdxCluster.getClusterName(), request);
        callCore(sdxCluster, "Fallback instance types update",
                () -> stackV4Endpoint.updateFallbackInstanceTypesByName(WORKSPACE_ID, sdxCluster.getClusterName(), userCrn, request));
    }

    private Map<String, Object> getFlowTriggerUsercrn(String userCrn) {
        return Map.of(FlowConstants.FLOW_TRIGGER_USERCRN, userCrn);
    }

    public void startVerticalScale(Long id, StackVerticalScaleV4Request request) {
        SdxCluster sdxCluster = sdxService.getById(id);
        String initiatorUserCrn = ThreadBasedUserCrnProvider.getUserCrn();

        try {
            LOGGER.debug("Vertical scale starts in group of {} with instanceType: {}", request.getGroup(), request.getTemplate().getInstanceType());
            FlowIdentifier flowIdentifier = ThreadBasedUserCrnProvider.doAsInternalActor(
                    () -> stackV4Endpoint.verticalScalingByName(WORKSPACE_ID, sdxCluster.getClusterName(), initiatorUserCrn, request));
            cloudbreakFlowService.saveLastCloudbreakFlowChainId(sdxCluster, flowIdentifier);
            sdxStatusService.setStatusForDatalakeAndNotify(DatalakeStatusEnum.DATALAKE_VERTICAL_SCALE_ON_DATALAKE_IN_PROGRESS,
                    "Data Lake vertical scale in progress", sdxCluster);
        } catch (NotFoundException e) {
            LOGGER.info("Cannot find stack on cloudbreak side {}", sdxCluster.getClusterName());
        } catch (WebApplicationException e) {
            String errorMessage = webApplicationExceptionMessageExtractor.getErrorMessage(e);
            LOGGER.info("Cannot vertical scale stack {} from cloudbreak: {}", sdxCluster.getStackId(), errorMessage, e);
            throw new RuntimeException(errorMessage);
        } catch (ProcessingException e) {
            LOGGER.info("Cannot delete stack {} from cloudbreak: {}", sdxCluster.getStackId(), e);
            throw new RuntimeException(e.getMessage());
        }
    }

    public StackV4Response waitCloudbreakClusterVerticalScale(Long id, PollingConfig pollingConfig) {
        SdxCluster sdxCluster = sdxService.getById(id);
        LOGGER.debug("Waiting for vertical scale flow");
        sdxWaitService.waitForCloudbreakFlow(id, pollingConfig, "Polling stack vertical scale flow");
        return ThreadBasedUserCrnProvider.doAsInternalActor(
                () -> stackV4Endpoint.get(WORKSPACE_ID, sdxCluster.getClusterName(), Collections.emptySet(), sdxCluster.getAccountId()));
    }

    public FlowIdentifier updateDisksDatalake(SdxCluster sdxCluster, DiskUpdateRequest updateRequest, String userCrn) {
        MDCBuilder.buildMdcContext(sdxCluster);
        validateDatalakeDiskUpdate(sdxCluster, updateRequest);
        return sdxReactorFlowManager.triggerDatalakeDiskUpdate(sdxCluster, updateRequest, userCrn);
    }

    private void validateDatalakeDiskUpdate(SdxCluster sdxCluster, DiskUpdateRequest updateRequest) {
        validateOnCore(sdxCluster, "Disk update",
                () -> stackV4Endpoint.validateDiskUpdateByCrnInternal(WORKSPACE_ID, sdxCluster.getStackCrn(), updateRequest));
    }

    public FlowIdentifier addVolumesDatalake(SdxCluster sdxCluster, StackAddVolumesRequest addVolumesRequest, String userCrn) {
        return sdxReactorFlowManager.triggerDatalakeAddVolumes(sdxCluster, addVolumesRequest, userCrn);
    }

    public FlowIdentifier updateRootVolumeDatalake(SdxCluster sdxCluster, DiskUpdateRequest updateRequest, String userCrn) {
        MDCBuilder.buildMdcContext(sdxCluster);
        validateDatalakeRootVolumeUpdate(sdxCluster, updateRequest);
        return sdxReactorFlowManager.triggerDatalakeRootVolumeUpdate(sdxCluster, updateRequest, userCrn);
    }

    private void validateDatalakeRootVolumeUpdate(SdxCluster sdxCluster, DiskUpdateRequest updateRequest) {
        validateOnCore(sdxCluster, "Root volume update",
                () -> stackV4Endpoint.validateRootVolumeUpdateByCrnInternal(WORKSPACE_ID, sdxCluster.getStackCrn(), updateRequest));
    }
}
