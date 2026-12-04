package com.sequenceiq.redbeams.service.stack;

import java.util.List;
import java.util.Optional;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.common.database.MajorVersion;
import com.sequenceiq.cloudbreak.common.database.TargetMajorVersion;
import com.sequenceiq.cloudbreak.logger.MDCBuilder;
import com.sequenceiq.cloudbreak.util.MajorVersionComparator;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.flow.api.model.FlowProgressResponse;
import com.sequenceiq.flow.api.model.FlowType;
import com.sequenceiq.flow.api.model.operation.OperationView;
import com.sequenceiq.flow.event.EventSelectorUtil;
import com.sequenceiq.redbeams.domain.stack.DBStack;
import com.sequenceiq.redbeams.domain.upgrade.UpgradeDatabaseRequest;
import com.sequenceiq.redbeams.domain.upgrade.UpgradeDatabaseResponse;
import com.sequenceiq.redbeams.dto.UpgradeDatabaseMigrationParams;
import com.sequenceiq.redbeams.flow.RedbeamsFlowManager;
import com.sequenceiq.redbeams.flow.redbeams.upgrade.RedbeamsValidateUpgradeCleanupEvent;
import com.sequenceiq.redbeams.flow.redbeams.upgrade.RedbeamsValidateUpgradeEvent;
import com.sequenceiq.redbeams.flow.redbeams.upgrade.chain.RedbeamsUpgradeFlowChainTriggerEvent;
import com.sequenceiq.redbeams.flow.redbeams.upgrade.event.RedbeamsStartValidateUpgradeCleanupRequest;
import com.sequenceiq.redbeams.flow.redbeams.upgrade.event.RedbeamsStartValidateUpgradeRequest;
import com.sequenceiq.redbeams.service.network.NetworkBuilderService;
import com.sequenceiq.redbeams.service.operation.OperationService;

@Service
public class RedbeamsUpgradeService {

    private static final Logger LOGGER = LoggerFactory.getLogger(RedbeamsUpgradeService.class);

    @Inject
    private DBStackService dbStackService;

    @Inject
    private RedbeamsFlowManager flowManager;

    @Inject
    private NetworkBuilderService networkBuilderService;

    @Inject
    private OperationService operationService;

    public UpgradeDatabaseResponse validateUpgradeDatabaseServer(String crn, UpgradeDatabaseRequest upgradeDatabaseRequest) {
        DBStack dbStack = dbStackService.getByCrn(crn);
        MDCBuilder.buildMdcContext(dbStack);
        MajorVersion currentVersion = dbStack.getMajorVersion();
        TargetMajorVersion targetVersion = upgradeDatabaseRequest.getTargetMajorVersion();
        boolean forced = upgradeDatabaseRequest.isForced();

        LOGGER.debug("Validate upgrade called for: {}, with target version: {}, current version is: {}, forced: {}", dbStack, targetVersion,
                currentVersion, forced);

        Optional<UpgradeDatabaseResponse> responseWithoutNewFlow = getResponseWithoutNewUpgradeFlow(crn, dbStack, currentVersion, targetVersion, forced);
        if (responseWithoutNewFlow.isPresent()) {
            return responseWithoutNewFlow.get();
        } else {
            networkBuilderService.updateNetworkSubnets(dbStack);
            UpgradeDatabaseMigrationParams migrationParams =
                    UpgradeDatabaseMigrationParams.fromDatabaseServer(upgradeDatabaseRequest.getMigratedDatabaseServer());
            RedbeamsStartValidateUpgradeRequest startRequest = new RedbeamsStartValidateUpgradeRequest(dbStack.getId(),
                        targetVersion, migrationParams);
            FlowIdentifier flowId = flowManager.notify(RedbeamsValidateUpgradeEvent.REDBEAMS_START_VALIDATE_UPGRADE_EVENT.selector(), startRequest);
            return new UpgradeDatabaseResponse(flowId, currentVersion);
        }
    }

    public UpgradeDatabaseResponse validateUpgradeDatabaseServerCleanup(String crn) {
        DBStack dbStack = dbStackService.getByCrn(crn);
        MDCBuilder.buildMdcContext(dbStack);
        MajorVersion currentVersion = dbStack.getMajorVersion();

        LOGGER.debug("Validate upgrade cleanup called for: {}, current version is: {}", dbStack, currentVersion);

        Optional<UpgradeDatabaseResponse> runningFlowResponse = findRunningUpgradeFlow(crn, dbStack, currentVersion);
        if (runningFlowResponse.isPresent()) {
            return runningFlowResponse.get();
        } else {
            RedbeamsStartValidateUpgradeCleanupRequest startRequest = new RedbeamsStartValidateUpgradeCleanupRequest(dbStack.getId());
            FlowIdentifier flowId = flowManager.notify(RedbeamsValidateUpgradeCleanupEvent.REDBEAMS_START_VALIDATE_UPGRADE_CLEANUP_EVENT.selector(),
                    startRequest);
            return new UpgradeDatabaseResponse(flowId, currentVersion);
        }
    }

    public UpgradeDatabaseResponse upgradeDatabaseServer(String crn, UpgradeDatabaseRequest upgradeDatabaseRequest) {
        DBStack dbStack = dbStackService.getByCrn(crn);
        MDCBuilder.buildMdcContext(dbStack);

        MajorVersion currentVersion = dbStack.getMajorVersion();
        TargetMajorVersion targetVersion = upgradeDatabaseRequest.getTargetMajorVersion();
        boolean forced = upgradeDatabaseRequest.isForced();

        LOGGER.debug("Upgrade called for: {}, with target version: {}, current version is: {}, forced: {}", dbStack, targetVersion, currentVersion, forced);

        Optional<UpgradeDatabaseResponse> responseWithoutNewFlow = getResponseWithoutNewUpgradeFlow(crn, dbStack, currentVersion, targetVersion, forced);
        if (responseWithoutNewFlow.isPresent()) {
            return responseWithoutNewFlow.get();
        } else {
            networkBuilderService.updateNetworkSubnets(dbStack);
            String selector = EventSelectorUtil.selector(RedbeamsUpgradeFlowChainTriggerEvent.class);
            RedbeamsUpgradeFlowChainTriggerEvent chainTriggerEvent = new RedbeamsUpgradeFlowChainTriggerEvent(selector, dbStack.getId(),
                    targetVersion, UpgradeDatabaseMigrationParams.fromDatabaseServer(upgradeDatabaseRequest.getMigratedDatabaseServer()));
            FlowIdentifier flowId = flowManager.notify(selector, chainTriggerEvent);
            return new UpgradeDatabaseResponse(flowId, currentVersion);
        }
    }

    private Optional<UpgradeDatabaseResponse> getResponseWithoutNewUpgradeFlow(String crn, DBStack dbStack, MajorVersion currentVersion,
            TargetMajorVersion targetVersion, boolean forced) {
        if (dbStack.getStatus().isUpgradeInProgress()) {
            return findRunningUpgradeFlow(crn, dbStack, currentVersion);
        } else if (isUpgradeNeeded(currentVersion, targetVersion, forced)) {
            return Optional.empty();
        } else {
            return Optional.of(handleAlreadyUpgraded(crn, currentVersion));
        }
    }

    private Optional<UpgradeDatabaseResponse> findRunningUpgradeFlow(String crn, DBStack dbStack, MajorVersion currentVersion) {
        if (dbStack.getStatus().isUpgradeInProgress()) {
            OperationView operationView = operationService.getOperationProgressByResourceCrn(crn, false);
            if (operationView.getProgressStatus().isRunning()) {
                return Optional.of(handleRunningFlow(crn, currentVersion, operationView));
            } else {
                LOGGER.warn("[INVESTIGATE] DatabaseServer with crn {} has {} status but no running flows so re-triggering the upgrade flow now", crn,
                        dbStack.getStatus());
            }
        }
        return Optional.empty();
    }

    private UpgradeDatabaseResponse handleAlreadyUpgraded(String crn, MajorVersion currentVersion) {
        String message = String.format("DatabaseServer with crn %s is already on version %s, upgrade is not necessary.",
                crn, currentVersion.getVersion());
        LOGGER.debug(message);
        return new UpgradeDatabaseResponse(message, currentVersion);
    }

    private UpgradeDatabaseResponse handleRunningFlow(String crn, MajorVersion currentVersion, OperationView operationView) {
        String message = String.format("DatabaseServer with crn %s is already being upgraded.", crn);
        LOGGER.debug(message);
        String operationId = operationView.getOperationId();
        List<FlowProgressResponse> operations = operationView.getOperations();
        FlowProgressResponse lastFlowProgress = operations.getLast();
        FlowIdentifier identifier = StringUtils.isBlank(lastFlowProgress.getFlowChainId()) ?
                new FlowIdentifier(FlowType.FLOW, operationId) :
                new FlowIdentifier(FlowType.FLOW_CHAIN, operationId);
        return new UpgradeDatabaseResponse(message, identifier, currentVersion);
    }

    private boolean isUpgradeNeeded(MajorVersion currentVersion, TargetMajorVersion targetMajorVersion, boolean forced) {
        MajorVersionComparator majorVersionComparator = new MajorVersionComparator();
        int compareResult = majorVersionComparator.compare(currentVersion, targetMajorVersion.convertToMajorVersion());
        boolean upgradeNeeded = compareResult < 0 || (forced && compareResult == 0);
        LOGGER.debug("Comparing current and target versions. Current version is {}, and target version is {}, forced is {}, isUpgradeNeeded: {}",
                currentVersion, targetMajorVersion, forced, upgradeNeeded);
        return upgradeNeeded;
    }
}
