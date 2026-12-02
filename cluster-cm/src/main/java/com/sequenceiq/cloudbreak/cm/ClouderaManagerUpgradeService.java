package com.sequenceiq.cloudbreak.cm;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.inject.Inject;

import org.apache.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.cloudera.api.swagger.ClustersResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiCdhUpgradeArgs;
import com.cloudera.api.swagger.model.ApiCommand;
import com.cloudera.api.swagger.model.ApiRollingUpgradeClusterArgs;
import com.sequenceiq.cloudbreak.cm.commands.SyncApiCommandRetriever;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerPollingServiceProvider;
import com.sequenceiq.cloudbreak.cm.polling.PollingResultErrorHandler;
import com.sequenceiq.cloudbreak.cm.util.ClouderaManagerApiExceptionUtil;
import com.sequenceiq.cloudbreak.dto.StackDtoDelegate;
import com.sequenceiq.cloudbreak.polling.ExtendedPollingResult;
import com.sequenceiq.cloudbreak.service.CloudbreakException;

@Service
class ClouderaManagerUpgradeService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ClouderaManagerUpgradeService.class);

    private static final String RUNTIME_UPGRADE_COMMAND = "UpgradeCluster";

    private static final String POST_RUNTIME_UPGRADE_COMMAND = "PostClouderaRuntimeUpgradeCommand";

    private static final String ALREADY_UPGRADED_MESSAGE = "Cannot upgrade because the version is already CDH";

    private static final String SESSION_NOT_FOUND_MESSAGE = "Session not found";

    @Inject
    private ClouderaManagerPollingServiceProvider clouderaManagerPollingServiceProvider;

    @Inject
    private PollingResultErrorHandler pollingResultErrorHandler;

    @Inject
    private SyncApiCommandRetriever syncApiCommandRetriever;

    @Inject
    private ClouderaManagerCommandsService clouderaManagerCommandsService;

    void callUpgradeCdhCommand(String stackProductVersion, ClustersResourceApi clustersResourceApi, StackDtoDelegate stack, ApiClient apiClient,
            boolean rollingUpgradeEnabled) throws ApiException, CloudbreakException {
        LOGGER.info("Upgrading the CDP Runtime...");
        AtomicReference<Optional<Long>> earlierUpgradeCommandId = new AtomicReference<>(Optional.empty());
        try {
            tryCallUpgradeCdhCommand(earlierUpgradeCommandId, stackProductVersion, clustersResourceApi, stack, apiClient, rollingUpgradeEnabled);
        } catch (ApiException ex) {
            if (isAlreadyUpgraded(ex)) {
                LOGGER.info("The Runtime has already been upgraded to {}", stackProductVersion);
            } else {
                throw ex;
            }
        } catch (ClouderaManagerOperationFailedException e) {
            LOGGER.warn("First attempt to upgrade CDP Runtime failed, retrying once...", e);
            tryCallUpgradeCdhCommand(earlierUpgradeCommandId, stackProductVersion, clustersResourceApi, stack, apiClient, rollingUpgradeEnabled);
        }
        LOGGER.info("Runtime is successfully upgraded!");
    }

    private void tryCallUpgradeCdhCommand(AtomicReference<Optional<Long>> earlierUpgradeCommandId, String stackProductVersion,
            ClustersResourceApi clustersResourceApi, StackDtoDelegate stack, ApiClient apiClient, boolean rollingUpgradeEnabled)
            throws ApiException, CloudbreakException {
        Long upgradeCommandId = determineUpgradeLogic(earlierUpgradeCommandId.get(), stackProductVersion, clustersResourceApi, stack, apiClient, false,
                rollingUpgradeEnabled);
        earlierUpgradeCommandId.set(Optional.of(upgradeCommandId));
        ExtendedPollingResult pollingResult = startPollingCdpRuntimeUpgrade(stack, apiClient, rollingUpgradeEnabled, upgradeCommandId);
        pollingResultErrorHandler.handlePollingResult(pollingResult,
                "Cluster was terminated while waiting for CDP Runtime to be upgraded",
                "Timeout during CDP Runtime upgrade.");
    }

    void callPostRuntimeUpgradeCommand(ClustersResourceApi clustersResourceApi, StackDtoDelegate stack, ApiClient apiClient)
            throws ApiException, CloudbreakException {
        LOGGER.info("Call post runtime upgrade command after maintenance upgrade");
        Long upgradeCommandId = determineUpgradeLogic(Optional.empty(), "", clustersResourceApi, stack, apiClient, true, false);
        ExtendedPollingResult pollingResult = startPollingCdpRuntimeUpgrade(stack, apiClient, false, upgradeCommandId);
        pollingResultErrorHandler.handlePollingResult(pollingResult.getPollingResult(), "Cluster was terminated while waiting for CDP Runtime to be upgraded",
                "Timeout during CDP Runtime upgrade.");
        LOGGER.info("Runtime is successfully upgraded!");
    }

    private Long determineUpgradeLogic(Optional<Long> earlierUpgradeCommandId, String stackProductVersion, ClustersResourceApi clustersResourceApi,
            StackDtoDelegate stack, ApiClient apiClient, boolean postRuntimeUpgrade, boolean rollingUpgradeEnabled)
            throws ApiException, CloudbreakException {
        String command = postRuntimeUpgrade ? POST_RUNTIME_UPGRADE_COMMAND : RUNTIME_UPGRADE_COMMAND;
        LOGGER.debug("Upgrade command to execute: {}", command);
        Optional<Long> optionalUpgradeCommand = earlierUpgradeCommandId.or(() -> findUpgradeApiCommandId(clustersResourceApi, stack, command));
        Long upgradeCommandId;
        if (optionalUpgradeCommand.isPresent()) {
            upgradeCommandId = optionalUpgradeCommand.get();
            ApiCommand upgradeCommand = clouderaManagerCommandsService.getApiCommand(apiClient, upgradeCommandId);
            boolean commandActive = Boolean.TRUE.equals(upgradeCommand.isActive());
            boolean commandSuccess = Boolean.TRUE.equals(upgradeCommand.isSuccess());
            boolean commandCanRetry = Boolean.TRUE.equals(upgradeCommand.isCanRetry());
            if (commandActive) {
                LOGGER.debug("Upgrade of CDP Runtime is already running with id: [{}]", upgradeCommandId);
            } else {
                if (!commandSuccess && commandCanRetry) {
                    LOGGER.debug("Retrying previous failed upgrade with command id {}", upgradeCommandId);
                    upgradeCommandId = retryOrResubmitUpgrade(apiClient, upgradeCommandId, stackProductVersion, clustersResourceApi, stack,
                            postRuntimeUpgrade, rollingUpgradeEnabled);
                } else if (earlierUpgradeCommandId.isEmpty()) {
                    LOGGER.debug("Last upgrade command ({}) is not active, was{} successful and is{} retryable, submitting it now", upgradeCommandId,
                            commandSuccess ? "" : " not",
                            commandCanRetry ? "" : " not");
                    upgradeCommandId = executeUpgrade(stackProductVersion, clustersResourceApi, stack, postRuntimeUpgrade, rollingUpgradeEnabled);
                }
            }
        } else {
            LOGGER.debug("There is no upgrade command submitted yet, submitting it now");
            upgradeCommandId = executeUpgrade(stackProductVersion, clustersResourceApi, stack, postRuntimeUpgrade, rollingUpgradeEnabled);
        }
        return upgradeCommandId;
    }

    private Long retryOrResubmitUpgrade(ApiClient apiClient, Long upgradeCommandId, String stackProductVersion, ClustersResourceApi clustersResourceApi,
            StackDtoDelegate stack, boolean postRuntimeUpgrade, boolean rollingUpgradeEnabled) throws ApiException, CloudbreakException {
        try {
            return clouderaManagerCommandsService.retryApiCommand(apiClient, upgradeCommandId).getId();
        } catch (ApiException e) {
            if (isRetryRejectedForMissingSession(e)) {
                LOGGER.warn("Cloudera Manager refused to retry command {}: {}. Submitting a new upgrade instead.", upgradeCommandId,
                        ClouderaManagerApiExceptionUtil.extractMessage(e));
                return resubmitUpgrade(upgradeCommandId, stackProductVersion, clustersResourceApi, stack, postRuntimeUpgrade, rollingUpgradeEnabled);
            }
            throw e;
        }
    }

    private boolean isRetryRejectedForMissingSession(ApiException e) {
        if (HttpStatus.SC_BAD_REQUEST != e.getCode()) {
            return false;
        }
        String message = ClouderaManagerApiExceptionUtil.extractMessage(e);
        return message != null && message.contains(SESSION_NOT_FOUND_MESSAGE);
    }

    private Long resubmitUpgrade(Long upgradeCommandId, String stackProductVersion, ClustersResourceApi clustersResourceApi, StackDtoDelegate stack,
            boolean postRuntimeUpgrade, boolean rollingUpgradeEnabled) throws ApiException, CloudbreakException {
        try {
            return executeUpgrade(stackProductVersion, clustersResourceApi, stack, postRuntimeUpgrade, rollingUpgradeEnabled);
        } catch (ApiException e) {
            if (HttpStatus.SC_BAD_REQUEST == e.getCode() || isAlreadyUpgraded(e)) {
                throw new CloudbreakException(String.format("Cloudera Manager refused to retry the failed %s command %s and rejected a new one: %s. "
                        + "Check the upgrade commands of the cluster in Cloudera Manager and resolve the reported problem, then retry the upgrade.",
                        postRuntimeUpgrade ? POST_RUNTIME_UPGRADE_COMMAND : RUNTIME_UPGRADE_COMMAND, upgradeCommandId,
                        ClouderaManagerApiExceptionUtil.extractMessage(e)), e);
            }
            throw e;
        }
    }

    private boolean isAlreadyUpgraded(ApiException e) {
        String responseBody = e.getResponseBody();
        return StringUtils.hasText(responseBody) && responseBody.contains(ALREADY_UPGRADED_MESSAGE);
    }

    private Long executeUpgrade(String stackProductVersion, ClustersResourceApi clustersResourceApi, StackDtoDelegate stack,
            boolean postRuntimeUpgrade, boolean rollingUpgradeEnabled) throws ApiException {
        Long upgradeCommandId;
        if (postRuntimeUpgrade) {
            LOGGER.debug("Calling post upgrade with command {}", POST_RUNTIME_UPGRADE_COMMAND);
            upgradeCommandId = callPostUpgrade(clustersResourceApi, stack);
        } else {
            LOGGER.debug("Calling upgrade with command {}", RUNTIME_UPGRADE_COMMAND);
            upgradeCommandId = callUpgrade(stackProductVersion, clustersResourceApi, stack, rollingUpgradeEnabled);
        }
        return upgradeCommandId;
    }

    private Long callUpgrade(String stackProductVersion, ClustersResourceApi clustersResourceApi, StackDtoDelegate stack, boolean rollingUpgradeEnabled)
            throws ApiException {
        ApiCdhUpgradeArgs upgradeArgs = new ApiCdhUpgradeArgs();
        upgradeArgs.setCdhParcelVersion(stackProductVersion);
        if (rollingUpgradeEnabled) {
            LOGGER.debug("Rolling upgrade is enabled for CDH upgrade command.");
            upgradeArgs.setRollingRestartArgs(new ApiRollingUpgradeClusterArgs());
        }
        return clustersResourceApi.upgradeCdhCommand(stack.getName(), upgradeArgs).getId();
    }

    private Long callPostUpgrade(ClustersResourceApi clustersResourceApi, StackDtoDelegate stack) throws ApiException {
        return clustersResourceApi.postClouderaRuntimeUpgrade(stack.getName()).getId();
    }

    private ExtendedPollingResult startPollingCdpRuntimeUpgrade(StackDtoDelegate stack, ApiClient apiClient, boolean rollingUpgradeEnabled,
            Long upgradeCommandId) {
        return clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, upgradeCommandId, rollingUpgradeEnabled);
    }

    private Optional<Long> findUpgradeApiCommandId(ClustersResourceApi clustersResourceApi, StackDtoDelegate stack, String command) {
        try {
            return syncApiCommandRetriever.getCommandId(command, clustersResourceApi, stack.getStack());
        } catch (CloudbreakException | ApiException e) {
            LOGGER.warn("Unexpected error during CM command table fetching, assuming no such command exists", e);
            return Optional.empty();
        }
    }

}
