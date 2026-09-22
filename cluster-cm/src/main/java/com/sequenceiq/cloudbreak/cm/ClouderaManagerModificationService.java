package com.sequenceiq.cloudbreak.cm;

import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status.UPDATE_FAILED;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status.UPDATE_IN_PROGRESS;
import static com.sequenceiq.cloudbreak.cloud.model.component.StackType.CDH;
import static com.sequenceiq.cloudbreak.cluster.model.ParcelStatus.ACTIVATED;
import static com.sequenceiq.cloudbreak.cm.util.ClouderaManagerConstants.SUMMARY;
import static com.sequenceiq.cloudbreak.cmtemplate.CMRepositoryVersionUtil.CLOUDERAMANAGER_VERSION_7_10_0;
import static com.sequenceiq.cloudbreak.cmtemplate.CMRepositoryVersionUtil.CLOUDERAMANAGER_VERSION_7_1_0;
import static com.sequenceiq.cloudbreak.cmtemplate.CMRepositoryVersionUtil.CLOUDERAMANAGER_VERSION_7_5_1;
import static com.sequenceiq.cloudbreak.cmtemplate.CMRepositoryVersionUtil.CLOUDERAMANAGER_VERSION_7_6_0;
import static com.sequenceiq.cloudbreak.cmtemplate.CMRepositoryVersionUtil.isHostsStartRolesSupported;
import static com.sequenceiq.cloudbreak.cmtemplate.CMRepositoryVersionUtil.isVersionNewerOrEqualThanLimited;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_CM_CLUSTER_SERVICES_STARTED;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_CM_CLUSTER_SERVICES_STARTING;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_CM_UPDATED_REMOTE_DATA_CONTEXT;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_CM_UPDATING_REMOTE_DATA_CONTEXT;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Scope;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.cloudera.api.swagger.AllHostsResourceApi;
import com.cloudera.api.swagger.BatchResourceApi;
import com.cloudera.api.swagger.ClouderaManagerResourceApi;
import com.cloudera.api.swagger.ClustersResourceApi;
import com.cloudera.api.swagger.HostTemplatesResourceApi;
import com.cloudera.api.swagger.HostsResourceApi;
import com.cloudera.api.swagger.MgmtServiceResourceApi;
import com.cloudera.api.swagger.ParcelResourceApi;
import com.cloudera.api.swagger.ParcelsResourceApi;
import com.cloudera.api.swagger.ServicesResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiBatchRequest;
import com.cloudera.api.swagger.model.ApiBatchRequestElement;
import com.cloudera.api.swagger.model.ApiBatchResponse;
import com.cloudera.api.swagger.model.ApiCommand;
import com.cloudera.api.swagger.model.ApiCommandList;
import com.cloudera.api.swagger.model.ApiConfig;
import com.cloudera.api.swagger.model.ApiConfigList;
import com.cloudera.api.swagger.model.ApiConfigStalenessStatus;
import com.cloudera.api.swagger.model.ApiEntityTag;
import com.cloudera.api.swagger.model.ApiGenericResponse;
import com.cloudera.api.swagger.model.ApiHost;
import com.cloudera.api.swagger.model.ApiHostNameList;
import com.cloudera.api.swagger.model.ApiHostReallocateMemoryResponse;
import com.cloudera.api.swagger.model.ApiHostRef;
import com.cloudera.api.swagger.model.ApiHostRefList;
import com.cloudera.api.swagger.model.ApiParcel;
import com.cloudera.api.swagger.model.ApiParcelList;
import com.cloudera.api.swagger.model.ApiService;
import com.cloudera.api.swagger.model.ApiServiceConfig;
import com.cloudera.api.swagger.model.ApiServiceList;
import com.cloudera.api.swagger.model.HTTPMethod;
import com.dyngr.Polling;
import com.dyngr.core.AttemptResults;
import com.dyngr.exception.PollerStoppedException;
import com.dyngr.exception.UserBreakException;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.Maps;
import com.google.common.collect.Table;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.ServiceConfiguration;
import com.sequenceiq.cloudbreak.client.HttpClientConfig;
import com.sequenceiq.cloudbreak.cloud.model.ClouderaManagerProduct;
import com.sequenceiq.cloudbreak.cloud.model.ClouderaManagerRepo;
import com.sequenceiq.cloudbreak.cloud.model.component.StackRepoDetails;
import com.sequenceiq.cloudbreak.cloud.scheduler.CancellationException;
import com.sequenceiq.cloudbreak.cluster.api.ClusterModificationService;
import com.sequenceiq.cloudbreak.cluster.model.CMConfigUpdateStrategy;
import com.sequenceiq.cloudbreak.cluster.model.ParcelInfo;
import com.sequenceiq.cloudbreak.cluster.model.ParcelOperationStatus;
import com.sequenceiq.cloudbreak.cluster.model.resetjvmparams.ResetJvmParamsDiff;
import com.sequenceiq.cloudbreak.cluster.service.ClouderaManagerProductsProvider;
import com.sequenceiq.cloudbreak.cluster.service.ClusterClientInitException;
import com.sequenceiq.cloudbreak.cluster.service.ClusterComponentConfigProvider;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerApiClientProvider;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerClientInitException;
import com.sequenceiq.cloudbreak.cm.client.retry.ClouderaManagerApiFactory;
import com.sequenceiq.cloudbreak.cm.config.modification.ClouderaManagerConfigModificationService;
import com.sequenceiq.cloudbreak.cm.config.modification.CmConfig;
import com.sequenceiq.cloudbreak.cm.config.modification.CmServiceType;
import com.sequenceiq.cloudbreak.cm.config.upgrade.RuntimeUpgradeServiceConfigPatcherService;
import com.sequenceiq.cloudbreak.cm.converter.ApiHostReallocateMemoryResponseConverter;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerParcelActivationTimeoutException;
import com.sequenceiq.cloudbreak.cm.model.ClouderaManagerClientConfigDeployRequest;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerPollingServiceProvider;
import com.sequenceiq.cloudbreak.cm.polling.PollingResultErrorHandler;
import com.sequenceiq.cloudbreak.cm.util.ClouderaManagerApiExceptionUtil;
import com.sequenceiq.cloudbreak.cm.util.TransientCmCommandFailureClassifier;
import com.sequenceiq.cloudbreak.cmtemplate.CMRepositoryVersionUtil;
import com.sequenceiq.cloudbreak.common.exception.CloudbreakServiceException;
import com.sequenceiq.cloudbreak.common.type.Versioned;
import com.sequenceiq.cloudbreak.domain.stack.cluster.ClusterCommand;
import com.sequenceiq.cloudbreak.domain.stack.cluster.ClusterCommandType;
import com.sequenceiq.cloudbreak.domain.stack.cluster.host.HostGroup;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceMetaData;
import com.sequenceiq.cloudbreak.domain.view.ClusterComponentView;
import com.sequenceiq.cloudbreak.dto.StackDtoDelegate;
import com.sequenceiq.cloudbreak.dto.TrustView;
import com.sequenceiq.cloudbreak.event.ResourceEvent;
import com.sequenceiq.cloudbreak.polling.ExtendedPollingResult;
import com.sequenceiq.cloudbreak.polling.PollingResult;
import com.sequenceiq.cloudbreak.service.CloudbreakException;
import com.sequenceiq.cloudbreak.service.ClusterCommandService;
import com.sequenceiq.cloudbreak.service.ScalingException;
import com.sequenceiq.cloudbreak.structuredevent.event.CloudbreakEventService;
import com.sequenceiq.cloudbreak.util.JavaUtil;
import com.sequenceiq.cloudbreak.util.URLUtils;
import com.sequenceiq.cloudbreak.view.ClusterView;

@Service
@Scope("prototype")
public class ClouderaManagerModificationService implements ClusterModificationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ClouderaManagerModificationService.class);

    private static final Boolean START_ROLES_ON_UPSCALED_NODES = Boolean.TRUE;

    private static final String HOST_TEMPLATE_NAME_TAG = "_cldr_cm_host_template_name";

    private static final int APPLY_HOST_TEMPLATE_MAX_ATTEMPTS = 3;

    private static final long APPLY_HOST_TEMPLATE_RETRY_INTERVAL_MS = 5000L;

    private final StackDtoDelegate stack;

    private final HttpClientConfig clientConfig;

    @Inject
    private ClouderaManagerApiClientProvider clouderaManagerApiClientProvider;

    @Inject
    private ClouderaManagerApiFactory clouderaManagerApiFactory;

    @Inject
    private ClouderaManagerPollingServiceProvider clouderaManagerPollingServiceProvider;

    @Inject
    private CloudbreakEventService eventService;

    @Inject
    private ClouderaManagerRoleRefreshService clouderaManagerRoleRefreshService;

    @Inject
    private ClouderaManagerConfigService configService;

    @Inject
    private ClouderaManagerParcelDecommissionService clouderaManagerParcelDecommissionService;

    @Inject
    private ClouderaManagerParcelManagementService clouderaManagerParcelManagementService;

    @Inject
    private ClouderaManagerUpgradeService clouderaManagerUpgradeService;

    @Inject
    private PollingResultErrorHandler pollingResultErrorHandler;

    @Inject
    private ClouderaManagerProductsProvider clouderaManagerProductsProvider;

    @Inject
    private ClusterComponentConfigProvider clusterComponentConfigProvider;

    @Inject
    private ClouderaManagerCommonCommandService clouderaManagerCommonCommandService;

    @Inject
    private ApplicationContext applicationContext;

    @Inject
    private ClusterComponentConfigProvider clusterComponentProvider;

    @Inject
    private ClouderaManagerRestartService clouderaManagerRestartService;

    @Inject
    private ClouderaManagerConfigModificationService clouderaManagerConfigModificationService;

    @Inject
    private ClouderaManagerServiceManagementService clouderaManagerServiceManagementService;

    @Inject
    private ClusterCommandService clusterCommandService;

    @Inject
    private ClouderaManagerCommandsService clouderaManagerCommandsService;

    @Inject
    private RuntimeUpgradeServiceConfigPatcherService runtimeUpgradeServiceConfigPatcherService;

    @Inject
    private ClouderaManagerClientConfigDeployService clouderaManagerClientConfigDeployService;

    @Inject
    private ClouderaManagerKraftMigrationService clouderaManagerKraftMigrationService;

    @Inject
    private TransientCmCommandFailureClassifier transientCmCommandFailureClassifier;

    private long applyHostTemplateRetryIntervalMs = APPLY_HOST_TEMPLATE_RETRY_INTERVAL_MS;

    private ApiClient v31Client;

    private ApiClient v52Client;

    private ApiClient v55Client;

    public ClouderaManagerModificationService(StackDtoDelegate stack, HttpClientConfig clientConfig) {
        this.stack = stack;
        this.clientConfig = clientConfig;
    }

    @PostConstruct
    public void initApiClient() throws ClusterClientInitException {
        ClusterView cluster = stack.getCluster();
        String user = cluster.getCloudbreakClusterManagerUser();
        String password = cluster.getCloudbreakClusterManagerPassword();
        try {
            v31Client = clouderaManagerApiClientProvider.getV31Client(stack.getGatewayPort(), user, password, clientConfig);
        } catch (ClouderaManagerClientInitException e) {
            throw new ClusterClientInitException(e);
        }
        try {
            v52Client = clouderaManagerApiClientProvider.getV52Client(stack.getGatewayPort(), user, password, clientConfig);
        } catch (ClouderaManagerClientInitException e) {
            LOGGER.warn("Client init failed for V52 client!");
        }
        try {
            v55Client = clouderaManagerApiClientProvider.getV55Client(stack.getGatewayPort(), user, password, clientConfig);
        } catch (ClouderaManagerClientInitException e) {
            LOGGER.warn("Client init failed for V55 client!");
        }
    }

    @Override
    public void configureZookeeperToKraftMigration(StackDtoDelegate stackDtoDelegate) {
        clouderaManagerKraftMigrationService.configureZookeeperToKraftMigration(v31Client, stackDtoDelegate);
    }

    @Override
    public void alignKafkaBrokerMetadataStore(StackDtoDelegate stackDtoDelegate) {
        clouderaManagerKraftMigrationService.alignKafkaBrokerMetadataStore(v31Client, stackDtoDelegate);
    }

    @Override
    public void migrateZookeeperToKraft(StackDtoDelegate stackDtoDelegate) {
        clouderaManagerKraftMigrationService.migrateZookeeperToKraft(v31Client, stackDtoDelegate);
    }

    @Override
    public void finalizeZookeeperToKraftMigration(StackDtoDelegate stackDtoDelegate) {
        clouderaManagerKraftMigrationService.finalizeZookeeperToKraftMigration(v31Client, stackDtoDelegate);
    }

    @Override
    public void rollbackZookeeperToKraftMigration(StackDtoDelegate stackDtoDelegate) {
        clouderaManagerKraftMigrationService.rollbackZookeeperToKraftMigration(v31Client, stackDtoDelegate);
    }

    @Override
    public void installKraftAsStopped(StackDtoDelegate stackDtoDelegate) throws CloudbreakException {
        clouderaManagerKraftMigrationService.installKraftAsStopped(v31Client, stackDtoDelegate);
    }

    @Override
    public List<String> upscaleCluster(Map<HostGroup, Set<InstanceMetaData>> instanceMetaDatasByHostGroup) throws CloudbreakException {
        ClustersResourceApi clustersResourceApi = clouderaManagerApiFactory.getClustersResourceApi(v31Client);
        Set<InstanceMetaData> instanceMetaDatas = instanceMetaDatasByHostGroup.values().stream().flatMap(Collection::stream).collect(Collectors.toSet());
        Map<String, InstanceMetaData> upscaleInstancesMap = Maps.newHashMap();
        try {
            LOGGER.debug("Starting cluster upscale with hosts: {}.", instanceMetaDatas.stream()
                    .map(InstanceMetaData::getDiscoveryFQDN).collect(Collectors.joining(", ")));
            String clusterName = stack.getName();
            Set<String> clusterHostnames = getClusterHostnamesFromCM(clustersResourceApi, clusterName);
            List<ApiHost> hosts = getHostsFromCM();

            LOGGER.debug("Processing outdated cluster hosts. Cluster hostnames from CM: {}", clusterHostnames);
            setHostRackIdForOutdatedClusterHosts(instanceMetaDatas, clusterHostnames, hosts);

            LOGGER.debug("Processing upscaled cluster hosts.");
            upscaleInstancesMap = getInstancesMap(clusterHostnames, instanceMetaDatas, true);
            if (!upscaleInstancesMap.isEmpty()) {
                Map<String, ApiHost> upscaleHostsMap = getHostsMap(upscaleInstancesMap, hosts);
                setHostRackIdBatch(upscaleInstancesMap, upscaleHostsMap);
                ApiHostRefList bodyForAddHosts = createUpscaledHostRefList(upscaleInstancesMap, upscaleHostsMap);
                clustersResourceApi.addHosts(clusterName, bodyForAddHosts);
                activateParcels(clustersResourceApi);
                for (HostGroup hostGroup : instanceMetaDatasByHostGroup.keySet()) {
                    ApiHostRefList bodyForApplyHostGroupRoles = getBodyForApplyHostGroupRoles(upscaleInstancesMap, upscaleHostsMap, hostGroup);
                    applyHostGroupRolesOnUpscaledHosts(bodyForApplyHostGroupRoles, hostGroup.getName());
                }
            } else {
                Boolean prewarmed = clusterComponentProvider.getClouderaManagerRepoDetails(stack.getCluster().getId()).getPredefined();
                if (Boolean.FALSE.equals(prewarmed)) {
                    redistributeParcelsForRecovery();
                }
                activateParcels(clustersResourceApi);
            }
            clouderaManagerClientConfigDeployService.deployAndPollClientConfig(
                    ClouderaManagerClientConfigDeployRequest.builder()
                            .pollerMessage("Deploy client configurations from upscaleCluster")
                            .clustersResourceApi(clustersResourceApi)
                            .client(v31Client)
                            .stack(stack)
                            .build()
            );
            clouderaManagerRoleRefreshService.refreshClusterRoles(v31Client, stack);
            LOGGER.debug("Cluster upscale completed.");
            return instanceMetaDatas.stream()
                    .map(InstanceMetaData::getDiscoveryFQDN)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toList());
        } catch (ApiException e) {
            LOGGER.error("Failed to upscale. Response: {}", e.getResponseBody(), e);
            throwScalingException(upscaleInstancesMap, e);
        } catch (ClouderaManagerParcelActivationTimeoutException e) {
            LOGGER.error("Failed to upscale. Response: {}", e.getMessage(), e);
            throwScalingException(upscaleInstancesMap, e);
        }
        return Collections.emptyList();
    }

    private void throwScalingException(Map<String, InstanceMetaData> upscaleInstancesMap, Exception e) throws ScalingException {
        // The message becomes the UPSCALE_FAILED status reason: keep CM's error in it, not only in the log.
        String cause = e instanceof ApiException apiException ? ClouderaManagerApiExceptionUtil.extractMessage(apiException) : e.getMessage();
        String message = cause == null || cause.isBlank() ? "Failed to upscale" : "Failed to upscale: " + cause;
        throw new ScalingException(message, e,
                upscaleInstancesMap.values().stream().map(InstanceMetaData::getInstanceId).collect(Collectors.toSet()));
    }

    private ApiHostRefList getBodyForApplyHostGroupRoles(Map<String, InstanceMetaData> upscaleInstancesMap, Map<String, ApiHost> upscaleHostsMap,
            HostGroup hostGroup) {
        Map<String, InstanceMetaData> upscaleInstancesMapForHostGroup =
                upscaleInstancesMap.entrySet().stream()
                        .filter(instanceEntry -> hostGroup.getName().equals(instanceEntry.getValue().getInstanceGroupName()))
                        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        return createUpscaledHostRefList(upscaleInstancesMapForHostGroup, upscaleHostsMap);
    }

    private void refreshRemoteDataContextFromDatalakeInCaseOfDatahub(Optional<String> remoteDataContext) {
        if (remoteDataContext.isPresent()) {
            ClouderaManagerSetupService clouderaManagerSetupService = applicationContext.getBean(ClouderaManagerSetupService.class, stack, clientConfig);
            clouderaManagerSetupService.setupRemoteDataContext(remoteDataContext.get());
        } else {
            LOGGER.warn("Remote Data Context update is not needed");
        }
    }

    @Override
    public void upgradeClusterRuntime(Set<ClouderaManagerProduct> products, boolean cdhPatchUpgrade, Optional<String> remoteDataContext,
            boolean rollingUpgradeEnabled) throws CloudbreakException {
        try {
            LOGGER.info("Starting to upgrade cluster runtimes. Patch upgrade: {}", cdhPatchUpgrade);
            ParcelResourceApi parcelResourceApi = clouderaManagerApiFactory.getParcelResourceApi(v31Client);
            ParcelsResourceApi parcelsResourceApi = clouderaManagerApiFactory.getParcelsResourceApi(v31Client);

            startClusterManagerAndAgents();
            tagHostsWithHostTemplateName();
            disableKnoxAutorestart(rollingUpgradeEnabled);
            refreshRemoteDataContextFromDatalakeInCaseOfDatahub(remoteDataContext);
            updateParcelSettings(products);
            Integer javaVersion = stack.getStack().getJavaVersion();
            if (javaVersion != null && javaVersion >= JavaUtil.JAVA_17) {
                reallocateMemory(false);
            }
            restartMgmtServices();
            patchServiceConfigsForRuntimeUpgrade(products);
            downloadParcels(products, parcelResourceApi, parcelsResourceApi);
            distributeParcels(products, parcelResourceApi, parcelsResourceApi);
            LOGGER.debug("Starting the upgrade for the new components: {}", products);
            if (cdhPatchUpgrade) {
                activateParcels(products, parcelResourceApi, parcelsResourceApi);
                clouderaManagerRestartService.waitForRestartExecutionIfPresent(v31Client, stack, rollingUpgradeEnabled);
                startServices();
                callPostClouderaRuntimeUpgradeCommandIfCMIsNewerThan751(rollingUpgradeEnabled);
                restartServices(rollingUpgradeEnabled, false);
            } else {
                ClustersResourceApi clustersResourceApi = clouderaManagerApiFactory.getClustersResourceApi(v31Client);
                upgradeNonCdhProducts(products, parcelResourceApi, parcelsResourceApi);
                upgradeCdh(clustersResourceApi, products, rollingUpgradeEnabled);
                startServices();
                deployConfigAndRefreshCMStaleServices(clustersResourceApi, false);
            }
            removeUnusedParcelVersions(parcelResourceApi, products);
            enableKnoxAutoRestart();
            LOGGER.info("Cluster runtime upgrade finished");
        } catch (ApiException e) {
            LOGGER.error("Could not upgrade Cloudera Runtime services. Response body: {}", e.getResponseBody(), e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    private void patchServiceConfigsForRuntimeUpgrade(Set<ClouderaManagerProduct> products) {
        runtimeUpgradeServiceConfigPatcherService.patchServiceConfigs(v31Client, stack, products);
    }

    private void enableKnoxAutoRestart() {
        configService.modifyKnoxAutoRestartIfCmVersionAtLeast(CLOUDERAMANAGER_VERSION_7_1_0, v31Client, stack.getName(), true);
    }

    private void tagHostsWithHostTemplateName() throws ApiException, CloudbreakException {
        ClouderaManagerRepo clouderaManagerRepoDetails = clusterComponentProvider.getClouderaManagerRepoDetails(stack.getCluster().getId());
        if (isVersionNewerOrEqualThanLimited(clouderaManagerRepoDetails::getVersion, CLOUDERAMANAGER_VERSION_7_6_0)) {
            LOGGER.info("Tagging hosts after runtime upgrade.");
            ApiClient v46Client = buildv46ApiClient();
            HostsResourceApi hostsResourceApi = clouderaManagerApiFactory.getHostsResourceApi(v46Client);
            Set<String> hostnamesFromCM = fetchHostNamesFromCm(v46Client);
            startTagCalls(hostsResourceApi, hostnamesFromCM);
        } else {
            LOGGER.info("Skipping host tagging. Cloudera Manager version needs to be equal or higher, than 7.6.0. Current version: [{}]",
                    clouderaManagerRepoDetails.getVersion());
        }
    }

    private void startTagCalls(HostsResourceApi hostsResourceApi, Set<String> hostnamesFromCM) {
        stack.getNotTerminatedInstanceMetaData()
                .stream()
                .filter(im -> hostnamesFromCM.contains(im.getDiscoveryFQDN()))
                .forEach(im -> tagHost(im.getDiscoveryFQDN(), hostsResourceApi, im.getInstanceGroupName()));
    }

    private Set<String> fetchHostNamesFromCm(ApiClient v46Client) throws ApiException {
        ClustersResourceApi clustersResourceApi = clouderaManagerApiFactory.getClustersResourceApi(v46Client);
        return getClusterHostnamesFromCM(clustersResourceApi, stack.getName());
    }

    private ApiClient buildv46ApiClient() throws CloudbreakException {
        ClusterView cluster = stack.getCluster();
        String user = cluster.getCloudbreakClusterManagerUser();
        String password = cluster.getCloudbreakClusterManagerPassword();
        try {
            return clouderaManagerApiClientProvider.getV46Client(stack.getGatewayPort(), user, password, clientConfig);
        } catch (ClouderaManagerClientInitException e) {
            LOGGER.error("Failed to init V46 client.", e);
            throw new CloudbreakException(e);
        }
    }

    private void tagHost(String hostname, HostsResourceApi hostsResourceApi, String instanceGroupName) {
        ApiEntityTag tag = new ApiEntityTag().name(HOST_TEMPLATE_NAME_TAG).value(instanceGroupName);
        try {
            LOGGER.debug("Tagging host [{}] with [{}]", hostname, tag);
            hostsResourceApi.addTags(hostname, List.of(tag));
            LOGGER.debug("Tagging successful for host: [{}] with [{}]", hostname, tag);
        } catch (ApiException e) {
            LOGGER.error("Error while tagging host: [{}]", hostname, e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    @Override
    public void updateParcelSettings(Set<ClouderaManagerProduct> products) throws CloudbreakException {
        try {
            ClouderaManagerResourceApi clouderaManagerResourceApi = clouderaManagerApiFactory.getClouderaManagerResourceApi(v31Client);
            clouderaManagerParcelManagementService.checkParcelApiAvailability(stack, v31Client);
            clouderaManagerParcelManagementService.setParcelRepos(products, clouderaManagerResourceApi);
            clouderaManagerParcelManagementService.refreshParcelRepos(clouderaManagerResourceApi, stack, v31Client);
        } catch (ApiException e) {
            LOGGER.error("Error during updating parcel settings!", e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    @Override
    public void downloadParcels(Set<ClouderaManagerProduct> products) throws CloudbreakException {
        try {
            LOGGER.debug("Downloading parcels: {}", products);
            ParcelResourceApi parcelResourceApi = clouderaManagerApiFactory.getParcelResourceApi(v31Client);
            ParcelsResourceApi parcelsResourceApi = clouderaManagerApiFactory.getParcelsResourceApi(v31Client);
            downloadParcels(products, parcelResourceApi, parcelsResourceApi);
        } catch (ApiException e) {
            LOGGER.error("Error during downloading parcels!", e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    @Override
    public void distributeParcels(Set<ClouderaManagerProduct> products) throws CloudbreakException {
        try {
            LOGGER.debug("Distributing parcels: {}", products);
            ParcelResourceApi parcelResourceApi = clouderaManagerApiFactory.getParcelResourceApi(v31Client);
            ParcelsResourceApi parcelsResourceApi = clouderaManagerApiFactory.getParcelsResourceApi(v31Client);
            distributeParcels(products, parcelResourceApi, parcelsResourceApi);
        } catch (ApiException e) {
            LOGGER.error("Error during distributing parcels!", e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    private void upgradeCdh(ClustersResourceApi clustersResourceApi, Set<ClouderaManagerProduct> products, boolean rollingUpgradeEnabled)
            throws ApiException, CloudbreakException {
        Optional<ClouderaManagerProduct> cdhProduct = clouderaManagerProductsProvider.getCdhProduct(products);
        if (cdhProduct.isEmpty()) {
            LOGGER.debug("Skipping CDH product upgrade because upgrade candidate list not contains any CDH parcel.");
        } else {
            callUpgradeCdhCommand(cdhProduct.get(), clustersResourceApi, rollingUpgradeEnabled);
        }
    }

    private void upgradeNonCdhProducts(Set<ClouderaManagerProduct> products, ParcelResourceApi parcelResourceApi, ParcelsResourceApi parcelsResourceApi)
            throws CloudbreakException, ApiException {
        Set<ClouderaManagerProduct> nonCdhServices = clouderaManagerProductsProvider.getNonCdhProducts(products);
        if (!nonCdhServices.isEmpty()) {
            List<String> productNames = nonCdhServices.stream().map(ClouderaManagerProduct::getName).collect(Collectors.toList());
            LOGGER.debug("Starting to upgrade the following Non-CDH products: {}", productNames);
            activateParcels(nonCdhServices, parcelResourceApi, parcelsResourceApi);
        } else {
            LOGGER.debug("Skipping Non-CDH products upgrade because the cluster does not contains any other products beside CDH.");
        }
    }

    private void callUpgradeCdhCommand(ClouderaManagerProduct cdhProduct, ClustersResourceApi clustersResourceApi, boolean rollingUpgradeEnabled)
            throws ApiException, CloudbreakException {
        eventService.fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(),
                rollingUpgradeEnabled ? ResourceEvent.CLUSTER_UPGRADE_START_ROLLING_UPGRADE : ResourceEvent.CLUSTER_UPGRADE_START_UPGRADE);
        clouderaManagerUpgradeService.callUpgradeCdhCommand(cdhProduct.getVersion(), clustersResourceApi, stack, v31Client, rollingUpgradeEnabled);
    }

    private void callPostClouderaRuntimeUpgradeCommandIfCMIsNewerThan751(boolean rollingUpgradeEnabled) throws ApiException, CloudbreakException {
        ClouderaManagerRepo clouderaManagerRepo = clusterComponentConfigProvider.getClouderaManagerRepoDetails(stack.getCluster().getId());
        String currentCMVersion = clouderaManagerRepo.getVersion();
        Versioned baseCMVersion = CLOUDERAMANAGER_VERSION_7_5_1;
        if (isVersionNewerOrEqualThanLimited(currentCMVersion, baseCMVersion)) {
            LOGGER.debug("Cloudera Manager version {} is newer than {} hence calling post runtime upgrade command using /v45 API",
                    currentCMVersion, baseCMVersion.getVersion());
            eventService.fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), ResourceEvent.CLUSTER_UPGRADE_START_POST_UPGRADE);
            clouderaManagerRestartService.waitForRestartExecutionIfPresent(v31Client, stack, rollingUpgradeEnabled);
            ClusterView cluster = stack.getCluster();
            String user = cluster.getCloudbreakClusterManagerUser();
            String password = cluster.getCloudbreakClusterManagerPassword();
            try {
                ApiClient v45Client = clouderaManagerApiClientProvider.getV45Client(stack.getGatewayPort(), user, password, clientConfig);
                ClustersResourceApi clustersResourceV45Api = clouderaManagerApiFactory.getClustersResourceApi(v45Client);
                clouderaManagerUpgradeService.callPostRuntimeUpgradeCommand(clustersResourceV45Api, stack, v45Client);
            } catch (ClouderaManagerClientInitException e) {
                LOGGER.info("Couldn't build CM v45 client", e);
                throw new CloudbreakException(e);
            }
        } else {
            LOGGER.debug("Cloudera Manager version {} is older than {} hence NOT calling post runtime upgrade command",
                    currentCMVersion, baseCMVersion.getVersion());
        }
    }

    private void distributeParcels(Set<ClouderaManagerProduct> products, ParcelResourceApi parcelResourceApi, ParcelsResourceApi parcelsResourceApi)
            throws ApiException, CloudbreakException {
        clouderaManagerParcelManagementService.distributeParcels(products, parcelResourceApi, parcelsResourceApi, stack, v31Client);
    }

    private void activateParcels(Set<ClouderaManagerProduct> products, ParcelResourceApi parcelResourceApi, ParcelsResourceApi parcelsResourceApi)
            throws ApiException, CloudbreakException {
        clouderaManagerParcelManagementService.activateParcels(products, parcelResourceApi, parcelsResourceApi, stack, v31Client);
    }

    private void downloadParcels(Set<ClouderaManagerProduct> products, ParcelResourceApi parcelResourceApi, ParcelsResourceApi parcelsResourceApi)
            throws ApiException, CloudbreakException {
        clouderaManagerParcelManagementService.downloadParcels(products, parcelResourceApi, parcelsResourceApi, stack, v31Client);
    }

    private void removeUnusedParcelVersions(ParcelResourceApi parcelResourceApi, Set<ClouderaManagerProduct> products) throws ApiException {
        ParcelsResourceApi parcelsResourceApi = clouderaManagerApiFactory.getParcelsResourceApi(v31Client);
        for (ClouderaManagerProduct product : products) {
            LOGGER.info("Removing unused {} parcels.", product.getName());
            clouderaManagerParcelDecommissionService.removeUnusedParcelVersions(v31Client, parcelsResourceApi, parcelResourceApi, stack, product);
        }
    }

    private List<ApiHost> getHostsFromCM() throws ApiException {
        LOGGER.debug("Retrieving registered host details from CM.");
        HostsResourceApi hostsResourceApi = clouderaManagerApiFactory.getHostsResourceApi(v31Client);
        List<ApiHost> hosts = hostsResourceApi.readHosts(null, null, SUMMARY).getItems();
        LOGGER.debug("Retrieving registered host details from CM completed. Host count: [{}]", hosts.size());
        return hosts;
    }

    private Map<String, InstanceMetaData> getInstancesMap(Set<String> clusterHostnames, Collection<InstanceMetaData> instanceMetaDatas, boolean forUpscale) {
        LOGGER.debug("Creating map from instances.");

        Predicate<InstanceMetaData> instanceHostnamePredicate = instanceMetaData -> clusterHostnames.contains(instanceMetaData.getDiscoveryFQDN());
        if (forUpscale) {
            instanceHostnamePredicate = Predicate.not(instanceHostnamePredicate);
        }

        Map<String, InstanceMetaData> instancesMap = instanceMetaDatas.stream()
                .filter(instanceMetaData -> instanceMetaData.getDiscoveryFQDN() != null)
                .filter(instanceHostnamePredicate)
                .collect(Collectors.toMap(instanceMetaData -> instanceMetaData.getDiscoveryFQDN().toLowerCase(Locale.ROOT), Function.identity()));
        LOGGER.debug("Created map from instances. Instance count: [{}]", instancesMap.size());
        return instancesMap;
    }

    private Set<String> getClusterHostnamesFromCM(ClustersResourceApi clustersResourceApi, String clusterName) throws ApiException {
        LOGGER.debug("Retrieving cluster host references from CM.");
        List<ApiHost> hostRefs = clustersResourceApi.listHosts(clusterName, null, null, null).getItems();
        Set<String> clusterHostnames = hostRefs.stream()
                .map(ApiHost::getHostname)
                .collect(Collectors.toSet());
        LOGGER.debug("Retrieving cluster host references from CM completed. Host count: [{}]", clusterHostnames.size());
        return clusterHostnames;
    }

    private Map<String, ApiHost> getHostsMap(Map<String, InstanceMetaData> instancesMap, List<ApiHost> hosts) {
        LOGGER.debug("Creating map from hosts.");
        Map<String, ApiHost> hostsMap = hosts.stream()
                .filter(host -> instancesMap.containsKey(host.getHostname().toLowerCase(Locale.ROOT)))
                .collect(Collectors.toMap(host -> host.getHostname().toLowerCase(Locale.ROOT), Function.identity()));
        LOGGER.debug("Created map from hosts. Host count: [{}]", hostsMap.size());
        return hostsMap;
    }

    private void redistributeParcelsForRecovery() throws ApiException, CloudbreakException {
        LOGGER.debug("Refreshing parcel repos");
        ClouderaManagerResourceApi clouderaManagerResourceApi = clouderaManagerApiFactory.getClouderaManagerResourceApi(v31Client);
        ApiCommand refreshParcelRepos = clouderaManagerResourceApi.refreshParcelRepos();
        ExtendedPollingResult activateParcelsPollingResult = clouderaManagerPollingServiceProvider.startPollingCmParcelRepositoryRefresh(stack, v31Client,
                refreshParcelRepos.getId());
        handlePollingResult(activateParcelsPollingResult.getPollingResult(), "Cluster was terminated while waiting for parcel repository refresh",
                "Timeout while Cloudera Manager was refreshing parcel repositories.");
        List<ClouderaManagerProduct> products = clusterComponentConfigProvider.getClouderaManagerProductDetails(stack.getCluster().getId());
        ExtendedPollingResult downloadPollingResult = clouderaManagerPollingServiceProvider.startPollingCmParcelActivation(stack, v31Client,
                refreshParcelRepos.getId(), products);
        handlePollingResult(downloadPollingResult, "Cluster was terminated while waiting for parcel download",
                "Timeout while Cloudera Manager was downloading parcels.");
        LOGGER.debug("Refreshed parcel repos");
    }

    public void restartStaleServices(ClustersResourceApi clustersResourceApi, boolean forced) throws ApiException, CloudbreakException {
        restartMgmtServices();
        deployConfigAndRefreshCMStaleServices(clustersResourceApi, forced);
    }

    @Override
    public void restartMgmtServices() throws ApiException, CloudbreakException {
        MgmtServiceResourceApi mgmtServiceResourceApi = clouderaManagerApiFactory.getMgmtServiceResourceApi(v31Client);
        restartClouderaManagementServices(mgmtServiceResourceApi);
    }

    @Override
    public void reallocateMemory(boolean resetUserConfigs) {
        reallocateMemoryForHosts(null, resetUserConfigs);
    }

    @Override
    public boolean reallocateMemory(boolean resetUserConfigs, List<String> hostFqdns) {
        return reallocateMemoryForHosts(hostFqdns, resetUserConfigs);
    }

    private boolean reallocateMemoryForHosts(List<String> hostFqdns, boolean resetUserConfigs) {
        ClouderaManagerRepo clouderaManagerRepoDetails = clusterComponentProvider.getClouderaManagerRepoDetails(stack.getCluster().getId());
        if (CMRepositoryVersionUtil.isMemoryRelocationSupported(clouderaManagerRepoDetails.getVersion())) {
            try {
                ApiHostNameList items = new ApiHostNameList().items(hostFqdns == null
                        ? getHostsFromCM().stream().map(ApiHost::getHostname).collect(Collectors.toList())
                        : hostFqdns);
                ApiGenericResponse apiGenericResponse = clouderaManagerApiFactory.getHostsResourceApi(v55Client).reallocateMemory(items, resetUserConfigs);
                LOGGER.info("Reallocate response: {}", apiGenericResponse);
                eventService.fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), ResourceEvent.CLUSTER_CM_REALLOCATION_SUCCESSFUL);
                return true;
            } catch (ApiException e) {
                LOGGER.error("Error during memory reallocation! ", e);
                eventService.fireCloudbreakEvent(stack.getId(), UPDATE_FAILED.name(), ResourceEvent.CLUSTER_CM_REALLOCATION_FAILED);
                return false;
            }
        } else {
            LOGGER.info("Memory relocation is not supported for Cloudera Manager version: {}", clouderaManagerRepoDetails.getVersion());
            return false;
        }
    }

    @Override
    public ResetJvmParamsDiff reallocateMemoryDiff() {
        ClouderaManagerRepo clouderaManagerRepoDetails = clusterComponentProvider.getClouderaManagerRepoDetails(stack.getCluster().getId());
        if (CMRepositoryVersionUtil.isMemoryRelocationDiffSupported(clouderaManagerRepoDetails.getVersion())) {
            try {
                List<ApiHost> hosts = getHostsFromCM();
                ApiHostNameList items = new ApiHostNameList().items(hosts.stream().map(ApiHost::getHostname).collect(Collectors.toList()));
                ApiHostReallocateMemoryResponse apiHostReallocateMemoryResponse =
                        clouderaManagerApiFactory.getHostsResourceApi(v55Client).reallocateMemoryDiff(items);
                ResetJvmParamsDiff resetJvmParamsDiff = ApiHostReallocateMemoryResponseConverter.convert(apiHostReallocateMemoryResponse);
                LOGGER.info("Reallocate response: {}", resetJvmParamsDiff);
                eventService.fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), ResourceEvent.CLUSTER_CM_REALLOCATION_SUCCESSFUL);
                return resetJvmParamsDiff;
            } catch (ApiException e) {
                LOGGER.error("Error during memory reallocation! ", e);
                eventService.fireCloudbreakEvent(stack.getId(), UPDATE_FAILED.name(), ResourceEvent.CLUSTER_CM_REALLOCATION_FAILED);
                throw new ClouderaManagerOperationFailedException("Failed to get CM reallocate memory diff for stack: " + stack.getName());
            }
        } else {
            LOGGER.info("Memory relocation is not supported for Cloudera Manager version: {}", clouderaManagerRepoDetails.getVersion());
            return new ResetJvmParamsDiff();
        }
    }

    @Override
    public String getStackCdhVersion(String stackName) throws ApiException {
        LOGGER.debug("Retrieving CDH version for stack: [{}]", stackName);
        ParcelsResourceApi parcelsResourceApi = clouderaManagerApiFactory.getParcelsResourceApi(v31Client);
        ApiParcelList parcelList = parcelsResourceApi.readParcels(stackName, SUMMARY);
        String fullVersion = parcelList.getItems().stream()
                .filter(parcel -> ACTIVATED.name().equals(parcel.getStage()) && CDH.name().equals(parcel.getProduct()))
                .map(ApiParcel::getVersion)
                .findFirst()
                .orElseThrow(() -> new ClouderaManagerOperationFailedException("No activated CDH parcel found for stack: " + stackName));
        LOGGER.debug("Retrieved CDH version for stack: [{}] is: [{}]", stackName, fullVersion);
        return fullVersion;
    }

    @VisibleForTesting
    void deployConfigAndRefreshCMStaleServices(ClustersResourceApi clustersResourceApi, boolean forced) throws ApiException, CloudbreakException {
        LOGGER.debug("Redeploying client configurations and refreshing stale services in Cloudera Manager.");
        ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(v31Client);
        List<ApiService> services = servicesResourceApi.readServices(stack.getName(), SUMMARY).getItems();
        List<ApiService> notFreshServices = getNotFreshServices(services, ApiService::getConfigStalenessStatus);
        List<ApiService> notFreshClientServices = getNotFreshServices(services, ApiService::getClientConfigStalenessStatus);
        if (!notFreshServices.isEmpty() || !notFreshClientServices.isEmpty()) {
            deployConfigAndRefreshStaleServices(clustersResourceApi, notFreshServices, notFreshClientServices, forced);
        } else {
            LOGGER.debug("No stale services found in Cloudera Manager.");
        }
    }

    private List<ApiService> getNotFreshServices(List<ApiService> services, Function<ApiService, ApiConfigStalenessStatus> status) {
        return services.stream()
                .filter(service -> !ApiConfigStalenessStatus.FRESH.equals(status.apply(service)))
                .collect(Collectors.toList());
    }

    private void deployConfigAndRefreshStaleServices(ClustersResourceApi clustersResourceApi, List<ApiService> notFreshServices,
            List<ApiService> notFreshClientServices, boolean forced) throws ApiException, CloudbreakException {
        LOGGER.debug("Services with config staleness status: {}", notFreshServices.stream()
                .map(it -> it.getName() + ": " + it.getConfigStalenessStatus())
                .collect(Collectors.joining(", ")));
        LOGGER.debug("Services with client config staleness status: {}", notFreshClientServices.stream()
                .map(it -> it.getName() + ": " + it.getClientConfigStalenessStatus())
                .collect(Collectors.joining(", ")));
        List<ApiCommand> commands = clustersResourceApi.listActiveCommands(stack.getName(), SUMMARY, null).getItems();
        clouderaManagerClientConfigDeployService.deployAndPollClientConfig(
                ClouderaManagerClientConfigDeployRequest.builder()
                        .pollerMessage("Deploy client configurations from deployConfigAndRefreshStaleServices")
                        .clustersResourceApi(clustersResourceApi)
                        .client(v31Client)
                        .stack(stack)
                        .build()
        );
        refreshServices(clustersResourceApi, forced, commands);
        LOGGER.debug("Config deployed and stale services are refreshed in Cloudera Manager.");
    }

    private void refreshServices(ClustersResourceApi clustersResourceApi, boolean forced, List<ApiCommand> commands) throws ApiException, CloudbreakException {
        try {
            ApiCommand refreshServicesCmd = clouderaManagerCommonCommandService.getApiCommand(
                    commands, "RefreshCluster", stack.getName(), clustersResourceApi::refresh);
            pollRefresh(refreshServicesCmd);
        } catch (Exception e) {
            LOGGER.error("Error occured during refreshing stale services, forced: {}", forced, e);
            if (!forced) {
                throw e;
            }
        }
    }

    private void deployConfig() throws ApiException, CloudbreakException {
        LOGGER.debug("Deploying client configs and refreshing services in Cloudera Manager.");
        eventService.fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), CLUSTER_CM_UPDATING_REMOTE_DATA_CONTEXT);
        clouderaManagerClientConfigDeployService.deployAndPollClientConfig(
                ClouderaManagerClientConfigDeployRequest.builder()
                        .pollerMessage("Refresh cluster from deployConfig")
                        .clustersResourceApi(clouderaManagerApiFactory.getClustersResourceApi(v31Client))
                        .client(v31Client)
                        .stack(stack)
                        .build()
        );
        eventService.fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), CLUSTER_CM_UPDATED_REMOTE_DATA_CONTEXT);
        LOGGER.debug("Deployed client configs and refreshed services in Cloudera Manager.");
    }

    private void restartServices(boolean rollingRestartEnabled, boolean restartStaleOnly) throws ApiException, CloudbreakException {
        clouderaManagerRestartService.doRestartServicesIfNeeded(v31Client, stack, rollingRestartEnabled, restartStaleOnly,
                Optional.empty());
    }

    private void restartGivenServices(List<String> serviceNames) throws ApiException, CloudbreakException {
        clouderaManagerRestartService.doRestartServicesIfNeeded(v31Client, stack, false, false,
                Optional.ofNullable(serviceNames));
    }

    private void restartClouderaManagementServices(MgmtServiceResourceApi mgmtServiceResourceApi) throws ApiException, CloudbreakException {
        LOGGER.debug("Restarting Cloudera Management Services in Cloudera Manager.");
        ApiCommandList apiCommandList = mgmtServiceResourceApi.listActiveCommands(SUMMARY);
        Optional<ApiCommand> optionalRestartCommand = apiCommandList.getItems().stream()
                .filter(cmd -> "Restart".equals(cmd.getName())).findFirst();
        ApiCommand restartCommand;
        if (optionalRestartCommand.isPresent()) {
            restartCommand = optionalRestartCommand.get();
            LOGGER.debug("Restart for CMS is already running with id: [{}]", restartCommand.getId());
        } else {
            restartCommand = mgmtServiceResourceApi.restartCommand();
        }
        pollRestart(restartCommand);
        LOGGER.debug("Restarted Cloudera Management Services in Cloudera Manager.");
    }

    private void pollRestart(ApiCommand restartCommand) throws CloudbreakException {
        ExtendedPollingResult hostTemplatePollingResult = clouderaManagerPollingServiceProvider.startPollingCmServicesRestart(
                stack, v31Client, restartCommand.getId());
        handlePollingResult(hostTemplatePollingResult.getPollingResult(), "Cluster was terminated while waiting for service restart",
                "Timeout while Cloudera Manager was restarting services.");
    }

    @VisibleForTesting
    void pollDeployConfig(Long commandId) throws CloudbreakException {
        ExtendedPollingResult hostTemplatePollingResult = clouderaManagerPollingServiceProvider.startPollingCmClientConfigDeployment(
                stack, v31Client, commandId);
        handlePollingResult(hostTemplatePollingResult, "Cluster was terminated while waiting for config deploy",
                "Timeout while Cloudera Manager was config deploying services.");
    }

    @VisibleForTesting
    void pollRefresh(ApiCommand restartCommand) throws CloudbreakException {
        ExtendedPollingResult hostTemplatePollingResult = clouderaManagerPollingServiceProvider.startPollingCmConfigurationRefresh(
                stack, v31Client, restartCommand.getId());
        handlePollingResult(hostTemplatePollingResult, "Cluster was terminated while waiting for service refresh",
                "Timeout while Cloudera Manager was refreshing services.");
    }

    private void applyHostGroupRolesOnUpscaledHosts(ApiHostRefList body, String hostGroupName) throws ApiException, CloudbreakException {
        if (body.getItems() != null && !body.getItems().isEmpty()) {
            LOGGER.debug("Applying host template on upscaled hosts. Host group: [{}]", hostGroupName);
            retryApplyHostTemplateOnTransientFailure(body, hostGroupName);
            LOGGER.debug("Applied host template on upscaled hosts. Host group: [{}]", hostGroupName);
        } else {
            LOGGER.debug("Skip applying host template, empty host list for host group: {}", hostGroupName);
        }
    }

    private void retryApplyHostTemplateOnTransientFailure(ApiHostRefList body, String hostGroupName) throws ApiException, CloudbreakException {
        AtomicInteger attempt = new AtomicInteger();
        try {
            Polling.stopAfterAttempt(APPLY_HOST_TEMPLATE_MAX_ATTEMPTS)
                    .stopIfException(false)
                    .waitPeriodly(applyHostTemplateRetryIntervalMs, TimeUnit.MILLISECONDS)
                    .run(() -> {
                        int currentAttempt = attempt.incrementAndGet();
                        try {
                            applyHostTemplateAndPoll(body, hostGroupName);
                            return AttemptResults.<Void>finishWith(null);
                        } catch (ClouderaManagerOperationFailedException e) {
                            if (transientCmCommandFailureClassifier.isTransientCredentialGenerationFailure(e.getMessage())) {
                                LOGGER.warn("Applying host template on host group '{}' failed with a transient credential generation error "
                                        + "on attempt {}/{}. Reason: {}", hostGroupName, currentAttempt, APPLY_HOST_TEMPLATE_MAX_ATTEMPTS, e.getMessage());
                                return AttemptResults.continueFor(e);
                            }
                            return AttemptResults.breakFor(e);
                        } catch (Exception e) {
                            return AttemptResults.breakFor(e);
                        }
                    });
        } catch (PollerStoppedException | UserBreakException e) {
            throwApplyHostTemplateFailure(e.getCause(), hostGroupName);
        }
    }

    private void throwApplyHostTemplateFailure(Throwable cause, String hostGroupName) throws ApiException, CloudbreakException {
        switch (cause) {
            case ApiException apiException -> throw apiException;
            case CloudbreakException cloudbreakException -> throw cloudbreakException;
            case RuntimeException runtimeException -> throw runtimeException;
            case null, default -> throw new CloudbreakException("Failed to apply host template on host group: " + hostGroupName, cause);
        }
    }

    private void applyHostTemplateAndPoll(ApiHostRefList body, String hostGroupName) throws ApiException, CloudbreakException {
        ClouderaManagerRepo clouderaManagerRepoDetails = clusterComponentProvider.getClouderaManagerRepoDetails(stack.getCluster().getId());
        ApiCommand applyHostTemplateCommand;
        try {
            if (isVersionNewerOrEqualThanLimited(clouderaManagerRepoDetails::getVersion, CLOUDERAMANAGER_VERSION_7_10_0)) {
                HostTemplatesResourceApi hostTemplatesResourceApi = clouderaManagerApiFactory.getHostTemplatesResourceApi(v52Client);
                applyHostTemplateCommand = hostTemplatesResourceApi
                        .applyHostTemplate(stack.getName(), hostGroupName, body, true, START_ROLES_ON_UPSCALED_NODES);
            } else {
                HostTemplatesResourceApi hostTemplatesResourceApi = clouderaManagerApiFactory.getHostTemplatesResourceApi(v31Client);
                applyHostTemplateCommand = hostTemplatesResourceApi
                        .applyHostTemplate(stack.getName(), hostGroupName, body, false, START_ROLES_ON_UPSCALED_NODES);
            }
        } catch (ApiException e) {
            if (!isHostTemplateDuplicateTagError(e)) {
                throw e;
            }
            LOGGER.warn("Received duplicate key constraint error for host template tag during applyHostTemplate " +
                    "for host group '{}'. This indicates a prior timed-out call already succeeded on CM. " +
                    "Attempting to find the active command for polling.", hostGroupName);
            applyHostTemplateCommand = findActiveApplyHostTemplateCommand();
            if (applyHostTemplateCommand != null) {
                LOGGER.info("Found active ApplyHostTemplate command with id [{}], will poll for completion.", applyHostTemplateCommand.getId());
            } else {
                LOGGER.info("No active ApplyHostTemplate command found for cluster '{}'. " +
                        "The operation already completed successfully.", stack.getName());
            }
        }
        if (applyHostTemplateCommand != null) {
            ExtendedPollingResult hostTemplatePollingResult = clouderaManagerPollingServiceProvider.startPollingCmApplyHostTemplate(
                    stack, v31Client, applyHostTemplateCommand.getId());
            handlePollingResult(hostTemplatePollingResult, "Cluster was terminated while waiting for host template to apply",
                    "Timeout while Cloudera Manager was applying host template.");
        }
    }

    private boolean isHostTemplateDuplicateTagError(ApiException e) {
        if (e.getCode() != HttpStatus.BAD_REQUEST.value()) {
            return false;
        }
        String responseBody = e.getResponseBody();
        return responseBody != null
                && responseBody.contains("duplicate key value violates unique constraint")
                && (responseBody.contains("idx_tags_to_entity") || responseBody.contains(HOST_TEMPLATE_NAME_TAG));
    }

    private ApiCommand findActiveApplyHostTemplateCommand() throws ApiException {
        ClustersResourceApi clustersResourceApi = clouderaManagerApiFactory.getClustersResourceApi(v31Client);
        ApiCommandList commandList = clustersResourceApi.listActiveCommands(stack.getName(), SUMMARY, null);
        if (commandList == null || commandList.getItems() == null) {
            return null;
        }
        return commandList.getItems().stream()
                .filter(cmd -> "ApplyHostTemplate".equals(cmd.getName()))
                .findFirst()
                .orElse(null);
    }

    private void activateParcels(ClustersResourceApi clustersResourceApi) throws ApiException, CloudbreakException {
        LOGGER.debug("Deploying client configurations on upscaled hosts.");
        Long deployCommandId = clouderaManagerClientConfigDeployService.deployClientConfig(
                ClouderaManagerClientConfigDeployRequest.builder()
                        .pollerMessage("Deploy client configurations from activateParcels")
                        .clustersResourceApi(clustersResourceApi)
                        .stack(stack)
                        .build()
        );
        List<ClouderaManagerProduct> products = clusterComponentConfigProvider.getClouderaManagerProductDetails(stack.getCluster().getId());
        ExtendedPollingResult pollingResult = clouderaManagerPollingServiceProvider.startPollingCmParcelActivation(stack, v31Client, deployCommandId, products);
        handlePollingResult(pollingResult, "Cluster was terminated while waiting for parcels activation",
                "Timeout while Cloudera Manager activate parcels.");
        LOGGER.debug("Parcels are activated on upscaled hosts.");
    }

    private ApiHostRefList createUpscaledHostRefList(Map<String, InstanceMetaData> upscaleInstancesMap, Map<String, ApiHost> upscaleHostsMap) {
        LOGGER.debug("Creating ApiHostRefList from upscaled hosts.");
        ApiHostRefList body = new ApiHostRefList();
        upscaleHostsMap.forEach((hostname, host) ->
                Optional.ofNullable(upscaleInstancesMap.get(hostname))
                        .ifPresent(instance -> {
                            ApiHostRef apiHostRef = new ApiHostRef()
                                    .hostname(instance.getDiscoveryFQDN())
                                    .hostId(host.getHostId());
                            body.addItemsItem(apiHostRef);
                        }));
        if (body.getItems() != null) {
            LOGGER.debug("Created ApiHostRefList from upscaled hosts. Host count: [{}]", body.getItems().size());
        } else {
            LOGGER.debug("Created ApiHostRefList is empty.");
        }
        return body;
    }

    private void setHostRackIdForOutdatedClusterHosts(Collection<InstanceMetaData> instanceMetaDatas, Set<String> clusterHostnames, List<ApiHost> hosts)
            throws ApiException {
        Map<String, InstanceMetaData> clusterInstancesMap = getInstancesMap(clusterHostnames, instanceMetaDatas, false);
        Map<String, ApiHost> clusterHostsMap = getHostsMap(clusterInstancesMap, hosts);
        setHostRackIdBatch(clusterInstancesMap, clusterHostsMap);
    }

    private void setHostRackIdBatch(Map<String, InstanceMetaData> instancesMap, Map<String, ApiHost> hostsMap) throws ApiException {
        LOGGER.debug("Setting rack ID for hosts with batch operation.");
        List<ApiBatchRequestElement> batchRequestElements = hostsMap.entrySet().stream()
                .map(entry -> setRackIdForHostIfExists(instancesMap, entry.getKey(), entry.getValue()))
                .filter(Optional::isPresent)
                .map(Optional::get)
                .map(this::getBatchRequestElementForUpdateHost)
                .collect(Collectors.toList());
        if (!batchRequestElements.isEmpty()) {
            updateHostsWithRackIdUsingBatchCall(batchRequestElements);
        } else {
            LOGGER.debug("Setting rack ID for hosts batch operation canceled, there is nothing to update.");
        }
    }

    private Optional<ApiHost> setRackIdForHostIfExists(Map<String, InstanceMetaData> instancesMap, String hostname, ApiHost host) {
        return getRackId(instancesMap, hostname, host).map(host::rackId);
    }

    private Optional<String> getRackId(Map<String, InstanceMetaData> instancesMap, String hostname, ApiHost host) {
        return Optional.ofNullable(instancesMap.get(hostname))
                .flatMap(instance -> Optional.ofNullable(instance.getRackId()))
                .filter(Predicate.not(String::isEmpty))
                .filter(rackId -> !rackId.equals(host.getRackId()));
    }

    private ApiBatchRequestElement getBatchRequestElementForUpdateHost(ApiHost host) {
        // This has the same effect as com.cloudera.api.swagger.HostsResourceApi.updateHost(String hostId, com.cloudera.api.swagger.model.ApiHost)
        return new ApiBatchRequestElement()
                .method(HTTPMethod.PUT)
                .url(ClouderaManagerApiClientProvider.API_V_31 + "/hosts/" + URLUtils.encodeString(host.getHostId()))
                .body(host)
                .acceptType("application/json")
                .contentType("application/json");
    }

    private void updateHostsWithRackIdUsingBatchCall(List<ApiBatchRequestElement> batchRequestElements) throws ApiException {
        BatchResourceApi batchResourceApi = clouderaManagerApiFactory.getBatchResourceApi(v31Client);
        ApiBatchRequest batchRequest = new ApiBatchRequest().items(batchRequestElements);
        ApiBatchResponse batchResponse = batchResourceApi.execute(batchRequest);
        validateBatchResponse(batchResponse);
    }

    private void validateBatchResponse(ApiBatchResponse batchResponse) {
        if (batchResponse != null && batchResponse.isSuccess() != null && batchResponse.getItems() != null && batchResponse.isSuccess()) {
            // batchResponse contains the updated ApiHost for each request as well, but we are going to ignore them here
            LOGGER.debug("Setting rack ID for hosts batch operation finished. Updated host count: [{}].", batchResponse.getItems().size());
        } else {
            throw new ClouderaManagerOperationFailedException("Setting rack ID for hosts batch operation failed. Response: " + batchResponse);
        }
    }

    @Override
    public void stopCluster(boolean disableKnoxAutorestart) throws CloudbreakException {
        ClusterView cluster = stack.getCluster();
        try {
            LOGGER.debug("Stopping all Cloudera Runtime services");
            ExtendedPollingResult extendedPollingResult = clouderaManagerPollingServiceProvider.checkCmStatus(stack, v31Client);
            if (extendedPollingResult.isSuccess()) {
                stopWithRunningCm(disableKnoxAutorestart, cluster);
            } else {
                logPollingResult(extendedPollingResult);
                skipStopWithStoppedCm();
            }
        } catch (ApiException e) {
            LOGGER.info("Couldn't stop Cloudera Manager services", e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    private void stopWithRunningCm(boolean disableKnoxAutorestart, ClusterView cluster) throws ApiException, CloudbreakException {
        eventService.fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), ResourceEvent.CLUSTER_CM_CLUSTER_SERVICES_STOPPING);
        disableKnoxAutorestart(disableKnoxAutorestart);
        Collection<ApiService> apiServices = readServices(stack);
        clouderaManagerServiceManagementService.stopAllClusterRuntimeServices(v31Client, stack, cluster.getName(), apiServices);
        eventService.fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), ResourceEvent.CLUSTER_CM_CLUSTER_SERVICES_STOPPED);
    }

    private void logPollingResult(ExtendedPollingResult extendedPollingResult) {
        String errorMessage = "Unknown error from poller";
        if (extendedPollingResult.getException() != null) {
            errorMessage = extendedPollingResult.getException().getMessage();
        }
        LOGGER.info("We will skip the CM stop, because the polling result wasn't success: {}, error: {}", extendedPollingResult.getPollingResult(),
                errorMessage, extendedPollingResult.getException());
    }

    private void skipStopWithStoppedCm() {
        LOGGER.debug("No need to stop Cloudera Manager services as Cloudera Manager is already stopped");
        eventService.fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), ResourceEvent.CLUSTER_CM_CLUSTER_SERVICES_STOPPED);
    }

    private void disableKnoxAutorestart(boolean disableKnoxAutorestart) {
        if (disableKnoxAutorestart) {
            configService.modifyKnoxAutoRestartIfCmVersionAtLeast(CLOUDERAMANAGER_VERSION_7_1_0, v31Client, stack.getName(), false);
        }
    }

    private Collection<ApiService> readServices(StackDtoDelegate stack) throws ApiException {
        ServicesResourceApi api = clouderaManagerApiFactory.getServicesResourceApi(v31Client);
        return api.readServices(stack.getName(), SUMMARY).getItems();
    }

    @Override
    public void startClusterManagerAndAgents() throws CloudbreakException {
        startClouderaManager();
        startAgents();
    }

    /**
     * Deploy the client configuration and then start the cluster services.
     */
    @Override
    public void deployConfigAndRestartClusterServices(boolean rollingRestart) throws CloudbreakException {
        try {
            LOGGER.info("Deploying configuration and restarting services");
            enableKnoxAutoRestart();
            deployConfig();
            restartServices(rollingRestart, false);
        } catch (ApiException e) {
            LOGGER.info("Couldn't start Cloudera Manager services", e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    @Override
    public void startCluster() throws CloudbreakException {
        startCluster(false);
    }

    @Override
    public void startCluster(boolean servicesOnly) throws CloudbreakException {
        try {
            if (!servicesOnly) {
                startClouderaManager();
                startAgents();
            }
            enableKnoxAutoRestart();
            startServices();
        } catch (ApiException e) {
            LOGGER.info("Couldn't start Cloudera Manager services", e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    @Override
    public void reconfigureCMMemory() {
        try {
            LOGGER.info("configure CM memory settings.");
            configureCMMemoryThreasholdOnAllHosts();
        } catch (ApiException e) {
            LOGGER.warn("Couldn't Configure CM memory settings", e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    private void configureCMMemoryThreasholdOnAllHosts() throws ApiException {
        AllHostsResourceApi allHostsResourceApi = clouderaManagerApiFactory.getAllHostsResourceApi(v31Client);
        ApiConfigList apiConfigList = new ApiConfigList();
        ApiConfig apiConfig = new ApiConfig();
        apiConfig.setName("memory_overcommit_threshold");
        apiConfig.setValue("0.95");
        apiConfigList.addItemsItem(apiConfig);
        allHostsResourceApi.updateConfig(apiConfigList, null);
    }

    @Override
    public String getStackRepositoryJson(StackRepoDetails repoDetails, String stackRepoId) {
        return null;
    }

    @Override
    public Set<ParcelInfo> gatherInstalledParcels(String stackName) {
        return clouderaManagerParcelManagementService.getParcelsInStatus(clouderaManagerApiFactory.getParcelsResourceApi(v31Client), stackName, ACTIVATED);
    }

    @Override
    public Set<ParcelInfo> getAllParcels(String stackName) {
        try {
            ParcelsResourceApi parcelsResourceApi = clouderaManagerApiFactory.getParcelsResourceApi(v31Client);
            Set<ParcelInfo> availableParcels = clouderaManagerParcelManagementService.getAllParcels(parcelsResourceApi, stackName);
            LOGGER.debug("The following parcels are available on the CM server: {}", availableParcels);
            return availableParcels;
        } catch (ApiException e) {
            LOGGER.error("Error during retrieving parcels!", e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    @Override
    public void removeUnusedParcelVersions(Set<ClouderaManagerProduct> products) {
        try {
            ParcelResourceApi parcelResourceApi = clouderaManagerApiFactory.getParcelResourceApi(v31Client);
            removeUnusedParcelVersions(parcelResourceApi, products);
        } catch (ApiException e) {
            LOGGER.error("Error during removing unused parcel versions", e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }

    @Override
    public ParcelOperationStatus removeUnusedParcels(Set<ClusterComponentView> usedParcelComponents, Set<String> parcelNamesFromImage) {
        ParcelsResourceApi parcelsResourceApi = clouderaManagerApiFactory.getParcelsResourceApi(v31Client);
        ParcelResourceApi parcelResourceApi = clouderaManagerApiFactory.getParcelResourceApi(v31Client);
        Set<String> usedParcelComponentNames = usedParcelComponents.stream()
                .map(component -> component.getAttributes().getUnchecked(ClouderaManagerProduct.class).getName())
                .collect(Collectors.toSet());
        ParcelOperationStatus deactivateStatus = clouderaManagerParcelDecommissionService
                .deactivateUnusedParcels(parcelsResourceApi, parcelResourceApi, stack.getName(), usedParcelComponentNames, parcelNamesFromImage);
        ParcelOperationStatus undistributeStatus = clouderaManagerParcelDecommissionService
                .undistributeUnusedParcels(v31Client, parcelsResourceApi, parcelResourceApi, stack, usedParcelComponentNames, parcelNamesFromImage);
        ParcelOperationStatus removalStatus = clouderaManagerParcelDecommissionService
                .removeUnusedParcels(v31Client, parcelsResourceApi, parcelResourceApi, stack, usedParcelComponentNames, parcelNamesFromImage);
        ParcelOperationStatus result = removalStatus.merge(deactivateStatus).merge(undistributeStatus);
        LOGGER.info("Result of the parcel removal: {}", result);
        return result;
    }

    private void startServices() throws ApiException, CloudbreakException {
        ClusterView cluster = stack.getCluster();
        LOGGER.debug("Starting all services for cluster.");
        eventService.fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), CLUSTER_CM_CLUSTER_SERVICES_STARTING);
        Collection<ApiService> apiServices = readServices(stack);
        clouderaManagerServiceManagementService.startAllClusterRuntimeServices(v31Client, stack, cluster, apiServices);
        eventService.fireCloudbreakEvent(stack.getId(), UPDATE_IN_PROGRESS.name(), CLUSTER_CM_CLUSTER_SERVICES_STARTED);
    }

    private void startAgents() {
        LOGGER.debug("Starting Cloudera Manager agents on the hosts.");
        ExtendedPollingResult hostsJoinedResult = clouderaManagerPollingServiceProvider.startPollingCmHostStatus(stack, v31Client);
        if (hostsJoinedResult.isExited()) {
            throw new CancellationException("Cluster was terminated while starting Cloudera Manager agents.");
        }
    }

    private void startClouderaManager() throws CloudbreakException {
        LOGGER.debug("Starting Cloudera Manager server on the hosts.");
        ExtendedPollingResult healthCheckResult = clouderaManagerPollingServiceProvider.startPollingCmStartup(stack, v31Client);
        handlePollingResult(healthCheckResult, "Cluster was terminated while waiting for Cloudera Manager to start.",
                "Cloudera Manager server was not restarted properly.");
    }

    @Override
    public void restartAll(boolean withMgmtServices) {
        try {
            restartServices(false, false);
            if (withMgmtServices) {
                restartClouderaManagementServices(clouderaManagerApiFactory.getMgmtServiceResourceApi(v31Client));
            }
        } catch (ApiException | CloudbreakException e) {
            LOGGER.info("Could not restart services", e);
            throw new ClouderaManagerOperationFailedException(ClouderaManagerApiExceptionUtil.extractMessage(e), e);
        }
    }

    @Override
    public void restartServiceRoleByType(String serviceType, String roleType) {
        clouderaManagerRestartService.restartServiceRoleByType(stack, v31Client, serviceType, roleType);
    }

    @Override
    public void rollingRestartServiceRolesByType(String serviceType, List<String> roleTypes, boolean staleConfigsOnly) {
        clouderaManagerRestartService.rollingRestartServiceRolesByType(stack, v31Client, serviceType, roleTypes, staleConfigsOnly);
    }

    @Override
    public void deployServiceClientConfig(String serviceType) {
        clouderaManagerRestartService.deployServiceClientConfig(stack, v31Client, serviceType);
    }

    @Override
    public Set<String> getActiveServiceRoleTypes(String clusterName, String serviceType, Set<String> roleTypes) {
        return clouderaManagerRestartService.getActiveServiceRoleTypes(stack, v31Client, serviceType, roleTypes);
    }

    @Override
    public Set<String> getInactiveServiceRoleTypes(String clusterName, String serviceType, Set<String> roleTypes) {
        return clouderaManagerRestartService.getInactiveServiceRoleTypes(stack, v31Client, serviceType, roleTypes);
    }

    @Override
    public void restartClusterServices(boolean restartStaleServices) {
        try {
            restartServices(false, restartStaleServices);
        } catch (ApiException | CloudbreakException e) {
            LOGGER.info("Could not restart services", e);
            throw new ClouderaManagerOperationFailedException(ClouderaManagerApiExceptionUtil.extractMessage(e), e);
        }
    }

    private void handlePollingResult(PollingResult pollingResult, String cancellationMessage, String timeoutMessage) throws CloudbreakException {
        pollingResultErrorHandler.handlePollingResult(pollingResult, cancellationMessage, timeoutMessage);
    }

    private void handlePollingResult(ExtendedPollingResult pollingResult, String cancellationMessage, String timeoutMessage) throws CloudbreakException {
        pollingResultErrorHandler.handlePollingResult(pollingResult, cancellationMessage, timeoutMessage);
    }

    @Override
    public void updateServiceConfigAndRestartService(String serviceType, String configName, String newConfigValue) throws Exception {
        configService.modifyServiceConfig(v31Client, stack.getName(), serviceType, Collections.singletonMap(configName, newConfigValue));
        ClustersResourceApi clustersResourceApi = clouderaManagerApiFactory.getClustersResourceApi(v31Client);
        restartStaleServices(clustersResourceApi, false);
    }

    @Override
    public void updateServiceConfig(String serviceName, Map<String, String> config) throws CloudbreakException {
        configService.modifyServiceConfig(v31Client, stack.getName(), serviceName, config);
    }

    @Override
    public Optional<String> getRoleConfigValueByServiceType(String clusterName, String roleConfigGroup, String serviceType, String configName) {
        return configService.getRoleConfigValueByServiceType(v31Client, clusterName, roleConfigGroup, serviceType, configName);
    }

    @Override
    public void updateRoleConfigByServiceType(String clusterName, String roleType, String serviceType, Map<String, String> config)
            throws CloudbreakException {
        configService.updateRoleConfigByServiceType(v31Client, clusterName, roleType, serviceType, config);
    }

    @Override
    public Optional<String> getServiceConfigValue(String clusterName, String serviceType, String configName) {
        return configService.getServiceConfigValue(v31Client, clusterName, serviceType, configName);
    }

    @Override
    public boolean isRolePresent(String clusterName, String roleConfigGroup, String serviceType) {
        return configService.isRolePresent(v31Client, clusterName, roleConfigGroup, serviceType);
    }

    @Override
    public boolean isServicePresent(String clusterName, String serviceType) {
        boolean servicePresent = false;
        try {
            servicePresent = isServicePresentOrFail(clusterName, serviceType);
        } catch (CloudbreakException e) {
            LOGGER.debug("Failed to determine if {} service is present in cluster {}.", serviceType, stack.getCluster().getId(), e);
        }
        return servicePresent;
    }

    @Override
    public boolean isServicePresentOrFail(String clusterName, String serviceType) throws CloudbreakException {
        try {
            return readServices(stack)
                    .stream()
                    .anyMatch(service -> serviceType.equalsIgnoreCase(service.getType()));
        } catch (ApiException e) {
            throw new CloudbreakException(String.format("Failed to determine if %s service is present in cluster %s.", serviceType, clusterName), e);
        }
    }

    @Override
    public void hostsStartRoles(List<String> hosts) {
        if (!hosts.isEmpty()) {
            ClouderaManagerRepo clouderaManagerRepoDetails = clusterComponentProvider.getClouderaManagerRepoDetails(stack.getCluster().getId());
            LOGGER.info("CM version is: {}", clouderaManagerRepoDetails.getVersion());
            if (isHostsStartRolesSupported(clouderaManagerRepoDetails)) {
                LOGGER.info("Current action is repair and CM version is newer than 7.9.0, start services on hosts because services were stopped");
                if (!hosts.isEmpty()) {
                    LOGGER.info("Start roles on hosts: {}", hosts);
                    Optional<ClusterCommand> savedStartRolesCommand = clusterCommandService
                            .findTopByClusterIdAndClusterCommandType(stack.getCluster().getId(), ClusterCommandType.HOST_START_ROLES);
                    if (savedStartRolesCommand.isPresent() && isStartRolesCommandActive(savedStartRolesCommand.get())) {
                        LOGGER.info("Reusing active HOST_START_ROLES CM command with id: {}", savedStartRolesCommand.get().getCommandId());
                        waitStartRolesCommand(savedStartRolesCommand.get());
                    } else {
                        savedStartRolesCommand.ifPresent(staleStartRolesCommand -> {
                            LOGGER.info("Discarding stale HOST_START_ROLES CM command with id: {}, a fresh start roles command will be issued",
                                    staleStartRolesCommand.getCommandId());
                            clusterCommandService.delete(staleStartRolesCommand);
                        });
                        startRolesCommandAndWait(hosts);
                    }
                }
            }
        } else {
            LOGGER.warn("Don't run start roles command because hosts are empty");
        }
    }

    @Override
    public void hostsStopRoles(List<String> hosts) {
        if (hosts.isEmpty()) {
            LOGGER.warn("Don't run stop roles command because hosts are empty");
            return;
        }
        ClouderaManagerRepo clouderaManagerRepoDetails = clusterComponentProvider.getClouderaManagerRepoDetails(stack.getCluster().getId());
        if (!isHostsStartRolesSupported(clouderaManagerRepoDetails)) {
            LOGGER.info("Stopping the roles of hosts is not supported for Cloudera Manager version: {}", clouderaManagerRepoDetails.getVersion());
            return;
        }
        LOGGER.info("Stop roles on hosts: {}", hosts);
        try {
            ApiHostNameList items = new ApiHostNameList().items(hosts);
            ApiCommand apiCommand = clouderaManagerApiFactory.getClouderaManagerResourceApi(v31Client).hostsStopRolesCommand(items);
            ExtendedPollingResult extendedPollingResult =
                    clouderaManagerPollingServiceProvider.startPollingStopRolesCommand(stack, v31Client, apiCommand.getId());
            if (extendedPollingResult.isExited()) {
                throw new CancellationException("Cluster was terminated while waiting for stop roles on hosts");
            } else if (extendedPollingResult.isTimeout()) {
                throw new CloudbreakServiceException(
                        String.format("Cloudera Manager stop roles command timed out. CM command Id: %s", apiCommand.getId()));
            }
        } catch (ApiException e) {
            LOGGER.error("Failed to stop roles on nodes: {}", hosts, e);
            throw new CloudbreakServiceException("Failed to stop roles on nodes: " + hosts, e);
        }
    }

    private boolean isStartRolesCommandActive(ClusterCommand clusterCommand) {
        try {
            Optional<ApiCommand> apiCommand = clouderaManagerCommandsService.getApiCommandIfExist(v31Client, clusterCommand.getCommandId());
            return apiCommand.isPresent() && Boolean.TRUE.equals(apiCommand.get().isActive());
        } catch (ApiException e) {
            LOGGER.warn("Failed to read saved HOST_START_ROLES CM command with id: {} from Cloudera Manager, a fresh start roles command will be issued",
                    clusterCommand.getCommandId(), e);
            return false;
        }
    }

    private void startRolesCommandAndWait(List<String> hosts) {
        try {
            ApiHostNameList items = new ApiHostNameList().items(hosts);
            ApiCommand apiCommand = clouderaManagerApiFactory.getClouderaManagerResourceApi(v31Client).hostsStartRolesCommand(items);

            ClusterCommand clusterCommand = new ClusterCommand();
            clusterCommand.setClusterId(stack.getCluster().getId());
            clusterCommand.setCommandId(apiCommand.getId());
            clusterCommand.setClusterCommandType(ClusterCommandType.HOST_START_ROLES);
            clusterCommandService.save(clusterCommand);

            waitStartRolesCommand(clusterCommand);
        } catch (ApiException e) {
            LOGGER.error("Failed to start roles on nodes: {}", hosts, e);
            throw new CloudbreakServiceException("Failed to start roles on nodes: " + hosts, e);
        }
    }

    private void waitStartRolesCommand(ClusterCommand clusterCommand) {
        ExtendedPollingResult extendedPollingResult;
        try {
            extendedPollingResult = clouderaManagerPollingServiceProvider.startPollingStartRolesCommand(stack, v31Client, clusterCommand.getCommandId());
        } catch (Exception e) {
            clusterCommandService.delete(clusterCommand);
            throw e;
        }
        if (extendedPollingResult.isFailure()) {
            clusterCommandService.delete(clusterCommand);
            throw new CloudbreakServiceException(
                    String.format("Cloudera Manager start roles command failed with exception. CM command Id: %s", clusterCommand.getCommandId()),
                    extendedPollingResult.getException());
        } else if (extendedPollingResult.isExited()) {
            clusterCommandService.delete(clusterCommand);
            throw new CancellationException("Cluster was terminated while waiting for start roles on hosts");
        } else if (extendedPollingResult.isTimeout()) {
            throw new CloudbreakServiceException(
                    String.format("Cloudera Manager start roles command timed out. CM command Id: %s", clusterCommand.getCommandId()));
        } else {
            clusterCommandService.delete(clusterCommand);
        }
    }

    @Override
    public void rollingRestartServices(boolean restartStaleOnly) {
        try {
            restartServices(true, restartStaleOnly);
        } catch (ClouderaManagerOperationFailedException e) {
            if (e.getMessage().contains("Command Rolling Restart is not currently available for execution")) {
                //https://cloudera.atlassian.net/browse/OPSAPS-70856
                tryWithoutRollingRestartCommand(e);
            } else {
                throw e;
            }
        } catch (ApiException | CloudbreakException e) {
            LOGGER.warn("Could not perform rolling restart services", e);
            throw new ClouderaManagerOperationFailedException(ClouderaManagerApiExceptionUtil.extractMessage(e), e);
        }
    }

    private void tryWithoutRollingRestartCommand(ClouderaManagerOperationFailedException rollingRestartFailure) {
        try {
            restartServices(false, false);
        } catch (ApiException | CloudbreakException ex) {
            LOGGER.warn("Could not restart services after falling back from the rolling restart command, which failed with: {}",
                    rollingRestartFailure.getMessage(), ex);
            ClouderaManagerOperationFailedException restartFailure = new ClouderaManagerOperationFailedException(
                    ClouderaManagerApiExceptionUtil.extractMessage(ex), ex);
            restartFailure.addSuppressed(rollingRestartFailure);
            throw restartFailure;
        }
    }

    @Override
    public void updateConfig(Table<String, String, String> configTable, CMConfigUpdateStrategy cmConfigUpdateStrategy) throws Exception {
        List<CmConfig> newConfigs = configTable.cellSet().stream()
                .map(cell -> new CmConfig(new CmServiceType(cell.getRowKey()), cell.getColumnKey(), cell.getValue()))
                .toList();
        clouderaManagerConfigModificationService.updateConfigs(newConfigs, v31Client, stack, cmConfigUpdateStrategy);
        LOGGER.info("Updating relevant configs finished for cluster {} in CM, deploying client configs and restarting services.", stack.getName());
        clouderaManagerRoleRefreshService.refreshClusterRoles(v31Client, stack);
        List<String> serviceNames = clouderaManagerConfigModificationService.getServiceNames(newConfigs, v31Client, stack);
        restartGivenServices(serviceNames);
    }

    @Override
    public void stopClouderaManagerService(String serviceType, boolean waitForExecution) {
        Map<String, String> serviceStatusMap = fetchServiceStatuses();
        if (validateServiceCanStopOrStart(serviceType, serviceStatusMap, "STOPPED")) {
            clouderaManagerServiceManagementService.stopClouderaManagerService(v31Client, stack, serviceType, waitForExecution);
        }
    }

    private static boolean validateServiceCanStopOrStart(String serviceType, Map<String, String> serviceStatusMap,
            String excludedStatus) {
        return null != serviceStatusMap.get(serviceType.toLowerCase(Locale.ROOT))
                && !"NA".equalsIgnoreCase(serviceStatusMap.get(serviceType.toLowerCase(Locale.ROOT)))
                && !excludedStatus.equalsIgnoreCase(serviceStatusMap.get(serviceType.toLowerCase(Locale.ROOT)));
    }

    @Override
    public void updateConfigWithoutRestart(Table<String, String, String> configTable, CMConfigUpdateStrategy cmConfigUpdateStrategy) throws Exception {
        List<CmConfig> newConfigs = configTable.cellSet().stream()
                .map(cell -> new CmConfig(new CmServiceType(cell.getRowKey()), cell.getColumnKey(), cell.getValue()))
                .toList();
        clouderaManagerConfigModificationService.updateConfigs(newConfigs, v31Client, stack, cmConfigUpdateStrategy);
        LOGGER.info("Updating relevant configs finished for cluster {} in CM, deploying client configs and restarting services is skipped.", stack.getName());
    }

    @Override
    public void deleteClouderaManagerService(String serviceType) {
        clouderaManagerServiceManagementService.deleteClouderaManagerService(v31Client, stack, serviceType);
    }

    @Override
    public void startClouderaManagerService(String serviceType, boolean waitForExecution) {
        Map<String, String> serviceStatusMap = fetchServiceStatuses();
        if (validateServiceCanStopOrStart(serviceType, serviceStatusMap, "STARTED")) {
            clouderaManagerServiceManagementService.startClouderaManagerService(v31Client, stack, serviceType, waitForExecution);
        }
    }

    @Override
    public Map<String, String> fetchServiceStatuses() {
        ApiServiceList serviceSummary = clouderaManagerServiceManagementService.readServices(v31Client, stack.getName());
        return serviceSummary.getItems().stream()
                .collect(Collectors.toMap(ApiService::getName, item -> item.getServiceState().getValue()));
    }

    @Override
    public void updateServiceConfig(String serviceType, Map<String, String> config, List<String> roleGroupNames) {
        configService.modifyRoleBasedConfig(v31Client, stack.getName(), serviceType, config, roleGroupNames);
    }

    @Override
    public void updateTrustedRealms(TrustView trustView) {
        String realm = trustView.realm().toUpperCase(Locale.ROOT);
        LOGGER.info("Updating trusted_realms configuration in Cloudera Manager with realm: {}", realm);

        ServiceConfiguration trustedRealmConfig = new ServiceConfiguration();
        trustedRealmConfig.setServiceName("core_settings");
        trustedRealmConfig.setConfigName("trusted_realms");
        trustedRealmConfig.setValue(realm);
        updateClusterServiceConfiguration(List.of(trustedRealmConfig));
    }

    @Override
    public void updateClusterServiceConfiguration(List<ServiceConfiguration> serviceConfigurations) {
        LOGGER.info("Updating cluster service configurations in Cloudera Manager for {} entries.", serviceConfigurations.size());
        try {
            BatchResourceApi batchResourceApi = clouderaManagerApiFactory.getBatchResourceApi(v31Client);
            ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(v31Client);

            Map<String, List<ServiceConfiguration>> configsByServiceType = serviceConfigurations.stream()
                    .collect(Collectors.groupingBy(ServiceConfiguration::getServiceName));

            ApiBatchRequest batchRequest = new ApiBatchRequest();
            List<ApiBatchRequestElement> elementList = configsByServiceType.entrySet()
                    .stream()
                    .map(entry -> {
                        String serviceType = entry.getKey();
                        String serviceName = configService.getServiceName(stack.getName(), serviceType, servicesResourceApi)
                                .orElseThrow(() -> new ClouderaManagerOperationFailedException(
                                        String.format("Service of type %s not found in cluster %s", serviceType, stack.getName())));
                        ApiServiceConfig apiServiceConfig = new ApiServiceConfig();
                        entry.getValue().forEach(config ->
                                apiServiceConfig.addItemsItem(new ApiConfig().name(config.getConfigName()).value(config.getValue())));
                        return new ApiBatchRequestElement()
                                .method(HTTPMethod.PUT)
                                .url(ClouderaManagerApiClientProvider.API_V_31 + "/clusters/" + URLUtils.encodeString(stack.getName()) +
                                        "/services/" + URLUtils.encodeString(serviceName) + "/config")
                                .body(apiServiceConfig)
                                .acceptType("application/json")
                                .contentType("application/json");
                    })
                    .toList();
            batchRequest.items(elementList);
            LOGGER.info("Calling batch resource API with the following request: {}", batchRequest);
            batchResourceApi.execute(batchRequest);

            LOGGER.info("Successfully updated cluster service configurations in Cloudera Manager.");
        } catch (ApiException e) {
            LOGGER.warn("Failed to update cluster service configurations in Cloudera Manager", e);
            throw new ClouderaManagerOperationFailedException(e);
        }
    }
}