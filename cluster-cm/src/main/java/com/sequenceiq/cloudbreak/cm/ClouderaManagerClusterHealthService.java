package com.sequenceiq.cloudbreak.cm;

import static com.cloudera.api.swagger.model.ApiHealthSummary.BAD;
import static com.cloudera.api.swagger.model.ApiHealthSummary.CONCERNING;
import static com.cloudera.api.swagger.model.ApiHealthSummary.DISABLED;
import static com.cloudera.api.swagger.model.ApiHealthSummary.GOOD;
import static com.cloudera.api.swagger.model.ApiHealthSummary.HISTORY_NOT_AVAILABLE;
import static com.cloudera.api.swagger.model.ApiHealthSummary.NOT_AVAILABLE;
import static com.sequenceiq.cloudbreak.cloud.model.HostName.hostName;
import static com.sequenceiq.cloudbreak.cm.util.ClouderaManagerHostHealthUtil.getHostScmHealthChecks;
import static com.sequenceiq.cloudbreak.common.type.HealthCheckResult.HEALTHY;
import static com.sequenceiq.cloudbreak.common.type.HealthCheckResult.UNHEALTHY;
import static java.util.Objects.nonNull;
import static org.apache.commons.collections4.CollectionUtils.emptyIfNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Service;

import com.cloudera.api.swagger.HostsResourceApi;
import com.cloudera.api.swagger.RolesResourceApi;
import com.cloudera.api.swagger.ServicesResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiClusterTemplateService;
import com.cloudera.api.swagger.model.ApiCommissionState;
import com.cloudera.api.swagger.model.ApiEntityStatus;
import com.cloudera.api.swagger.model.ApiHealthCheck;
import com.cloudera.api.swagger.model.ApiHealthSummary;
import com.cloudera.api.swagger.model.ApiHost;
import com.cloudera.api.swagger.model.ApiHostList;
import com.cloudera.api.swagger.model.ApiRole;
import com.cloudera.api.swagger.model.ApiRoleList;
import com.cloudera.api.swagger.model.ApiRoleRef;
import com.cloudera.api.swagger.model.ApiRoleState;
import com.cloudera.api.swagger.model.ApiService;
import com.cloudera.api.swagger.model.ApiServiceList;
import com.cloudera.api.swagger.model.ApiServiceState;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.Sets;
import com.sequenceiq.cloudbreak.client.HttpClientConfig;
import com.sequenceiq.cloudbreak.cloud.model.HostName;
import com.sequenceiq.cloudbreak.cluster.api.ClusterHealthService;
import com.sequenceiq.cloudbreak.cluster.model.FailedClusterRole;
import com.sequenceiq.cloudbreak.cluster.model.stopstart.DetailedCertHealthCheck;
import com.sequenceiq.cloudbreak.cluster.model.stopstart.DetailedHostHealthCheck;
import com.sequenceiq.cloudbreak.cluster.model.stopstart.DetailedServicesHealthCheck;
import com.sequenceiq.cloudbreak.cluster.model.stopstart.HostCommissionState;
import com.sequenceiq.cloudbreak.cluster.service.ClusterClientInitException;
import com.sequenceiq.cloudbreak.cluster.status.DetailedHostStatuses;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerApiClientProvider;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerClientInitException;
import com.sequenceiq.cloudbreak.cm.client.retry.ClouderaManagerApiFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerRoleLogFetcher;
import com.sequenceiq.cloudbreak.cm.exception.RoleLogTarget;
import com.sequenceiq.cloudbreak.cm.util.ClouderaManagerApiExceptionUtil;
import com.sequenceiq.cloudbreak.cmtemplate.CMRepositoryVersionUtil;
import com.sequenceiq.cloudbreak.cmtemplate.CmTemplateProcessor;
import com.sequenceiq.cloudbreak.cmtemplate.CmTemplateProcessorFactory;
import com.sequenceiq.cloudbreak.cmtemplate.configproviders.yarn.YarnRoles;
import com.sequenceiq.cloudbreak.common.exception.CloudbreakServiceException;
import com.sequenceiq.cloudbreak.common.type.HealthCheckResult;
import com.sequenceiq.cloudbreak.dto.StackDtoDelegate;
import com.sequenceiq.cloudbreak.view.ClusterView;

@Service
@Scope("prototype")
public class ClouderaManagerClusterHealthService implements ClusterHealthService {

    private static final String NODE_MANAGER_HOST_HEALTH = "NODE_MANAGER_HOST_HEALTH";

    private static final String FULL_WITH_HEALTH_CHECK_EXPLANATION = "FULL_WITH_HEALTH_CHECK_EXPLANATION";

    private static final String HOST_AGENT_CERTIFICATE_EXPIRY = "HOST_AGENT_CERTIFICATE_EXPIRY";

    private static final String NODE_MANAGER_CONNECTIVITY = "NODE_MANAGER_CONNECTIVITY";

    private static final int MAX_FAILED_ROLE_REASON_LENGTH = 200;

    private static final Logger LOGGER = LoggerFactory.getLogger(ClouderaManagerClusterHealthService.class);

    private static final Set<ApiHealthSummary> IGNORED_HEALTH_SUMMARIES = Sets.immutableEnumSet(
            DISABLED,
            NOT_AVAILABLE,
            HISTORY_NOT_AVAILABLE
    );

    private static final Set<ApiEntityStatus> FAILED_ENTITY_STATUSES = Sets.immutableEnumSet(
            ApiEntityStatus.BAD_HEALTH,
            ApiEntityStatus.DOWN
    );

    // A role in any stage of (de)commissioning is being taken down on purpose, so a STOPPED/UNKNOWN role state is
    // expected rather than a failed start. The whole lifecycle (in-progress and terminal) is covered to avoid false
    // positives when a downscale is interrupted mid-decommission.
    private static final Set<ApiCommissionState> DECOMMISSIONED_COMMISSION_STATES = Sets.immutableEnumSet(
            ApiCommissionState.DECOMMISSIONING,
            ApiCommissionState.DECOMMISSIONED,
            ApiCommissionState.OFFLINING,
            ApiCommissionState.OFFLINED
    );

    @Value("${cb.cm.role.failure.discovery.timeout.seconds:30}")
    private long failureDiscoveryTimeoutSeconds;

    @Inject
    private ClouderaManagerApiClientProvider clouderaManagerApiClientProvider;

    @Inject
    private ClouderaManagerApiFactory clouderaManagerApiFactory;

    @Inject
    private CmTemplateProcessorFactory cmTemplateProcessorFactory;

    @Inject
    private ClouderaManagerRoleLogFetcher clouderaManagerRoleLogFetcher;

    private StackDtoDelegate stack;

    private ApiClient apiClient;

    private HttpClientConfig httpClientConfig;

    public ClouderaManagerClusterHealthService(StackDtoDelegate stack, HttpClientConfig httpClientConfig) {
        this.stack = stack;
        this.httpClientConfig = httpClientConfig;
    }

    @PostConstruct
    private void initApiClient() throws ClusterClientInitException {
        ClusterView cluster = stack.getCluster();
        String user = cluster.getCloudbreakClusterManagerUser();
        String password = cluster.getCloudbreakClusterManagerPassword();
        try {
            apiClient = clouderaManagerApiClientProvider.getV31Client(stack.getGatewayPort(), user, password, httpClientConfig);
        } catch (ClouderaManagerClientInitException e) {
            throw new ClusterClientInitException(e);
        }
    }

    @Override
    public Map<String, String> readServicesHealth(String stackName) {
        ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(apiClient);
        try {
            List<ApiService> apiServiceList = servicesResourceApi.readServices(stackName, DataView.FULL.name()).getItems();
            Map<String, String> componentWithHealthCheck = apiServiceList.stream()
                    .flatMap(apiService -> apiService.getHealthChecks().stream())
                    .collect(Collectors.toMap(
                            apiHealthCheck -> apiHealthCheck.getName(),
                            apiHealthCheck -> apiHealthCheck.getSummary().toString()
                    ));
            return componentWithHealthCheck;
        } catch (ApiException e) {
            LOGGER.error("Error when reading services from CM", e);
            throw new CloudbreakServiceException(ClouderaManagerApiExceptionUtil.extractMessage(e), e);
        }
    }

    @Override
    public boolean isClusterManagerRunning() {
        try {
            clouderaManagerApiFactory.getClouderaManagerResourceApi(apiClient).getVersion();
            return true;
        } catch (ApiException e) {
            LOGGER.info("Failed to get version info from CM");
            return false;
        }
    }

    @Override
    public DetailedHostStatuses getDetailedHostStatuses(Optional<String> runtimeVersion) {
        List<ApiHost> apiHosts = getHostsFromCM();
        List<ApiRole> apiRoles = getRolesFromCM(extractYarnServiceNameFromBlueprint(stack), null);
        Map<HostName, Optional<DetailedHostHealthCheck>> hostsHealth = apiHosts.stream().collect(Collectors.toMap(
                apiHost -> hostName(apiHost.getHostname()),
                this::getDetailedHostHealthCheck));

        Map<HostName, Optional<DetailedServicesHealthCheck>> servicesHealth = apiHosts.stream().collect(Collectors.toMap(
                apiHost -> hostName(apiHost.getHostname()),
                apiHost -> getDetailedServicesHealthCheck(apiHost, runtimeVersion, apiRoles)));

        Map<HostName, Optional<DetailedCertHealthCheck>>  certHealth = apiHosts.stream().collect(Collectors.toMap(
                apiHost -> hostName(apiHost.getHostname()),
                this::getDetailedCertificateCheck));

        DetailedHostStatuses detailedHostStatuses = new DetailedHostStatuses(hostsHealth, servicesHealth, certHealth);

        LOGGER.debug("Creating 'DetailedHostStatuses' with {}", detailedHostStatuses);

        return detailedHostStatuses;
    }

    @Override
    public Set<String> getDisconnectedNodeManagers() {
        List<ApiRole> apiNodeManagerRoles = getNodemanagerRolesFromCM(stack);
        return collectDisconnectedNodeManagers(apiNodeManagerRoles);
    }

    /**
     * Collects every failed role across all services of the cluster, ignoring roles in maintenance mode. A role counts
     * as failed when its CM health summary is BAD, its entity status is DOWN or BAD_HEALTH, or it is STOPPED/UNKNOWN
     * while its service is STARTED (see {@link #isRoleFailed}). As with the other read methods of this class, a CM API
     * error is not swallowed here but propagated as a {@link RuntimeException} so the caller can decide how to react.
     */
    @Override
    public List<FailedClusterRole> getFailedRoles() {
        List<FailedClusterRole> failedRoles = new ArrayList<>();
        List<ApiService> services = getServicesFromCM();
        long deadlineNanos = nanoTime() + TimeUnit.SECONDS.toNanos(failureDiscoveryTimeoutSeconds);
        int scannedServices = 0;
        for (ApiService apiService : services) {
            if (canSkipService(apiService)) {
                LOGGER.debug("Skipping service {} for failed role discovery, its SUMMARY health is {} and state is {}",
                        apiService.getName(), apiService.getHealthSummary(), apiService.getServiceState());
                continue;
            }
            // Bound the N+1 readRoles scan: each not-skipped service needs one more CM call, so stop once the time
            // budget is spent. This is the failure path only, so returning the roles found so far can at worst omit
            // some failure context from the conclusion, never change the operation's outcome.
            if (nanoTime() >= deadlineNanos) {
                LOGGER.warn("Failed role discovery time budget of {}s exhausted after scanning {} of {} service(s), "
                                + "returning the {} failed role(s) found so far and skipping the rest",
                        failureDiscoveryTimeoutSeconds, scannedServices, services.size(), failedRoles.size());
                break;
            }
            scannedServices++;
            for (ApiRole apiRole : emptyIfNull(getRolesFromCM(apiService.getName(), null))) {
                if (isRoleFailed(apiRole, apiService)) {
                    failedRoles.add(toFailedClusterRole(apiService, apiRole));
                }
            }
        }
        LOGGER.debug("Collected {} failed Cloudera Manager role(s): {}", failedRoles.size(), failedRoles);
        return failedRoles;
    }

    /**
     * A service whose SUMMARY-view health is GOOD and whose state is STARTED cannot host a failed role, so it is safe to
     * skip the per-service {@code readRoles} call for it. Anything else (BAD/CONCERNING health, a non-STARTED or unknown
     * state) is still scanned.
     */
    private boolean canSkipService(ApiService apiService) {
        return GOOD.equals(apiService.getHealthSummary()) && ApiServiceState.STARTED.equals(apiService.getServiceState());
    }

    @VisibleForTesting
    long nanoTime() {
        return System.nanoTime();
    }

    /**
     * Delegates to the best-effort {@link ClouderaManagerRoleLogFetcher}, reusing this service's ApiClient and the
     * cluster name. Never throws; roles whose stderr cannot be fetched are simply absent from the result.
     */
    @Override
    public Map<String, String> getRoleStderrExtracts(List<FailedClusterRole> roles) {
        if (roles == null || roles.isEmpty()) {
            return Map.of();
        }
        List<RoleLogTarget> targets = roles.stream()
                .map(role -> new RoleLogTarget(stack.getName(), role.serviceName(), role.roleName()))
                .toList();
        Map<RoleLogTarget, String> extracts = clouderaManagerRoleLogFetcher.fetchExtracts(apiClient, targets);
        // Key by service + role so two roles that share a name across different services never overwrite each other.
        Map<String, String> extractsByServiceRole = new LinkedHashMap<>();
        extracts.forEach((target, extract) -> extractsByServiceRole.put(target.serviceName() + "/" + target.roleName(), extract));
        return extractsByServiceRole;
    }

    private List<ApiService> getServicesFromCM() {
        ServicesResourceApi servicesResourceApi = clouderaManagerApiFactory.getServicesResourceApi(apiClient);
        try {
            ApiServiceList serviceList = servicesResourceApi.readServices(stack.getName(), DataView.SUMMARY.name());
            List<ApiService> services = serviceList.getItems();
            return services != null ? services : Collections.emptyList();
        } catch (ApiException e) {
            LOGGER.error("Error when reading services from CM", e);
            throw new CloudbreakServiceException(e.getMessage(), e);
        }
    }

    /**
     * A role is considered failed when, ignoring roles in maintenance mode, any of the following holds: its CM health
     * summary is BAD; its entity status is {@link ApiEntityStatus#BAD_HEALTH} or {@link ApiEntityStatus#DOWN}; or it is
     * STOPPED/UNKNOWN while its service is STARTED (a role that failed to start would otherwise be missed, as it never
     * reaches BAD health).
     */
    private boolean isRoleFailed(ApiRole apiRole, ApiService apiService) {
        if (Boolean.TRUE.equals(apiRole.isMaintenanceMode())) {
            return false;
        }
        return BAD.equals(apiRole.getHealthSummary())
                || FAILED_ENTITY_STATUSES.contains(apiRole.getEntityStatus())
                || isRoleStoppedWhileServiceStarted(apiRole, apiService);
    }

    private boolean isRoleStoppedWhileServiceStarted(ApiRole apiRole, ApiService apiService) {
        if (!ApiServiceState.STARTED.equals(apiService.getServiceState())) {
            return false;
        }
        // A (de)commissioned role is intentionally stopped (e.g. after a downscale), so do not treat its STOPPED/UNKNOWN
        // state as a failed start. The BAD-health and entity-status checks in isRoleFailed still apply, so a genuinely
        // unhealthy decommissioned role is not hidden.
        if (DECOMMISSIONED_COMMISSION_STATES.contains(apiRole.getCommissionState())) {
            return false;
        }
        ApiRoleState roleState = apiRole.getRoleState();
        return ApiRoleState.STOPPED.equals(roleState) || ApiRoleState.UNKNOWN.equals(roleState);
    }

    private FailedClusterRole toFailedClusterRole(ApiService apiService, ApiRole apiRole) {
        String hostName = apiRole.getHostRef() != null ? apiRole.getHostRef().getHostname() : null;
        return new FailedClusterRole(apiService.getName(), apiRole.getName(), hostName, buildFailedRoleReason(apiRole, apiService));
    }

    private String buildFailedRoleReason(ApiRole apiRole, ApiService apiService) {
        String reason = emptyIfNull(apiRole.getHealthChecks()).stream()
                .filter(healthCheck -> BAD.equals(healthCheck.getSummary()))
                .map(this::formatHealthCheck)
                .collect(Collectors.joining("; "));
        if (StringUtils.isBlank(reason)) {
            reason = buildStateReason(apiRole, apiService);
        }
        return StringUtils.abbreviate(reason, MAX_FAILED_ROLE_REASON_LENGTH);
    }

    private String buildStateReason(ApiRole apiRole, ApiService apiService) {
        if (isRoleStoppedWhileServiceStarted(apiRole, apiService)) {
            return "role is " + apiRole.getRoleState() + " while service is " + apiService.getServiceState();
        }
        if (apiRole.getEntityStatus() != null) {
            return "role entity status is " + apiRole.getEntityStatus();
        }
        return "role is in a failed state";
    }

    private String formatHealthCheck(ApiHealthCheck healthCheck) {
        return StringUtils.isBlank(healthCheck.getExplanation())
                ? healthCheck.getName()
                : healthCheck.getName() + ": " + healthCheck.getExplanation();
    }

    private List<ApiHost> getHostsFromCM() {
        HostsResourceApi hostsResourceApi = clouderaManagerApiFactory.getHostsResourceApi(apiClient);
        try {
            ApiHostList apiHostList = hostsResourceApi.readHosts(null, null, FULL_WITH_HEALTH_CHECK_EXPLANATION);
            LOGGER.info("Retrieved HostsList from CM HostsResourceApi readHosts call: {}", apiHostList);
            return apiHostList.getItems();
        } catch (ApiException e) {
            LOGGER.error("Error when reading hosts from CM", e);
            throw new RuntimeException(ClouderaManagerApiExceptionUtil.extractMessage(e), e);
        }
    }

    private List<ApiRole> getRolesFromCM(String serviceRefName, String queryFilter) {
        RolesResourceApi rolesResourceApi = clouderaManagerApiFactory.getRolesResourceApi(apiClient);
        ApiRoleList roles = null;
        try {
            roles = rolesResourceApi.readRoles(stack.getName(), serviceRefName, queryFilter, FULL_WITH_HEALTH_CHECK_EXPLANATION);
            LOGGER.debug("Fetched ApiRoleList from CM RolesResourceAPI readRoles call: {}", roles);
            return roles.getItems();
        } catch (ApiException e) {
            LOGGER.error("Error when reading roles from CM", e);
            throw new RuntimeException(ClouderaManagerApiExceptionUtil.extractMessage(e), e);
        }
    }

    private List<ApiRole> getNodemanagerRolesFromCM(StackDtoDelegate stack) {
        String yarnServiceName = extractYarnServiceNameFromBlueprint(stack);
        return emptyIfNull(getRolesFromCM(yarnServiceName, null)).stream()
                .filter(role -> YarnRoles.NODEMANAGER.equalsIgnoreCase(role.getType())).toList();
    }

    private Optional<DetailedHostHealthCheck> getDetailedHostHealthCheck(ApiHost apiHost) {
        return getHostScmHealthChecks(apiHost)
                .filter(health -> !IGNORED_HEALTH_SUMMARIES.contains(health.getSummary()))
                .findFirst()
                .map(apiHealthCheck -> new DetailedHostHealthCheck(healthSummaryToHealthCheckResult(apiHealthCheck.getSummary()),
                        Boolean.TRUE.equals(apiHost.isMaintenanceMode()),
                        HostCommissionState.valueOf(apiHost.getCommissionState().getValue()),
                        apiHost.getLastHeartbeat() != null ? apiHost.getLastHeartbeat().toString() : null));
    }

    private Optional<DetailedServicesHealthCheck> getDetailedServicesHealthCheck(ApiHost apiHost, Optional<String> runtimeVersion, List<ApiRole> apiRoles) {
        if (CMRepositoryVersionUtil.isCmServicesHealthCheckAllowed(runtimeVersion)) {
            Set<String> servicesRolesWithBadHealth = getServicesRolesWithBadHealth(apiHost, apiRoles);

            Set<String> servicesNotRunning = emptyIfNull(apiHost.getRoleRefs()).stream()
                    .filter(roleRef -> nonNull(roleRef.getRoleStatus()))
                    .filter(roleRef -> isRoleStopped(roleRef.getRoleStatus()))
                    .map(ApiRoleRef::getServiceName)
                    .collect(Collectors.toSet());

            return Optional.of(new DetailedServicesHealthCheck(servicesRolesWithBadHealth, servicesNotRunning));
        }
        return Optional.empty();
    }

    private Set<String> getServicesRolesWithBadHealth(ApiHost apiHost, List<ApiRole> apiRoles) {
        for (ApiRole apiRole : apiRoles) {
            if (apiRole.getHostRef().getHostname().equals(apiHost.getHostname())) {
                return collectUnhealthyHealthChecks(apiRole, apiHost);
            }
        }
        return Collections.emptySet();
    }

    private Set<String> collectUnhealthyHealthChecks(ApiRole apiRole, ApiHost apiHost) {
        boolean certificateUnhealthy = emptyIfNull(apiHost.getHealthChecks()).stream()
                .filter(health -> HOST_AGENT_CERTIFICATE_EXPIRY.equals(health.getName()))
                .findFirst()
                .map(i -> BAD.equals(i.getSummary()))
                .orElse(Boolean.FALSE);
        return emptyIfNull(apiRole.getHealthChecks())
                .stream()
                .filter(apiHealthCheck -> isHealthCheckUnhealthy(apiHealthCheck, certificateUnhealthy))
                .map(ApiHealthCheck::getName)
                .collect(Collectors.toSet());
    }

    private boolean isHealthCheckUnhealthy(ApiHealthCheck apiHealthCheck, boolean certificateUnhealthy) {
        ApiHealthSummary summary = apiHealthCheck.getSummary();
        if (BAD.equals(summary)) {
            return true;
        }
        if (CONCERNING.equals(summary)) {
            if (NODE_MANAGER_HOST_HEALTH.equals(apiHealthCheck.getName())) {
                return certificateUnhealthy;
            }
        }
        return false;
    }

    private Set<String> collectDisconnectedNodeManagers(List<ApiRole> allNMRoles) {
        return allNMRoles.stream()
                .filter(this::isNodeManagerDisconnected)
                .filter(nm -> nonNull(nm.getHostRef()))
                .map(nm -> nm.getHostRef().getHostname())
                .map(StringUtils::lowerCase)
                .collect(Collectors.toUnmodifiableSet());
    }

    private boolean isNodeManagerDisconnected(ApiRole role) {
        Predicate<ApiHealthCheck> disconnectedNMCheck = hc -> {
            ApiHealthSummary summary = hc.getSummary();
            String healthCheckName = hc.getName();
            // The connectivty health check is disabled if the nodes are decommissioned
            return NODE_MANAGER_CONNECTIVITY.equals(healthCheckName) && (BAD.equals(summary) || CONCERNING.equals(summary));
        };
        return emptyIfNull(role.getHealthChecks()).stream().anyMatch(disconnectedNMCheck);
    }

    private Optional<DetailedCertHealthCheck> getDetailedCertificateCheck(ApiHost apiHost) {
        return emptyIfNull(apiHost.getHealthChecks()).stream()
                .filter(health -> HOST_AGENT_CERTIFICATE_EXPIRY.equals(health.getName()))
                .findFirst()
                .map(apiHealthCheck ->
                        new DetailedCertHealthCheck(healthSummaryToHealthCheckResult(apiHealthCheck.getSummary()),
                                apiHealthCheck.getExplanation()));
    }

    private HealthCheckResult healthSummaryToHealthCheckResult(ApiHealthSummary apiHealthSummary) {
        if (GOOD.equals(apiHealthSummary)) {
            return HEALTHY;
        }
        return UNHEALTHY;
    }

    private boolean isRoleStopped(ApiRoleState apiRoleState) {
        return switch (apiRoleState) {
            case STOPPED, STOPPING -> true;
            default -> false;
        };
    }

    @VisibleForTesting
    protected String extractYarnServiceNameFromBlueprint(StackDtoDelegate stack) {
        CmTemplateProcessor templateProcessor = cmTemplateProcessorFactory.get(stack.getBlueprintJsonText());
        return templateProcessor.getServiceByType(YarnRoles.YARN).map(ApiClusterTemplateService::getRefName).orElse(null);
    }
}
