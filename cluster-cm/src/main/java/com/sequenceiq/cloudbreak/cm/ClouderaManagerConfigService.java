package com.sequenceiq.cloudbreak.cm;

import static com.sequenceiq.cloudbreak.cmtemplate.CMRepositoryVersionUtil.isVersionNewerOrEqualThanLimited;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;

import com.cloudera.api.swagger.ClouderaManagerResourceApi;
import com.cloudera.api.swagger.RoleConfigGroupsResourceApi;
import com.cloudera.api.swagger.RolesResourceApi;
import com.cloudera.api.swagger.ServicesResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiConfig;
import com.cloudera.api.swagger.model.ApiConfigList;
import com.cloudera.api.swagger.model.ApiRole;
import com.cloudera.api.swagger.model.ApiRoleConfigGroup;
import com.cloudera.api.swagger.model.ApiRoleConfigGroupList;
import com.cloudera.api.swagger.model.ApiRoleConfigGroupRef;
import com.cloudera.api.swagger.model.ApiRoleList;
import com.cloudera.api.swagger.model.ApiService;
import com.cloudera.api.swagger.model.ApiServiceConfig;
import com.cloudera.api.swagger.model.ApiServiceList;
import com.cloudera.api.swagger.model.ApiVersionInfo;
import com.google.common.base.Joiner;
import com.sequenceiq.cloudbreak.cm.client.retry.ClouderaManagerApiFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.util.ClouderaManagerApiExceptionUtil;
import com.sequenceiq.cloudbreak.common.exception.NotFoundException;
import com.sequenceiq.cloudbreak.common.type.Versioned;
import com.sequenceiq.cloudbreak.service.CloudbreakException;

@Service
public class ClouderaManagerConfigService {

    static final String KNOX_AUTORESTART_ON_STOP = "autorestart_on_stop";

    private static final Logger LOGGER = LoggerFactory.getLogger(ClouderaManagerConfigService.class);

    private static final String KNOX_SERVICE = "KNOX";

    private static final int BACKOFF = 5000;

    @Inject
    private ClouderaManagerApiFactory clouderaManagerApiFactory;

    public void modifyKnoxAutoRestartIfCmVersionAtLeast(Versioned versionAtLeast, ApiClient client, String clusterName, boolean enabled) {
        try {
            ClouderaManagerResourceApi resourceApiInstance = clouderaManagerApiFactory.getClouderaManagerResourceApi(client);
            ApiVersionInfo versionInfo = resourceApiInstance.getVersion();
            LOGGER.debug("CM version is {}, used version string {}", versionInfo, versionInfo.getVersion());
            if (isVersionNewerOrEqualThanLimited(versionInfo.getVersion(), versionAtLeast)) {
                modifyKnoxAutorestart(client, clusterName, enabled);
            }
        } catch (ApiException e) {
            LOGGER.debug("Failed to initialize CM client.", e);
        }
    }

    private void modifyKnoxAutorestart(ApiClient client, String clusterName, boolean autorestart) {
        ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(client);
        LOGGER.info("Try to modify Knox auto restart to {}", autorestart);
        getServiceName(clusterName, KNOX_SERVICE, servicesResourceApi)
                .ifPresentOrElse(
                        modifyKnoxAutorestart(clusterName, servicesResourceApi, autorestart),
                        () -> LOGGER.info("KNOX service name is missing, skip modifying the autorestart property."));
    }

    private Consumer<String> modifyKnoxAutorestart(String clusterName, ServicesResourceApi servicesResourceApi, boolean autorestart) {
        return knoxServiceName -> {
            ApiConfig autorestartConfig = new ApiConfig().name(KNOX_AUTORESTART_ON_STOP).value(Boolean.valueOf(autorestart).toString());
            ApiServiceConfig apiServiceConfig = new ApiServiceConfig();
            apiServiceConfig.addItemsItem(autorestartConfig);
            try {
                servicesResourceApi.updateServiceConfig(clusterName, knoxServiceName, apiServiceConfig, "");
            } catch (ApiException e) {
                LOGGER.debug("Failed to set autorestart_on_stop to KNOX in Cloudera Manager.", e);
            }
        };
    }

    public void modifyServiceConfig(ApiClient client, String clusterName, String serviceType, Map<String, String> config) throws CloudbreakException {
        ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(client);
        LOGGER.info("Trying to modify config: {} for service {}", config, serviceType);
        getServiceName(clusterName, serviceType, servicesResourceApi)
                .ifPresentOrElse(
                        modifyServiceConfig(clusterName, servicesResourceApi, config),
                        () -> {
                            LOGGER.info("{} service name is missing, skip modification.", serviceType);
                            throw new ClouderaManagerOperationFailedException(String.format("Service of type: %s is not found", serviceType));
                        });
    }

    private Consumer<String> modifyServiceConfig(String clusterName, ServicesResourceApi servicesResourceApi, Map<String, String> config) {
        ApiServiceConfig apiServiceConfig = new ApiServiceConfig();
        return serviceName -> {
            config.forEach((key, value) -> {
                apiServiceConfig.addItemsItem(new ApiConfig().name(key).value(value));
            });
            try {
                servicesResourceApi.updateServiceConfig(clusterName, serviceName, apiServiceConfig, "");
            } catch (ApiException e) {
                LOGGER.error("Failed to set configs {} for service {}", config, serviceName, e);
                throw new ClouderaManagerOperationFailedException(e);
            }
        };
    }

    public Optional<String> getServiceName(ApiClient client, String clusterName, String serviceType) {
        return getServiceName(clusterName, serviceType, clouderaManagerApiFactory.getServicesResourceApi(client));
    }

    Optional<String> getServiceName(String clusterName, String serviceType, ServicesResourceApi servicesResourceApi) {
        Objects.requireNonNull(serviceType);
        try {
            LOGGER.debug("Looking for service of type {} in cluster {}", serviceType, clusterName);
            ApiServiceList serviceList = servicesResourceApi.readServices(clusterName, DataView.SUMMARY.name());
            return serviceList.getItems().stream()
                    .filter(service -> serviceType.equalsIgnoreCase(service.getType()))
                    .map(ApiService::getName)
                    .findFirst();
        } catch (ApiException e) {
            LOGGER.debug("Failed to get {} service name from Cloudera Manager.", serviceType, e);
            return Optional.empty();
        }
    }

    public Optional<String> getRoleConfigValueByServiceType(ApiClient apiClient, String clusterName, String roleType, String serviceType, String configName) {
        LOGGER.debug("Looking for configuration: {} for cluster {}, roleType {}, and serviceType {}", configName, clusterName, roleType, serviceType);
        RoleConfigGroupsResourceApi roleConfigGroupsResourceApi = clouderaManagerApiFactory.getRoleConfigGroupsResourceApi(apiClient);
        ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(apiClient);
        try {
            String serviceName = getServiceNameValue(clusterName, serviceType, servicesResourceApi);
            String roleConfigGroupName = getRoleConfigGroupNameByTypeAndServiceName(roleType, clusterName, serviceName, roleConfigGroupsResourceApi);
            ApiConfigList roleConfig = roleConfigGroupsResourceApi.readConfig(clusterName, roleConfigGroupName, serviceName, "full");
            return roleConfig.getItems().stream()
                    .filter(apiConfig -> configName.equals(apiConfig.getName()))
                    .map(apiConfig -> Optional.ofNullable(apiConfig.getValue()).orElse(apiConfig.getDefault()))
                    .findFirst();
        } catch (ApiException | NotFoundException e) {
            LOGGER.debug("Failed to get configuration: {} for cluster {}, roleType {}, and serviceType {}", configName, clusterName, roleType, serviceType, e);
            return Optional.empty();
        }
    }

    public void updateRoleConfigByServiceType(ApiClient apiClient, String clusterName, String roleType, String serviceType, Map<String, String> config)
            throws CloudbreakException {
        LOGGER.debug("Updating role config for cluster {}, roleType {}, serviceType {}, config keys: {}",
                clusterName, roleType, serviceType, config.keySet());
        RoleConfigGroupsResourceApi roleConfigGroupsResourceApi = clouderaManagerApiFactory.getRoleConfigGroupsResourceApi(apiClient);
        ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(apiClient);
        try {
            String serviceName = getServiceNameValue(clusterName, serviceType, servicesResourceApi);
            String roleConfigGroupName = getRoleConfigGroupNameByTypeAndServiceName(roleType, clusterName, serviceName, roleConfigGroupsResourceApi);
            modifyRoleConfigGroup(apiClient, clusterName, serviceName, roleConfigGroupName, config);
        } catch (ApiException | NotFoundException e) {
            LOGGER.error("Failed to update role config for cluster {}, roleType {}, serviceType {}", clusterName, roleType, serviceType, e);
            throw new CloudbreakException(
                    String.format("Failed to update role config for roleType %s in service %s: %s", roleType, serviceType,
                            ClouderaManagerApiExceptionUtil.extractMessage(e)), e);
        }
    }

    private String getServiceNameValue(String clusterName, String serviceType, ServicesResourceApi servicesResourceApi) {
        return getServiceName(clusterName, serviceType, servicesResourceApi).orElseThrow(
                () -> new NotFoundException(String.format("No service name found with %s service type", serviceType)));
    }

    public boolean isRolePresent(ApiClient apiClient, String clusterName, String roleType, String serviceType) {
        LOGGER.debug("Looking for role name for cluster {}, roleType {}, and serviceType {}", clusterName, roleType, serviceType);
        RoleConfigGroupsResourceApi roleConfigGroupsResourceApi = clouderaManagerApiFactory.getRoleConfigGroupsResourceApi(apiClient);
        ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(apiClient);
        try {
            String serviceName = getServiceNameValue(clusterName, serviceType, servicesResourceApi);
            String roleConfigGroupName = getRoleConfigGroupNameByTypeAndServiceName(roleType, clusterName, serviceName, roleConfigGroupsResourceApi);
            ApiRoleList roleList = roleConfigGroupsResourceApi.readRoles(clusterName, roleConfigGroupName, serviceName);
            if (roleList.getItems().isEmpty()) {
                LOGGER.debug("Role not found for cluster {}, roleType {}, and serviceType {}", clusterName, roleType, serviceType);
                return false;
            }

            return true;
        } catch (NotFoundException e) {
            LOGGER.debug("Role not found for cluster {}, roleType {}, and serviceType {}", clusterName, roleType, serviceType, e);
            return false;
        } catch (ApiException e) {
            LOGGER.debug("Failed to get role name for cluster {}, roleType {}, and serviceType {}", clusterName, roleType, serviceType, e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    public ApiRoleConfigGroupList getRoleConfigGroupList(String clusterName, String serviceName, RoleConfigGroupsResourceApi roleConfigGroupsResourceApi)
            throws ApiException {
        return roleConfigGroupsResourceApi.readRoleConfigGroups(clusterName, serviceName);
    }

    public Set<String> getRoleConfigGroupNamesWithRoles(String clusterName, String serviceName, String roleType, RolesResourceApi rolesResourceApi)
            throws ApiException {
        return Optional.ofNullable(rolesResourceApi.readRoles(clusterName, serviceName, "type==" + roleType, DataView.FULL.name()).getItems())
                .orElse(List.of())
                .stream()
                .map(ApiRole::getRoleConfigGroupRef)
                .filter(Objects::nonNull)
                .map(ApiRoleConfigGroupRef::getRoleConfigGroupName)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    String getRoleConfigGroupNameByTypeAndServiceName(String roleType, String clusterName, String serviceName,
            RoleConfigGroupsResourceApi roleConfigGroupsResourceApi) throws ApiException {
        ApiRoleConfigGroupList roleConfigGroupList = getRoleConfigGroupList(clusterName, serviceName, roleConfigGroupsResourceApi);
        return roleConfigGroupList.getItems()
                .stream()
                .filter(roleConfigGroup -> roleType.equals(roleConfigGroup.getRoleType()))
                .findFirst()
                .orElseThrow(() -> new NotFoundException(String.format("No role found with %s role type", roleType)))
                .getName();
    }

    @Retryable(value = ClouderaManagerOperationFailedException.class, backoff = @Backoff(delay = BACKOFF))
    public ApiServiceConfig readServiceConfig(ApiClient client, String clusterName, String serviceName) {
        try {
            LOGGER.debug("Reading {} service config from Cloudera Manager for cluster {}.", serviceName, clusterName);
            ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(client);
            return servicesResourceApi.readServiceConfig(clusterName, serviceName, DataView.SUMMARY.name());
        } catch (ApiException e) {
            LOGGER.error("Failed to get service config for service {} from Cloudera Manager.", serviceName, e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    public Optional<String> getServiceConfigValue(ApiClient client, String clusterName, String serviceType, String configName) {
        LOGGER.debug("Looking for service configuration: {} for serviceType {} in cluster {}.", configName, serviceType, clusterName);
        ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(client);
        try {
            String serviceName = getServiceNameValue(clusterName, serviceType, servicesResourceApi);
            ApiServiceConfig serviceConfig = servicesResourceApi.readServiceConfig(clusterName, serviceName, DataView.FULL.name());
            return serviceConfig.getItems().stream()
                    .filter(apiConfig -> configName.equals(apiConfig.getName()))
                    .map(apiConfig -> Optional.ofNullable(apiConfig.getValue()).orElse(apiConfig.getDefault()))
                    .findFirst();
        } catch (NotFoundException e) {
            LOGGER.debug("Service of type {} not found in cluster {}.", serviceType, clusterName, e);
            return Optional.empty();
        } catch (ApiException e) {
            LOGGER.debug("Failed to get service configuration: {} for serviceType {} in cluster {}.", configName, serviceType, clusterName, e);
            return Optional.empty();
        }
    }

    @Retryable(value = ClouderaManagerOperationFailedException.class, backoff = @Backoff(delay = BACKOFF))
    public ApiRoleConfigGroupList readRoleConfigGroupConfigs(ApiClient client, String clusterName, String serviceName) {
        try {
            LOGGER.debug("Reading config groups of {} service in Cloudera Manager for cluster {}.", serviceName, clusterName);
            RoleConfigGroupsResourceApi roleConfigGroupsResourceApi = clouderaManagerApiFactory.getRoleConfigGroupsResourceApi(client);
            return roleConfigGroupsResourceApi.readRoleConfigGroups(clusterName, serviceName);
        } catch (ApiException e) {
            LOGGER.error("Failed to get role config groups for service {} from Cloudera Manager.", serviceName, e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    @Retryable(value = ClouderaManagerOperationFailedException.class, backoff = @Backoff(delay = BACKOFF))
    public void modifyServiceConfigs(ApiClient client, String clusterName, Map<String, String> config, String serviceName) {
        try {
            LOGGER.debug("Modifying {} service configs [{}] of Cloudera Manager for cluster {}.",
                    serviceName, Joiner.on(",").join(config.keySet()), clusterName);
            ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(client);
            ApiServiceConfig apiServiceConfig = new ApiServiceConfig();
            config.forEach((key, value) -> apiServiceConfig.addItemsItem(new ApiConfig().name(key).value(value)));
            servicesResourceApi.updateServiceConfig(clusterName, serviceName, apiServiceConfig, "");
        } catch (ApiException e) {
            LOGGER.error("Failed to set configs [{}] for service {}.", Joiner.on(",").withKeyValueSeparator("=").join(config), serviceName, e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    @Retryable(value = ClouderaManagerOperationFailedException.class, backoff = @Backoff(delay = BACKOFF))
    public void modifyRoleConfigGroup(ApiClient client, String clusterName, String serviceName, String roleConfigGroupName, Map<String, String> config) {
        try {
            LOGGER.debug("Modifying {} role config group of {} service regarding configs [{}] in Cloudera Manager for cluster {}.",
                    roleConfigGroupName, serviceName, Joiner.on(",").join(config.keySet()), clusterName);
            RoleConfigGroupsResourceApi roleConfigGroupsResourceApi = clouderaManagerApiFactory.getRoleConfigGroupsResourceApi(client);
            ApiRoleConfigGroup apiRoleConfigGroup = new ApiRoleConfigGroup();
            ApiConfigList apiConfigList = new ApiConfigList();
            config.forEach((key, value) -> apiConfigList.addItemsItem(new ApiConfig().name(key).value(value)));
            apiRoleConfigGroup.setConfig(apiConfigList);
            roleConfigGroupsResourceApi.updateRoleConfigGroup(clusterName, roleConfigGroupName, serviceName, apiRoleConfigGroup, "");
        } catch (ApiException e) {
            // only the keys are logged, the values (e.g. safety valves) may contain sensitive data
            LOGGER.error("Failed to update role group configs [{}] for role group {} of service {}",
                    Joiner.on(",").join(config.keySet()), roleConfigGroupName, serviceName, e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    public void modifyRoleBasedConfig(ApiClient client, String stackName, String serviceType, Map<String, String> config, List<String> roleConfigGroupName) {
        ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(client);
        RoleConfigGroupsResourceApi roleConfigGroupsResourceApi = clouderaManagerApiFactory.getRoleConfigGroupsResourceApi(client);
        LOGGER.info("Trying to modify config: {} for service {}", config, serviceType);
        getServiceName(stackName, serviceType, servicesResourceApi)
                .ifPresentOrElse(
                        modifyRoleBasedConfig(stackName, roleConfigGroupsResourceApi, config, roleConfigGroupName),
                        () -> {
                            LOGGER.error("{} service name is missing.", serviceType);
                            throw new ClouderaManagerOperationFailedException(String.format("Service of type: %s is not found", serviceType));
                        });
    }

    private Consumer<String> modifyRoleBasedConfig(String stackName, RoleConfigGroupsResourceApi roleConfigGroupsResourceApi,
            Map<String, String> config, List<String> roleConfigGroupNames) {
        ApiConfigList apiConfigList = createApiConfigList(config);
        return serviceName -> roleConfigGroupNames.forEach(role -> {
            try {
                roleConfigGroupsResourceApi.updateConfig(stackName, role, serviceName,
                        apiConfigList, "Modifying role based config for service " + serviceName);
            } catch (ApiException e) {
                LOGGER.error("Failed to set configs {} for service {}", config, serviceName, e);
                throw new ClouderaManagerOperationFailedException(e);
            }
        });
    }

    private ApiConfigList createApiConfigList(Map<String, String> config) {
        ApiConfigList apiConfigList = new ApiConfigList();
        config.forEach((key, value) -> {
            apiConfigList.addItemsItem(new ApiConfig().name(key).value(value));
        });
        return apiConfigList;
    }
}
