package com.sequenceiq.cloudbreak.cm;

import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status.UPDATE_IN_PROGRESS;
import static com.sequenceiq.cloudbreak.cm.DataView.FULL;
import static com.sequenceiq.cloudbreak.cm.DataView.SUMMARY;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_CM_CLUSTER_SERVICES_RESTARTING;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_CM_CLUSTER_SERVICES_ROLLING_RESTART;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.cloudera.api.swagger.ClustersResourceApi;
import com.cloudera.api.swagger.RoleCommandsResourceApi;
import com.cloudera.api.swagger.RolesResourceApi;
import com.cloudera.api.swagger.ServicesResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiBulkCommandList;
import com.cloudera.api.swagger.model.ApiCommand;
import com.cloudera.api.swagger.model.ApiCommandList;
import com.cloudera.api.swagger.model.ApiRestartClusterArgs;
import com.cloudera.api.swagger.model.ApiRole;
import com.cloudera.api.swagger.model.ApiRoleList;
import com.cloudera.api.swagger.model.ApiRoleNameList;
import com.cloudera.api.swagger.model.ApiRoleState;
import com.cloudera.api.swagger.model.ApiRolesToInclude;
import com.cloudera.api.swagger.model.ApiRollingRestartArgs;
import com.cloudera.api.swagger.model.ApiRollingRestartClusterArgs;
import com.cloudera.api.swagger.model.ApiService;
import com.cloudera.api.swagger.model.ApiServiceList;
import com.sequenceiq.cloudbreak.cloud.scheduler.CancellationException;
import com.sequenceiq.cloudbreak.cm.client.retry.ClouderaManagerApiFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerPollingServiceProvider;
import com.sequenceiq.cloudbreak.cm.polling.PollingResultErrorHandler;
import com.sequenceiq.cloudbreak.cm.util.ClouderaManagerApiExceptionUtil;
import com.sequenceiq.cloudbreak.dto.StackDtoDelegate;
import com.sequenceiq.cloudbreak.polling.ExtendedPollingResult;
import com.sequenceiq.cloudbreak.service.CloudbreakException;
import com.sequenceiq.cloudbreak.structuredevent.event.CloudbreakEventService;

@Component
public class ClouderaManagerRestartService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ClouderaManagerRestartService.class);

    private static final String RESTART_COMMAND_NAME = "Restart";

    private static final String ROLLING_RESTART_COMMAND_NAME = "RollingRestart";

    private static final Set<ApiRoleState> ACTIVE_ROLE_STATES = EnumSet.of(ApiRoleState.STARTED, ApiRoleState.STARTING, ApiRoleState.BUSY);

    @Inject
    private ClouderaManagerPollingServiceProvider clouderaManagerPollingServiceProvider;

    @Inject
    private PollingResultErrorHandler pollingResultErrorHandler;

    @Inject
    private CloudbreakEventService eventService;

    @Inject
    private ClouderaManagerApiFactory clouderaManagerApiFactory;

    public void doRestartServicesIfNeeded(ApiClient apiClient, StackDtoDelegate stack, boolean rollingRestartEnabled, boolean restartStaleOnly,
            Optional<List<String>> serviceNames)
            throws ApiException, CloudbreakException {
        LOGGER.debug("Restarting Cloudera Manager services, rollingRestartEnabled: {}", rollingRestartEnabled);
        ClustersResourceApi clustersResourceApi = clouderaManagerApiFactory.getClustersResourceApi(apiClient);
        Optional<ApiCommand> optionalActiveRestartCommand = findActiveRestartCommand(stack, clustersResourceApi, rollingRestartEnabled);
        if (optionalActiveRestartCommand.isPresent()) {
            LOGGER.debug("Restart for Cluster services is already running with id: [{}]", optionalActiveRestartCommand.get().getId());
            waitForRestartExecution(apiClient, stack, optionalActiveRestartCommand.get());
        } else {
            LOGGER.info("Calling restart command. rollingRestartEnabled {}", rollingRestartEnabled);
            ApiCommand restartCommand = rollingRestartEnabled ?
                    executeRollingRestartCommand(apiClient, stack, restartStaleOnly, clustersResourceApi) :
                    executeRestartCommand(stack, clustersResourceApi, serviceNames);
            eventService.fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(),
                    rollingRestartEnabled ? CLUSTER_CM_CLUSTER_SERVICES_ROLLING_RESTART : CLUSTER_CM_CLUSTER_SERVICES_RESTARTING);
            waitForRestartExecution(apiClient, stack, restartCommand);
        }
    }

    public void waitForRestartExecutionIfPresent(ApiClient apiClient, StackDtoDelegate stack, boolean rollingRestartEnabled)
            throws ApiException, CloudbreakException {
        ClustersResourceApi clustersResourceApi = clouderaManagerApiFactory.getClustersResourceApi(apiClient);
        Optional<ApiCommand> optionalRestartCommand = findActiveRestartCommand(stack, clustersResourceApi, rollingRestartEnabled);
        waitForRestartExecution(apiClient, stack, optionalRestartCommand.orElse(null));
    }

    public void restartServiceRoleByType(StackDtoDelegate stack, ApiClient apiClient, String serviceType, String roleType) {
        try {
            RolesResourceApi rolesResourceApi = clouderaManagerApiFactory.getRolesResourceApi(apiClient);
            String serviceName = getServiceNameByType(apiClient, stack.getName(), serviceType)
                    .orElseThrow(() -> new ClouderaManagerOperationFailedException(String.format("Cannot find CM service by role '%s' in cluster '%s'.",
                            serviceType, stack.getName())));
            ApiRoleList apiRoleList = rolesResourceApi.readRoles(stack.getName(), serviceName, String.format("type==%s", roleType), SUMMARY.name());
            if (apiRoleList.getItems() == null || apiRoleList.getItems().isEmpty()) {
                throw new ClouderaManagerOperationFailedException(String.format("Cannot find CM service role by type '%s' in cluster '%s'.",
                        roleType, stack.getName()));
            }
            ApiRoleNameList apiRoleNameList = new ApiRoleNameList();
            RoleCommandsResourceApi roleCommandsResourceApi = clouderaManagerApiFactory.getRoleCommandsResourceApi(apiClient);
            for (ApiRole apiRole : apiRoleList.getItems()) {
                apiRoleNameList.addItemsItem(apiRole.getName());
            }
            ApiBulkCommandList apiCommands = roleCommandsResourceApi.restartCommand(stack.getName(), serviceName, apiRoleNameList);
            for (ApiCommand apiCommand : apiCommands.getItems()) {
                waitForRestartExecution(apiClient, stack, apiCommand);
            }
        } catch (ApiException | CloudbreakException e) {
            LOGGER.info("Could not restart services", e);
            throw new ClouderaManagerOperationFailedException(ClouderaManagerApiExceptionUtil.extractMessage(e), e);
        }
    }

    public void rollingRestartServiceRolesByType(StackDtoDelegate stack, ApiClient apiClient, String serviceType, List<String> roleTypes,
            boolean staleConfigsOnly) {
        if (roleTypes.isEmpty()) {
            LOGGER.debug("No Kafka role types to rolling restart for service type {}.", serviceType);
            return;
        }
        try {
            String serviceName = getServiceNameByType(apiClient, stack.getName(), serviceType)
                    .orElseThrow(() -> new ClouderaManagerOperationFailedException(String.format("Cannot find CM service by role '%s' in cluster '%s'.",
                            serviceType, stack.getName())));
            Optional<ApiCommand> optionalActiveRollingRestartCommand = findActiveRollingRestartRoleCommand(stack, serviceName, apiClient);
            if (optionalActiveRollingRestartCommand.isPresent()) {
                LOGGER.debug("Rolling restart for service {} is already running with id: [{}]", serviceName,
                        optionalActiveRollingRestartCommand.get().getId());
                eventService.fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), CLUSTER_CM_CLUSTER_SERVICES_ROLLING_RESTART);
                waitForRestartExecution(apiClient, stack, optionalActiveRollingRestartCommand.get());
            } else {
                ApiCommand apiCommand = executeRollingRestartCommandByRoleTypes(apiClient, stack, serviceName, roleTypes, staleConfigsOnly);
                eventService.fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), CLUSTER_CM_CLUSTER_SERVICES_ROLLING_RESTART);
                waitForRestartExecution(apiClient, stack, apiCommand);
            }
        } catch (ApiException | CloudbreakException e) {
            LOGGER.info("Could not rolling restart {} role types for {} service type.", roleTypes, serviceType, e);
            throw new ClouderaManagerOperationFailedException(ClouderaManagerApiExceptionUtil.extractMessage(e), e);
        }
    }

    public void deployServiceClientConfig(StackDtoDelegate stack, ApiClient apiClient, String serviceType) {
        try {
            String serviceName = getServiceNameByType(apiClient, stack.getName(), serviceType)
                    .orElseThrow(() -> new ClouderaManagerOperationFailedException(String.format("Cannot find CM service by type '%s' in cluster '%s'.",
                            serviceType, stack.getName())));
            ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(apiClient);
            ApiCommand deployClientConfigCommand = servicesResourceApi.deployClientConfigCommand(stack.getName(), serviceName, new ApiRoleNameList());
            ExtendedPollingResult pollingResult = clouderaManagerPollingServiceProvider.startPollingCmClientConfigDeployment(stack, apiClient,
                    deployClientConfigCommand.getId());
            if (pollingResult.isExited()) {
                throw new CancellationException(String.format("Cluster was terminated while waiting for client configuration deployment of service '%s' "
                        + "in cluster '%s'.", serviceName, stack.getName()));
            } else if (pollingResult.isTimeout()) {
                throw new CloudbreakException(String.format("Timeout while Cloudera Manager was deploying client configuration of service '%s' "
                        + "in cluster '%s'.", serviceName, stack.getName()));
            }
        } catch (ApiException | CloudbreakException e) {
            LOGGER.warn("Could not deploy client configuration for '{}' service type in cluster '{}'.", serviceType, stack.getName(), e);
            throw new ClouderaManagerOperationFailedException(ClouderaManagerApiExceptionUtil.extractMessage(e), e);
        }
    }

    public Set<String> getActiveServiceRoleTypes(StackDtoDelegate stack, ApiClient apiClient, String serviceType, Set<String> roleTypes) {
        return getMatchingServiceRoleTypes(stack, apiClient, serviceType, roleTypes, this::isActive, "active");
    }

    public Set<String> getInactiveServiceRoleTypes(StackDtoDelegate stack, ApiClient apiClient, String serviceType, Set<String> roleTypes) {
        return getMatchingServiceRoleTypes(stack, apiClient, serviceType, roleTypes, this::isNotActive, "inactive");
    }

    private boolean isActive(ApiRole role) {
        return ACTIVE_ROLE_STATES.contains(role.getRoleState());
    }

    private boolean isNotActive(ApiRole role) {
        return !isActive(role);
    }

    private Set<String> getMatchingServiceRoleTypes(StackDtoDelegate stack, ApiClient apiClient, String serviceType, Set<String> roleTypes,
            Predicate<ApiRole> roleMatcher, String roleTypeDescription) {
        if (roleTypes.isEmpty()) {
            return Set.of();
        }
        try {
            Optional<String> serviceName = getServiceNameByType(apiClient, stack.getName(), serviceType);
            if (serviceName.isEmpty()) {
                return Set.of();
            }
            RolesResourceApi rolesResourceApi = clouderaManagerApiFactory.getRolesResourceApi(apiClient);
            ApiRoleList apiRoleList = rolesResourceApi.readRoles(stack.getName(), serviceName.get(), "", FULL.name());
            if (apiRoleList.getItems() == null || apiRoleList.getItems().isEmpty()) {
                return Set.of();
            }
            return apiRoleList.getItems().stream()
                    .filter(apiRole -> roleTypes.contains(apiRole.getType()))
                    .filter(roleMatcher)
                    .map(ApiRole::getType)
                    .collect(Collectors.toSet());
        } catch (ApiException e) {
            LOGGER.info("Could not read {} role types for {} service type.", roleTypeDescription, serviceType, e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    private Optional<String> getServiceNameByType(ApiClient apiClient, String clusterName, String serviceType) throws ApiException {
        ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(apiClient);
        ApiServiceList apiServiceList = servicesResourceApi.readServices(clusterName, SUMMARY.name());
        return apiServiceList.getItems().stream()
                .filter(apiService -> serviceType.equals(apiService.getType()))
                .map(ApiService::getName)
                .findFirst();
    }

    private void waitForRestartExecution(ApiClient apiClient, StackDtoDelegate stack, ApiCommand restartCommand) throws CloudbreakException {
        if (Objects.isNull(restartCommand)) {
            LOGGER.debug("There is no running restart command.");
        } else {
            LOGGER.debug("Start polling restart command. The command ID is: {}", restartCommand.getId());
            ExtendedPollingResult pollingResult = clouderaManagerPollingServiceProvider.startPollingCmServicesRestart(stack, apiClient, restartCommand.getId());
            pollingResultErrorHandler.handlePollingResult(pollingResult, "Cluster was terminated while restarting services.",
                    "Timeout happened while restarting services.");
        }
    }

    private ApiCommand executeRollingRestartCommand(ApiClient apiClient, StackDtoDelegate stack, boolean restartStaleOnly,
            ClustersResourceApi clustersResourceApi) throws ApiException {
        List<String> serviceNamesToRollingRestart = readServices(stack, apiClient).stream().map(ApiService::getName).collect(Collectors.toList());
        ApiRollingRestartClusterArgs rollingRestartClusterArgs = new ApiRollingRestartClusterArgs();
        rollingRestartClusterArgs.setSlaveBatchSize(BigDecimal.ONE);
        rollingRestartClusterArgs.setRolesToInclude(ApiRolesToInclude.ALL_ROLES);
        rollingRestartClusterArgs.setRestartServiceNames(serviceNamesToRollingRestart);
        rollingRestartClusterArgs.setStaleConfigsOnly(restartStaleOnly);
        rollingRestartClusterArgs.setRedeployClientConfiguration(true);

        return clustersResourceApi.rollingRestart(stack.getName(), rollingRestartClusterArgs);
    }

    private ApiCommand executeRollingRestartCommandByRoleTypes(ApiClient apiClient, StackDtoDelegate stack, String serviceName, List<String> roleTypes,
            boolean staleConfigsOnly) throws ApiException {
        ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(apiClient);
        ApiRollingRestartArgs apiRollingRestartArgs = new ApiRollingRestartArgs();
        apiRollingRestartArgs.setRestartRoleTypes(roleTypes);
        apiRollingRestartArgs.setStaleConfigsOnly(staleConfigsOnly);

        return servicesResourceApi.rollingRestart(stack.getName(), serviceName, apiRollingRestartArgs);
    }

    private ApiCommand executeRestartCommand(StackDtoDelegate stack, ClustersResourceApi clustersResourceApi, Optional<List<String>> serviceNames)
            throws ApiException {
        ApiRestartClusterArgs restartClusterArgs = new ApiRestartClusterArgs();
        restartClusterArgs.setRedeployClientConfiguration(true);
        serviceNames.ifPresent(restartClusterArgs::setRestartServiceNames);
        return clustersResourceApi.restartCommand(stack.getName(), restartClusterArgs);
    }

    private Optional<ApiCommand> findActiveRestartCommand(StackDtoDelegate stack, ClustersResourceApi clustersResourceApi, boolean rollingRestartEnabled)
            throws ApiException {
        String restartCommandName = determineRestartCommandName(rollingRestartEnabled);
        ApiCommandList apiCommandList = clustersResourceApi.listActiveCommands(stack.getName(), SUMMARY.name(), null);
        return apiCommandList.getItems().stream()
                .filter(cmd -> restartCommandName.equals(cmd.getName())).findFirst();
    }

    private String determineRestartCommandName(boolean rollingRestartEnabled) {
        return rollingRestartEnabled ? ROLLING_RESTART_COMMAND_NAME : RESTART_COMMAND_NAME;
    }

    private Optional<ApiCommand> findActiveRollingRestartRoleCommand(StackDtoDelegate stack, String serviceName, ApiClient apiClient)
            throws ApiException {
        ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(apiClient);
        ApiCommandList apiCommandList = servicesResourceApi.listActiveCommands(stack.getName(), serviceName, ROLLING_RESTART_COMMAND_NAME, SUMMARY.name());
        return apiCommandList.getItems().stream().findFirst();
    }

    private Collection<ApiService> readServices(StackDtoDelegate stack, ApiClient apiClient) throws ApiException {
        ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(apiClient);
        return servicesResourceApi.readServices(stack.getName(), SUMMARY.name()).getItems();
    }
}
