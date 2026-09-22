package com.sequenceiq.cloudbreak.cluster.api;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.google.common.collect.Table;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.ServiceConfiguration;
import com.sequenceiq.cloudbreak.cloud.model.ClouderaManagerProduct;
import com.sequenceiq.cloudbreak.cloud.model.component.StackRepoDetails;
import com.sequenceiq.cloudbreak.cluster.model.CMConfigUpdateStrategy;
import com.sequenceiq.cloudbreak.cluster.model.ParcelInfo;
import com.sequenceiq.cloudbreak.cluster.model.ParcelOperationStatus;
import com.sequenceiq.cloudbreak.cluster.model.resetjvmparams.ResetJvmParamsDiff;
import com.sequenceiq.cloudbreak.domain.stack.cluster.host.HostGroup;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceMetaData;
import com.sequenceiq.cloudbreak.domain.view.ClusterComponentView;
import com.sequenceiq.cloudbreak.dto.KerberosConfig;
import com.sequenceiq.cloudbreak.dto.StackDtoDelegate;
import com.sequenceiq.cloudbreak.dto.TrustView;
import com.sequenceiq.cloudbreak.service.CloudbreakException;

public interface ClusterModificationService {

    List<String> upscaleCluster(Map<HostGroup, Set<InstanceMetaData>> instanceMetaDatasByHostGroup) throws CloudbreakException;

    void configureZookeeperToKraftMigration(StackDtoDelegate stackDtoDelegate) throws CloudbreakException;

    void alignKafkaBrokerMetadataStore(StackDtoDelegate stackDtoDelegate);

    void migrateZookeeperToKraft(StackDtoDelegate stackDtoDelegate) throws CloudbreakException;

    void finalizeZookeeperToKraftMigration(StackDtoDelegate stackDtoDelegate) throws CloudbreakException;

    void rollbackZookeeperToKraftMigration(StackDtoDelegate stackDtoDelegate) throws CloudbreakException;

    void installKraftAsStopped(StackDtoDelegate stackDtoDelegate) throws CloudbreakException;

    void stopCluster(boolean full) throws CloudbreakException;

    void startCluster() throws CloudbreakException;

    void startCluster(boolean servicesOnly) throws CloudbreakException;

    void startClusterManagerAndAgents() throws CloudbreakException;

    void deployConfigAndRestartClusterServices(boolean rollingRestart) throws CloudbreakException;

    void reconfigureCMMemory() throws CloudbreakException;

    String getStackRepositoryJson(StackRepoDetails repoDetails, String stackRepoId);

    void upgradeClusterRuntime(Set<ClouderaManagerProduct> products, boolean cdhPatchUpgrade, Optional<String> remoteDataContext, boolean rollingUpgradeEnabled)
            throws CloudbreakException;

    Set<ParcelInfo> gatherInstalledParcels(String stackName);

    Set<ParcelInfo> getAllParcels(String stackName);

    void updateServiceConfigAndRestartService(String serviceName, String configName, String newConfigValue) throws Exception;

    void updateServiceConfig(String serviceName, Map<String, String> config) throws CloudbreakException;

    void updateParcelSettings(Set<ClouderaManagerProduct> products) throws CloudbreakException;

    void downloadParcels(Set<ClouderaManagerProduct> products) throws CloudbreakException;

    void distributeParcels(Set<ClouderaManagerProduct> products) throws CloudbreakException;

    Optional<String> getRoleConfigValueByServiceType(String clusterName, String roleConfigGroup, String serviceType, String configName);

    void updateRoleConfigByServiceType(String clusterName, String roleType, String serviceType, Map<String, String> config) throws CloudbreakException;

    Optional<String> getServiceConfigValue(String clusterName, String serviceType, String configName);

    ParcelOperationStatus removeUnusedParcels(Set<ClusterComponentView> usedParcelComponents, Set<String> parcelNamesFromImage)
            throws CloudbreakException;

    void removeUnusedParcelVersions(Set<ClouderaManagerProduct> products);

    boolean isRolePresent(String clusterName, String roleConfigGroup, String serviceType);

    boolean isServicePresent(String clusterName, String serviceType);

    boolean isServicePresentOrFail(String clusterName, String serviceType) throws CloudbreakException;

    default void stopComponents(Map<String, String> components, String hostname) {
        throw new UnsupportedOperationException("Interface not implemented.");
    }

    default void ensureComponentsAreStopped(Map<String, String> components, String hostname) {
        throw new UnsupportedOperationException("Interface not implemented.");
    }

    default void initComponents(Map<String, String> components, String hostname) {
        throw new UnsupportedOperationException("Interface not implemented.");
    }

    default void installComponents(Map<String, String> components, String hostname) {
        throw new UnsupportedOperationException("Interface not implemented.");
    }

    default void regenerateKerberosKeytabs(String hostname, KerberosConfig kerberosConfig) {
        throw new UnsupportedOperationException("Interface not implemented.");
    }

    default void startComponents(Map<String, String> components, String hostname) {
        throw new UnsupportedOperationException("Interface not implemented.");
    }

    void hostsStartRoles(List<String> hostNames);

    void hostsStopRoles(List<String> hostNames);

    void restartAll(boolean withMgmtServices);

    default void restartClusterServices(boolean restartStaleServices) {
        throw new UnsupportedOperationException("Interface not implemented.");
    }

    void rollingRestartServices(boolean restartStaleOnly);

    void updateConfig(Table<String, String, String> configTable, CMConfigUpdateStrategy cmConfigUpdateStrategy) throws Exception;

    void updateConfigWithoutRestart(Table<String, String, String> configTable, CMConfigUpdateStrategy cmConfigUpdateStrategy) throws Exception;

    void stopClouderaManagerService(String serviceType, boolean waitForExecution) throws Exception;

    void deleteClouderaManagerService(String serviceType) throws Exception;

    void startClouderaManagerService(String serviceType, boolean waitForExecution) throws Exception;

    Map<String, String> fetchServiceStatuses() throws Exception;

    void restartServiceRoleByType(String serviceType, String roleType);

    void rollingRestartServiceRolesByType(String serviceType, List<String> roleTypes, boolean staleConfigsOnly);

    void deployServiceClientConfig(String serviceType);

    Set<String> getActiveServiceRoleTypes(String clusterName, String serviceType, Set<String> roleTypes);

    Set<String> getInactiveServiceRoleTypes(String clusterName, String serviceType, Set<String> roleTypes);

    void updateServiceConfig(String serviceType, Map<String, String> config, List<String> roleGroupNames) throws CloudbreakException;

    void restartMgmtServices() throws Exception;

    void reallocateMemory(boolean resetUserConfigs) throws Exception;

    boolean reallocateMemory(boolean resetUserConfigs, List<String> hostFqdns) throws Exception;

    ResetJvmParamsDiff reallocateMemoryDiff();

    String getStackCdhVersion(String stackName) throws Exception;

    void updateTrustedRealms(TrustView trustView);

    void updateClusterServiceConfiguration(List<ServiceConfiguration> serviceConfigurations);
}