package com.sequenceiq.cloudbreak.cm;

import static com.sequenceiq.cloudbreak.cloud.model.HostName.hostName;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.test.util.ReflectionTestUtils;

import com.cloudera.api.swagger.HostsResourceApi;
import com.cloudera.api.swagger.RolesResourceApi;
import com.cloudera.api.swagger.ServicesResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiCommissionState;
import com.cloudera.api.swagger.model.ApiEntityStatus;
import com.cloudera.api.swagger.model.ApiHealthCheck;
import com.cloudera.api.swagger.model.ApiHealthSummary;
import com.cloudera.api.swagger.model.ApiHost;
import com.cloudera.api.swagger.model.ApiHostList;
import com.cloudera.api.swagger.model.ApiHostRef;
import com.cloudera.api.swagger.model.ApiRole;
import com.cloudera.api.swagger.model.ApiRoleList;
import com.cloudera.api.swagger.model.ApiRoleRef;
import com.cloudera.api.swagger.model.ApiRoleState;
import com.cloudera.api.swagger.model.ApiService;
import com.cloudera.api.swagger.model.ApiServiceList;
import com.cloudera.api.swagger.model.ApiServiceState;
import com.sequenceiq.cloudbreak.client.HttpClientConfig;
import com.sequenceiq.cloudbreak.cluster.model.FailedClusterRole;
import com.sequenceiq.cloudbreak.cluster.status.DetailedHostStatuses;
import com.sequenceiq.cloudbreak.cm.client.retry.ClouderaManagerApiFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerRoleLogFetcher;
import com.sequenceiq.cloudbreak.cm.exception.RoleLogTarget;
import com.sequenceiq.cloudbreak.cmtemplate.configproviders.yarn.YarnRoles;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.cluster.Cluster;
import com.sequenceiq.cloudbreak.dto.StackDtoDelegate;

class ClouderaManagerClusterHealthServiceTest {

    private static final String RESOURCEMANAGER = YarnRoles.RESOURCEMANAGER;

    private static final String NODEMANAGER = YarnRoles.NODEMANAGER;

    private static final String HOST_SCM_HEALTH = "HOST_SCM_HEALTH";

    private static final String NODE_MANAGER_HOST_HEALTH = "NODE_MANAGER_HOST_HEALTH";

    private static final String YARN_RESOURCEMANAGERS_HEALTH = "YARN_RESOURCEMANAGERS_HEALTH";

    private static final String HOST_AGENT_CERTIFICATE_EXPIRY = "HOST_AGENT_CERTIFICATE_EXPIRY";

    private static final String FULL_WITH_HEALTH_CHECK_EXPLANATION = "FULL_WITH_HEALTH_CHECK_EXPLANATION";

    private static final String NODE_MANAGER_CONNECTIVITY = "NODE_MANAGER_CONNECTIVITY";

    private static final String NODE_MANAGER_HEALTH_CHECKER = "NODE_MANAGER_HEALTH_CHECKER";

    private static final String NODE_MANAGER_SCM_HEALTH = "NODE_MANAGER_SCM_HEALTH";

    private static final String NODEMANAGER_LOG_DIRECTORIES_FREE_SPACE = "NODEMANAGER_LOG_DIRECTORIES_FREE_SPACE";

    private static final String RESOURCE_MANAGER_FILE_DESCRIPTOR = "RESOURCE_MANAGER_FILE_DESCRIPTOR";

    private static final String RUNTIME = "7.2.16";

    private static final String STACK_NAME = "test-cluster";

    @Mock
    private ApiClient apiClient;

    @Mock
    private ClouderaManagerApiFactory clouderaManagerApiFactory;

    @Mock
    private HostsResourceApi hostsResourceApi;

    @Mock
    private ServicesResourceApi servicesResourceApi;

    @Mock
    private RolesResourceApi rolesResourceApi;

    @Mock
    private ClouderaManagerRoleLogFetcher clouderaManagerRoleLogFetcher;

    @InjectMocks
    private ClouderaManagerClusterHealthService underTest;

    @BeforeEach
    void setUp() {
        Stack stack = new Stack();
        stack.setName(STACK_NAME);
        Cluster cluster = new Cluster();
        cluster.setName(STACK_NAME);
        stack.setCluster(cluster);

        HttpClientConfig clientConfig = new HttpClientConfig("1.2.3.4", null, null, null);

        underTest = new ClouderaManagerClusterHealthService(stack, clientConfig);

        MockitoAnnotations.openMocks(this);
        ReflectionTestUtils.setField(underTest, "failureDiscoveryTimeoutSeconds", 30L);

        when(clouderaManagerApiFactory.getHostsResourceApi(apiClient)).thenReturn(hostsResourceApi);
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
    }

    @Test
    void testReadServicesHealth() throws ApiException {
        underTest = spy(underTest);
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        ApiService apiService = new ApiService().name("yarn").addHealthChecksItem(new ApiHealthCheck()
                .name(YARN_RESOURCEMANAGERS_HEALTH).summary(ApiHealthSummary.GOOD));
        ApiServiceList apiServiceList =  new ApiServiceList().items(Collections.singletonList(apiService));
        when(servicesResourceApi.readServices("trial", DataView.FULL.name())).thenReturn(apiServiceList);

        Map<String, String> result = underTest.readServicesHealth("trial");
        assertEquals(result.get(YARN_RESOURCEMANAGERS_HEALTH), "GOOD");
    }

    @Test
    void testAllGoodHealthChecks() throws ApiException {

        underTest = spy(underTest);
        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        mockHosts(
                new ApiHost().hostname("host-1")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD)),
                new ApiHost().hostname("host-2")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD))
        );

        mockRoles(
                new ApiRole().name("resourcemanager").type(RESOURCEMANAGER).hostRef(new ApiHostRef().hostname("host-1")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(RESOURCE_MANAGER_FILE_DESCRIPTOR).summary(ApiHealthSummary.GOOD)),
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-2")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.GOOD))
        );

        DetailedHostStatuses result = underTest.getDetailedHostStatuses(Optional.of(RUNTIME));

        assertThat(result.isHostHealthy(hostName("host-1"))).isTrue();
        assertThat(result.isHostHealthy(hostName("host-2"))).isTrue();
    }

    @Test
    void testUnrecognisedHealthCheckItemFiltered() throws ApiException {

        underTest = spy(underTest);
        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        mockRoles(
                new ApiRole().name("resourcemanager").type(RESOURCEMANAGER).hostRef(new ApiHostRef().hostname("host-1")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(RESOURCE_MANAGER_FILE_DESCRIPTOR).summary(ApiHealthSummary.GOOD)),
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-2")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.GOOD))
        );
        mockHosts(
                new ApiHost().hostname("host-1")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name("unrecognised health check").summary(ApiHealthSummary.GOOD)),
                new ApiHost().hostname("host-2")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD))
        );

        DetailedHostStatuses result = underTest.getDetailedHostStatuses(Optional.of(RUNTIME));

        assertThat(result.isHostHealthy(hostName("host-1"))).isTrue();
    }

    @Test
    void testUnhealthyHostsAndCertificates() throws ApiException {

        underTest = spy(underTest);
        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        mockRoles(
                new ApiRole().name("resourcemanager").type(RESOURCEMANAGER).hostRef(new ApiHostRef().hostname("host-1")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(RESOURCE_MANAGER_FILE_DESCRIPTOR).summary(ApiHealthSummary.GOOD)),
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-2")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.GOOD)),
                new ApiRole().name("nodemanager-compute1").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-3")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.GOOD)),
                new ApiRole().name("nodemanager-compute2").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-4")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.GOOD))
        );

        mockHosts(
                new ApiHost().hostname("host-1")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.BAD)
                                .explanation("Expiring"))
                        .addRoleRefsItem(new ApiRoleRef().roleName("role-1").serviceName("service-1").healthSummary(ApiHealthSummary.GOOD))
                        .addRoleRefsItem(new ApiRoleRef().roleName("role-2").serviceName("service-2").healthSummary(ApiHealthSummary.GOOD)),
                new ApiHost().hostname("host-2")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD))
                        .addRoleRefsItem(new ApiRoleRef().roleName("role-1").serviceName("service-1").healthSummary(ApiHealthSummary.GOOD))
                        .addRoleRefsItem(new ApiRoleRef().roleName("role-2").serviceName("service-2").healthSummary(ApiHealthSummary.GOOD)),
                new ApiHost().hostname("host-3")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.BAD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD)),
                new ApiHost().hostname("host-4")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.CONCERNING))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD))
        );

        DetailedHostStatuses result = underTest.getDetailedHostStatuses(Optional.of(RUNTIME));

        assertThat(result.isCertExpiring(hostName("host-1"))).isTrue();
        assertThat(result.getCertHealth().get(hostName("host-1")).get().getExplanation()).isEqualTo("Expiring");
        assertThat(result.isHostHealthy(hostName("host-2"))).isTrue();
        assertThat(result.isHostHealthy(hostName("host-1"))).isTrue();
        assertThat(result.isHostHealthy(hostName("host-3"))).isFalse();
        assertThat(result.isHostHealthy(hostName("host-4"))).isFalse();
    }

    @Test
    void testHostsDecommissioned() throws ApiException {
        underTest = spy(underTest);
        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        mockRoles(
                new ApiRole().name("resourcemanager").type(RESOURCEMANAGER).hostRef(new ApiHostRef().hostname("host-1")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(RESOURCE_MANAGER_FILE_DESCRIPTOR).summary(ApiHealthSummary.GOOD)),
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-2")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.GOOD))
        );
        ApiHost host1 = new ApiHost().hostname("host-1")
                .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD));

        ApiHost host3 = new ApiHost().hostname("host-3")
                .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD));

        mockHosts(
                host1,
                new ApiHost().hostname("host-2")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD)),
                host3
        );
        host1.setCommissionState(ApiCommissionState.DECOMMISSIONED);
        host3.setCommissionState(ApiCommissionState.DECOMMISSIONED);

        DetailedHostStatuses result = underTest.getDetailedHostStatuses(Optional.of(RUNTIME));

        assertThat(result.isHostDecommissioned(hostName("host-1"))).isTrue();
        assertThat(result.isHostDecommissioned(hostName("host-3"))).isTrue();
        assertThat(result.isHostDecommissioned(hostName("host-2"))).isFalse();
    }

    @Test
    void testHostsInMaintenanceMode() throws ApiException {

        underTest = spy(underTest);
        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        mockRoles(
                new ApiRole().name("resourcemanager").type(RESOURCEMANAGER).hostRef(new ApiHostRef().hostname("host-1")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(RESOURCE_MANAGER_FILE_DESCRIPTOR).summary(ApiHealthSummary.GOOD)),
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-2")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.GOOD))
        );
        mockHosts(
                new ApiHost().hostname("host-1")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD))
                        .maintenanceMode(Boolean.TRUE),
                new ApiHost().hostname("host-2")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD))
                        .maintenanceMode(Boolean.FALSE),
                new ApiHost().hostname("host-3")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD))
                        .maintenanceMode(null),
                new ApiHost().hostname("host-4")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD))
        );

        DetailedHostStatuses result = underTest.getDetailedHostStatuses(Optional.of(RUNTIME));

        assertThat(result.isHostInMaintenanceMode(hostName("host-1"))).isTrue();
        assertThat(result.isHostInMaintenanceMode(hostName("host-2"))).isFalse();
        assertThat(result.isHostInMaintenanceMode(hostName("host-3"))).isFalse();
        assertThat(result.isHostInMaintenanceMode(hostName("host-4"))).isFalse();
    }

    @Test
    void testServicesNotRunningOnHosts() throws ApiException {

        underTest = spy(underTest);
        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        mockRoles(
                new ApiRole().name("resourcemanager").type(RESOURCEMANAGER).hostRef(new ApiHostRef().hostname("host-1")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(RESOURCE_MANAGER_FILE_DESCRIPTOR).summary(ApiHealthSummary.GOOD)),
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-2")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.GOOD))
        );
        mockHosts(
                new ApiHost().hostname("host-1")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD))
                        .addRoleRefsItem(new ApiRoleRef().roleName("role-1").serviceName("service-1").healthSummary(ApiHealthSummary.GOOD)
                                .roleStatus(ApiRoleState.STOPPED))
                        .addRoleRefsItem(new ApiRoleRef().roleName("role-2").serviceName("service-2").healthSummary(ApiHealthSummary.GOOD)),
                new ApiHost().hostname("host-2")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD))
                        .addRoleRefsItem(new ApiRoleRef().roleName("role-1").serviceName("service-1").healthSummary(ApiHealthSummary.GOOD)
                                .roleStatus(ApiRoleState.STOPPING)),
                new ApiHost().hostname("host-3")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD))
        );

        DetailedHostStatuses result = underTest.getDetailedHostStatuses(Optional.of(RUNTIME));

        assertThat(result.areServicesNotRunning(hostName("host-1"))).isTrue();
        assertThat(result.areServicesNotRunning(hostName("host-2"))).isTrue();
        assertThat(result.areServicesNotRunning(hostName("host-3"))).isFalse();
    }

    @Test
    void testServicesInIrrecoverableHealthCondition() throws ApiException {
        underTest = spy(underTest);
        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        mockRoles(
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-2")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_SCM_HEALTH).summary(ApiHealthSummary.BAD))
        );

        mockHosts(
                new ApiHost().hostname("host-2")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD))
        );

        DetailedHostStatuses result = underTest.getDetailedHostStatuses(Optional.of(RUNTIME));

        assertThat(result.areServicesUnhealthy(hostName("host-2"))).isTrue();
    }

    @Test
    void testServicesInIrrecoverableHealthConditionWithHealthyRole() throws ApiException {
        underTest = spy(underTest);
        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        mockRoles(
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-2")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_HEALTH_CHECKER).summary(ApiHealthSummary.BAD)),
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-2")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.GOOD))
        );

        mockHosts(
                new ApiHost().hostname("host-2")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD))
        );

        DetailedHostStatuses result = underTest.getDetailedHostStatuses(Optional.of(RUNTIME));

        assertThat(result.areServicesUnhealthy(hostName("host-2"))).isTrue();
    }

    @Test
    void testServicesInIrrecoverableHealthConditionHealthy() throws ApiException {
        underTest = spy(underTest);
        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        mockRoles(
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-2")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_HEALTH_CHECKER).summary(ApiHealthSummary.GOOD)),
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-2")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.BAD))
        );

        mockHosts(
                new ApiHost().hostname("host-2")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.GOOD))
        );

        DetailedHostStatuses result = underTest.getDetailedHostStatuses(Optional.of(RUNTIME));

        assertThat(result.areServicesUnhealthy(hostName("host-2"))).isFalse();
    }

    @Test
    void testCertAndNMCheckConcerning() throws ApiException {
        underTest = spy(underTest);
        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        mockRoles(
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-2")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_HOST_HEALTH).summary(ApiHealthSummary.CONCERNING))
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_HEALTH_CHECKER).summary(ApiHealthSummary.GOOD))
        );

        mockHosts(
                new ApiHost().hostname("host-2")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.CONCERNING))
        );

        DetailedHostStatuses result = underTest.getDetailedHostStatuses(Optional.of(RUNTIME));

        assertThat(result.areServicesUnhealthy(hostName("host-2"))).isFalse();
    }

    @Test
    void testCertConcerningAndNMBadHealthCheck() throws ApiException {
        underTest = spy(underTest);
        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        mockRoles(
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-2")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_HOST_HEALTH).summary(ApiHealthSummary.BAD))
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_HEALTH_CHECKER).summary(ApiHealthSummary.GOOD))
        );

        mockHosts(
                new ApiHost().hostname("host-2")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.CONCERNING))
        );

        DetailedHostStatuses result = underTest.getDetailedHostStatuses(Optional.of(RUNTIME));

        assertThat(result.areServicesUnhealthy(hostName("host-2"))).isTrue();
    }

    @Test
    void testCertBadAndNMConcerningHealthCheck() throws ApiException {
        underTest = spy(underTest);
        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        mockRoles(
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-2")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_HOST_HEALTH).summary(ApiHealthSummary.CONCERNING))
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_HEALTH_CHECKER).summary(ApiHealthSummary.GOOD))
        );

        mockHosts(
                new ApiHost().hostname("host-2")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.BAD))
        );

        DetailedHostStatuses result = underTest.getDetailedHostStatuses(Optional.of(RUNTIME));

        assertThat(result.areServicesUnhealthy(hostName("host-2"))).isTrue();
    }

    @Test
    void testCertBadAndNMBadHealthCheck() throws ApiException {
        underTest = spy(underTest);
        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        mockRoles(
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-2")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_HOST_HEALTH).summary(ApiHealthSummary.BAD))
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_HEALTH_CHECKER).summary(ApiHealthSummary.GOOD))
        );

        mockHosts(
                new ApiHost().hostname("host-2")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.BAD))
        );

        DetailedHostStatuses result = underTest.getDetailedHostStatuses(Optional.of(RUNTIME));

        assertThat(result.areServicesUnhealthy(hostName("host-2"))).isTrue();
    }

    @Test
    void testCertAndNMHCConcerningOtherBadHealthCheck() throws ApiException {
        underTest = spy(underTest);
        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        mockRoles(
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("host-2")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_HOST_HEALTH).summary(ApiHealthSummary.CONCERNING))
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_HEALTH_CHECKER).summary(ApiHealthSummary.BAD))
        );

        mockHosts(
                new ApiHost().hostname("host-2")
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_SCM_HEALTH).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(HOST_AGENT_CERTIFICATE_EXPIRY).summary(ApiHealthSummary.CONCERNING))
        );

        DetailedHostStatuses result = underTest.getDetailedHostStatuses(Optional.of(RUNTIME));

        assertThat(result.areServicesUnhealthy(hostName("host-2"))).isTrue();
    }

    @Test
    void testCollectDisconnectedNodeManagers() throws ApiException {
        underTest = spy(underTest);

        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        mockRoles(
                new ApiRole().name("resourcemanager").type(RESOURCEMANAGER).hostRef(new ApiHostRef().hostname("master0")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(RESOURCE_MANAGER_FILE_DESCRIPTOR).summary(ApiHealthSummary.GOOD)),
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("compute0")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.GOOD)),
                new ApiRole().name("nodemanager-compute1").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("compute1")).healthSummary(ApiHealthSummary.BAD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.BAD)),
                new ApiRole().name("nodemanager-compute2").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("compuTe2")).healthSummary(ApiHealthSummary.BAD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(NODEMANAGER_LOG_DIRECTORIES_FREE_SPACE).summary(ApiHealthSummary.BAD)),
                new ApiRole().name("nodemanager-compute3").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("CoMpUtE3")).healthSummary(ApiHealthSummary.BAD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.BAD)),
                new ApiRole().name("nodemanager-compute4").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("compute4")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(NODEMANAGER_LOG_DIRECTORIES_FREE_SPACE).summary(ApiHealthSummary.GOOD))
        );

        Set<String> result = underTest.getDisconnectedNodeManagers();

        assertThat(result).hasSize(2).hasSameElementsAs(Set.of("compute1", "compute3"));
    }

    @Test
    void testCollectDisconnectedNodeManagersWithNullHealthChecks() throws ApiException {
        underTest = spy(underTest);

        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        mockRoles(
                new ApiRole().name("resourcemanager").type(RESOURCEMANAGER).hostRef(new ApiHostRef().hostname("master0")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(RESOURCE_MANAGER_FILE_DESCRIPTOR).summary(ApiHealthSummary.GOOD)),
                new ApiRole().name("nodemanager-compute0").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("compute0")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.GOOD)),
                new ApiRole().name("nodemanager-compute1").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("compute1")).healthSummary(ApiHealthSummary.BAD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.BAD)),
                new ApiRole().name("nodemanager-compute2").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("compuTe2")).healthSummary(ApiHealthSummary.BAD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(NODEMANAGER_LOG_DIRECTORIES_FREE_SPACE).summary(ApiHealthSummary.BAD)),
                new ApiRole().name("nodemanager-compute3").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("CoMpUtE3")).healthSummary(ApiHealthSummary.BAD)
                        .healthChecks(null),
                new ApiRole().name("nodemanager-compute4").type(NODEMANAGER).hostRef(new ApiHostRef().hostname("compute4")).healthSummary(ApiHealthSummary.GOOD)
                        .addHealthChecksItem(new ApiHealthCheck().name(NODE_MANAGER_CONNECTIVITY).summary(ApiHealthSummary.GOOD))
                        .addHealthChecksItem(new ApiHealthCheck().name(NODEMANAGER_LOG_DIRECTORIES_FREE_SPACE).summary(ApiHealthSummary.GOOD))
        );

        Set<String> result = underTest.getDisconnectedNodeManagers();

        assertThat(result).hasSize(1).hasSameElementsAs(Set.of("compute1"));
    }

    @Test
    void getFailedRolesShouldReturnBadRolesIgnoringGoodAndMaintenanceModeRoles() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.readServices(STACK_NAME, DataView.SUMMARY.name()))
                .thenReturn(new ApiServiceList().items(Collections.singletonList(new ApiService().name("hdfs"))));

        ApiRole badRole = new ApiRole().name("hdfs-NAMENODE-1").type("NAMENODE").hostRef(new ApiHostRef().hostname("host1"))
                .healthSummary(ApiHealthSummary.BAD)
                .addHealthChecksItem(new ApiHealthCheck().name("NAME_NODE_HA_HEALTH").summary(ApiHealthSummary.BAD).explanation("down"))
                .addHealthChecksItem(new ApiHealthCheck().name("NAME_NODE_WEB").summary(ApiHealthSummary.GOOD));
        ApiRole goodRole = new ApiRole().name("hdfs-DATANODE-1").type("DATANODE").hostRef(new ApiHostRef().hostname("host2"))
                .healthSummary(ApiHealthSummary.GOOD);
        ApiRole maintenanceRole = new ApiRole().name("hdfs-NAMENODE-2").type("NAMENODE").hostRef(new ApiHostRef().hostname("host3"))
                .healthSummary(ApiHealthSummary.BAD).maintenanceMode(Boolean.TRUE)
                .addHealthChecksItem(new ApiHealthCheck().name("NAME_NODE_HA_HEALTH").summary(ApiHealthSummary.BAD));
        when(rolesResourceApi.readRoles(STACK_NAME, "hdfs", null, FULL_WITH_HEALTH_CHECK_EXPLANATION))
                .thenReturn(new ApiRoleList().items(Arrays.asList(badRole, goodRole, maintenanceRole)));

        List<FailedClusterRole> result = underTest.getFailedRoles();

        assertThat(result).hasSize(1);
        FailedClusterRole failedRole = result.get(0);
        assertThat(failedRole.serviceName()).isEqualTo("hdfs");
        assertThat(failedRole.roleName()).isEqualTo("hdfs-NAMENODE-1");
        assertThat(failedRole.hostName()).isEqualTo("host1");
        assertThat(failedRole.reason()).isEqualTo("NAME_NODE_HA_HEALTH: down");
    }

    @Test
    void getFailedRolesShouldReturnEmptyWhenEverythingHealthy() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.readServices(STACK_NAME, DataView.SUMMARY.name()))
                .thenReturn(new ApiServiceList().items(Collections.singletonList(new ApiService().name("hdfs"))));
        when(rolesResourceApi.readRoles(STACK_NAME, "hdfs", null, FULL_WITH_HEALTH_CHECK_EXPLANATION))
                .thenReturn(new ApiRoleList().items(Collections.singletonList(
                        new ApiRole().name("hdfs-DATANODE-1").type("DATANODE").hostRef(new ApiHostRef().hostname("host2"))
                                .healthSummary(ApiHealthSummary.GOOD))));

        assertThat(underTest.getFailedRoles()).isEmpty();
    }

    @Test
    void getFailedRolesShouldCapReasonLength() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.readServices(STACK_NAME, DataView.SUMMARY.name()))
                .thenReturn(new ApiServiceList().items(Collections.singletonList(new ApiService().name("hdfs"))));
        ApiRole badRole = new ApiRole().name("hdfs-NAMENODE-1").type("NAMENODE").hostRef(new ApiHostRef().hostname("host1"))
                .healthSummary(ApiHealthSummary.BAD)
                .addHealthChecksItem(new ApiHealthCheck().name("CHECK").summary(ApiHealthSummary.BAD).explanation("y".repeat(500)));
        when(rolesResourceApi.readRoles(STACK_NAME, "hdfs", null, FULL_WITH_HEALTH_CHECK_EXPLANATION))
                .thenReturn(new ApiRoleList().items(Collections.singletonList(badRole)));

        List<FailedClusterRole> result = underTest.getFailedRoles();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).reason()).hasSize(200).endsWith("...");
    }

    @Test
    void getFailedRolesShouldSkipServicesThatCannotHaveFailedRoles() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        ApiService healthyService = new ApiService().name("zookeeper").healthSummary(ApiHealthSummary.GOOD).serviceState(ApiServiceState.STARTED);
        ApiService suspectService = new ApiService().name("hdfs").healthSummary(ApiHealthSummary.BAD).serviceState(ApiServiceState.STARTED);
        when(servicesResourceApi.readServices(STACK_NAME, DataView.SUMMARY.name()))
                .thenReturn(new ApiServiceList().items(Arrays.asList(healthyService, suspectService)));
        ApiRole badRole = new ApiRole().name("hdfs-NAMENODE-1").type("NAMENODE").hostRef(new ApiHostRef().hostname("host1"))
                .healthSummary(ApiHealthSummary.BAD)
                .addHealthChecksItem(new ApiHealthCheck().name("NAME_NODE_HA_HEALTH").summary(ApiHealthSummary.BAD).explanation("down"));
        when(rolesResourceApi.readRoles(STACK_NAME, "hdfs", null, FULL_WITH_HEALTH_CHECK_EXPLANATION))
                .thenReturn(new ApiRoleList().items(Collections.singletonList(badRole)));

        List<FailedClusterRole> result = underTest.getFailedRoles();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).roleName()).isEqualTo("hdfs-NAMENODE-1");
        verify(rolesResourceApi, never()).readRoles(STACK_NAME, "zookeeper", null, FULL_WITH_HEALTH_CHECK_EXPLANATION);
    }

    @Test
    void getFailedRolesShouldStopScanningWhenTimeBudgetExhausted() throws ApiException {
        ClouderaManagerClusterHealthService spied = spy(underTest);
        ReflectionTestUtils.setField(spied, "failureDiscoveryTimeoutSeconds", 10L);
        doReturn(0L, 0L, TimeUnit.SECONDS.toNanos(20)).when(spied).nanoTime();
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        ApiService first = new ApiService().name("hdfs").healthSummary(ApiHealthSummary.BAD).serviceState(ApiServiceState.STARTED);
        ApiService second = new ApiService().name("yarn").healthSummary(ApiHealthSummary.BAD).serviceState(ApiServiceState.STARTED);
        when(servicesResourceApi.readServices(STACK_NAME, DataView.SUMMARY.name()))
                .thenReturn(new ApiServiceList().items(Arrays.asList(first, second)));
        ApiRole badRole = new ApiRole().name("hdfs-NAMENODE-1").type("NAMENODE").hostRef(new ApiHostRef().hostname("host1"))
                .healthSummary(ApiHealthSummary.BAD)
                .addHealthChecksItem(new ApiHealthCheck().name("NAME_NODE_HA_HEALTH").summary(ApiHealthSummary.BAD).explanation("down"));
        when(rolesResourceApi.readRoles(STACK_NAME, "hdfs", null, FULL_WITH_HEALTH_CHECK_EXPLANATION))
                .thenReturn(new ApiRoleList().items(Collections.singletonList(badRole)));

        List<FailedClusterRole> result = spied.getFailedRoles();

        assertThat(result).hasSize(1);
        verify(rolesResourceApi).readRoles(STACK_NAME, "hdfs", null, FULL_WITH_HEALTH_CHECK_EXPLANATION);
        verify(rolesResourceApi, never()).readRoles(STACK_NAME, "yarn", null, FULL_WITH_HEALTH_CHECK_EXPLANATION);
    }

    @Test
    void getFailedRolesShouldDetectRoleStoppedWhileServiceStarted() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.readServices(STACK_NAME, DataView.SUMMARY.name()))
                .thenReturn(new ApiServiceList().items(Collections.singletonList(
                        new ApiService().name("hdfs").healthSummary(ApiHealthSummary.CONCERNING).serviceState(ApiServiceState.STARTED))));
        ApiRole stoppedRole = new ApiRole().name("hdfs-NAMENODE-1").type("NAMENODE").hostRef(new ApiHostRef().hostname("host1"))
                .healthSummary(ApiHealthSummary.GOOD).roleState(ApiRoleState.STOPPED);
        when(rolesResourceApi.readRoles(STACK_NAME, "hdfs", null, FULL_WITH_HEALTH_CHECK_EXPLANATION))
                .thenReturn(new ApiRoleList().items(Collections.singletonList(stoppedRole)));

        List<FailedClusterRole> result = underTest.getFailedRoles();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).reason()).isEqualTo("role is STOPPED while service is STARTED");
    }

    @Test
    void getFailedRolesShouldNotDetectDecommissionedStoppedRoleWhileServiceStarted() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.readServices(STACK_NAME, DataView.SUMMARY.name()))
                .thenReturn(new ApiServiceList().items(Collections.singletonList(
                        new ApiService().name("hdfs").healthSummary(ApiHealthSummary.CONCERNING).serviceState(ApiServiceState.STARTED))));
        ApiRole decommissionedRole = new ApiRole().name("hdfs-DATANODE-1").type("DATANODE").hostRef(new ApiHostRef().hostname("host1"))
                .healthSummary(ApiHealthSummary.GOOD).roleState(ApiRoleState.STOPPED).commissionState(ApiCommissionState.DECOMMISSIONED);
        when(rolesResourceApi.readRoles(STACK_NAME, "hdfs", null, FULL_WITH_HEALTH_CHECK_EXPLANATION))
                .thenReturn(new ApiRoleList().items(Collections.singletonList(decommissionedRole)));

        assertThat(underTest.getFailedRoles()).isEmpty();
    }

    @Test
    void getFailedRolesShouldNotDetectOfflinedStoppedRoleWhileServiceStarted() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.readServices(STACK_NAME, DataView.SUMMARY.name()))
                .thenReturn(new ApiServiceList().items(Collections.singletonList(
                        new ApiService().name("hdfs").healthSummary(ApiHealthSummary.CONCERNING).serviceState(ApiServiceState.STARTED))));
        ApiRole offlinedRole = new ApiRole().name("hdfs-DATANODE-1").type("DATANODE").hostRef(new ApiHostRef().hostname("host1"))
                .healthSummary(ApiHealthSummary.GOOD).roleState(ApiRoleState.STOPPED).commissionState(ApiCommissionState.OFFLINED);
        when(rolesResourceApi.readRoles(STACK_NAME, "hdfs", null, FULL_WITH_HEALTH_CHECK_EXPLANATION))
                .thenReturn(new ApiRoleList().items(Collections.singletonList(offlinedRole)));

        assertThat(underTest.getFailedRoles()).isEmpty();
    }

    @Test
    void getFailedRolesShouldDetectStoppedRoleWhileServiceStartedWhenCommissionStateNull() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.readServices(STACK_NAME, DataView.SUMMARY.name()))
                .thenReturn(new ApiServiceList().items(Collections.singletonList(
                        new ApiService().name("hdfs").healthSummary(ApiHealthSummary.CONCERNING).serviceState(ApiServiceState.STARTED))));
        ApiRole stoppedRole = new ApiRole().name("hdfs-NAMENODE-1").type("NAMENODE").hostRef(new ApiHostRef().hostname("host1"))
                .healthSummary(ApiHealthSummary.GOOD).roleState(ApiRoleState.STOPPED);
        when(rolesResourceApi.readRoles(STACK_NAME, "hdfs", null, FULL_WITH_HEALTH_CHECK_EXPLANATION))
                .thenReturn(new ApiRoleList().items(Collections.singletonList(stoppedRole)));

        List<FailedClusterRole> result = underTest.getFailedRoles();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).reason()).isEqualTo("role is STOPPED while service is STARTED");
    }

    @Test
    void getFailedRolesShouldNotDetectStoppedRoleWhenServiceIsStopped() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.readServices(STACK_NAME, DataView.SUMMARY.name()))
                .thenReturn(new ApiServiceList().items(Collections.singletonList(
                        new ApiService().name("hdfs").healthSummary(ApiHealthSummary.CONCERNING).serviceState(ApiServiceState.STOPPED))));
        ApiRole stoppedRole = new ApiRole().name("hdfs-NAMENODE-1").type("NAMENODE").hostRef(new ApiHostRef().hostname("host1"))
                .healthSummary(ApiHealthSummary.GOOD).roleState(ApiRoleState.STOPPED);
        when(rolesResourceApi.readRoles(STACK_NAME, "hdfs", null, FULL_WITH_HEALTH_CHECK_EXPLANATION))
                .thenReturn(new ApiRoleList().items(Collections.singletonList(stoppedRole)));

        assertThat(underTest.getFailedRoles()).isEmpty();
    }

    @Test
    void getFailedRolesShouldDetectRoleWithBadEntityStatus() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.readServices(STACK_NAME, DataView.SUMMARY.name()))
                .thenReturn(new ApiServiceList().items(Collections.singletonList(
                        new ApiService().name("hdfs").healthSummary(ApiHealthSummary.CONCERNING).serviceState(ApiServiceState.STARTED))));
        ApiRole downRole = new ApiRole().name("hdfs-NAMENODE-1").type("NAMENODE").hostRef(new ApiHostRef().hostname("host1"))
                .healthSummary(ApiHealthSummary.GOOD).entityStatus(ApiEntityStatus.DOWN);
        when(rolesResourceApi.readRoles(STACK_NAME, "hdfs", null, FULL_WITH_HEALTH_CHECK_EXPLANATION))
                .thenReturn(new ApiRoleList().items(Collections.singletonList(downRole)));

        List<FailedClusterRole> result = underTest.getFailedRoles();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).reason()).isEqualTo("role entity status is DOWN");
    }

    @Test
    void getRoleStderrExtractsShouldDelegateToFetcherAndKeyByServiceAndRole() {
        List<FailedClusterRole> roles = List.of(new FailedClusterRole("hdfs", "hdfs-NAMENODE-1", "host1", "reason"));
        Map<RoleLogTarget, String> fetched = new LinkedHashMap<>();
        fetched.put(new RoleLogTarget(STACK_NAME, "hdfs", "hdfs-NAMENODE-1"), "boom");
        when(clouderaManagerRoleLogFetcher.fetchExtracts(eq(apiClient), any())).thenReturn(fetched);

        Map<String, String> result = underTest.getRoleStderrExtracts(roles);

        assertThat(result).containsExactly(Map.entry("hdfs/hdfs-NAMENODE-1", "boom"));
        ArgumentCaptor<List<RoleLogTarget>> captor = ArgumentCaptor.forClass(List.class);
        verify(clouderaManagerRoleLogFetcher).fetchExtracts(eq(apiClient), captor.capture());
        assertThat(captor.getValue()).containsExactly(new RoleLogTarget(STACK_NAME, "hdfs", "hdfs-NAMENODE-1"));
    }

    @Test
    void getRoleStderrExtractsShouldReturnEmptyForEmptyInput() {
        assertThat(underTest.getRoleStderrExtracts(Collections.emptyList())).isEmpty();
        verifyNoInteractions(clouderaManagerRoleLogFetcher);
    }

    @Test
    void getRoleStderrExtractsShouldKeySameRoleNameInDifferentServicesSeparately() {
        List<FailedClusterRole> roles = List.of(
                new FailedClusterRole("svc-a", "WEBCAT", "host1", "reason-a"),
                new FailedClusterRole("svc-b", "WEBCAT", "host2", "reason-b"));
        Map<RoleLogTarget, String> fetched = new LinkedHashMap<>();
        fetched.put(new RoleLogTarget(STACK_NAME, "svc-a", "WEBCAT"), "boom-a");
        fetched.put(new RoleLogTarget(STACK_NAME, "svc-b", "WEBCAT"), "boom-b");
        when(clouderaManagerRoleLogFetcher.fetchExtracts(eq(apiClient), any())).thenReturn(fetched);

        Map<String, String> result = underTest.getRoleStderrExtracts(roles);

        assertThat(result).containsExactly(Map.entry("svc-a/WEBCAT", "boom-a"), Map.entry("svc-b/WEBCAT", "boom-b"));
    }

    @Test
    void getFailedRolesShouldReturnEmptyWhenScannedServiceHasNullRoleItems() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.readServices(STACK_NAME, DataView.SUMMARY.name()))
                .thenReturn(new ApiServiceList().items(Collections.singletonList(
                        new ApiService().name("hdfs").healthSummary(ApiHealthSummary.BAD).serviceState(ApiServiceState.STARTED))));
        when(rolesResourceApi.readRoles(STACK_NAME, "hdfs", null, FULL_WITH_HEALTH_CHECK_EXPLANATION))
                .thenReturn(new ApiRoleList().items(null));

        assertThat(underTest.getFailedRoles()).isEmpty();
    }

    @Test
    void getFailedRolesShouldReturnEmptyWhenCmReturnsNoServices() throws ApiException {
        when(clouderaManagerApiFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
        when(servicesResourceApi.readServices(STACK_NAME, DataView.SUMMARY.name()))
                .thenReturn(new ApiServiceList().items(null));

        assertThat(underTest.getFailedRoles()).isEmpty();
        verify(rolesResourceApi, never()).readRoles(eq(STACK_NAME), anyString(), any(), eq(FULL_WITH_HEALTH_CHECK_EXPLANATION));
    }

    @Test
    void testReadHostsFailureKeepsTheCmMessage() throws ApiException {
        ApiException cmError = new ApiException("Bad Request", 400, null, "{\"message\":\"Invalid view: full_with_health_check_explanation\"}");
        when(hostsResourceApi.readHosts(null, null, FULL_WITH_HEALTH_CHECK_EXPLANATION)).thenThrow(cmError);

        RuntimeException exception = assertThrows(RuntimeException.class, () -> underTest.getDetailedHostStatuses(Optional.empty()));

        assertThat(exception).hasMessage("Invalid view: full_with_health_check_explanation").hasCause(cmError);
    }

    @Test
    void testReadRolesFailureKeepsTheCmMessage() throws ApiException {
        underTest = spy(underTest);
        doReturn("yarn").when(underTest).extractYarnServiceNameFromBlueprint(any(StackDtoDelegate.class));
        ApiException cmError = new ApiException("Bad Request", 400, null, "{\"message\":\"Service 'yarn' not found\"}");
        when(rolesResourceApi.readRoles(eq(STACK_NAME), eq("yarn"), any(), eq(FULL_WITH_HEALTH_CHECK_EXPLANATION))).thenThrow(cmError);

        RuntimeException exception = assertThrows(RuntimeException.class, () -> underTest.getDisconnectedNodeManagers());

        assertThat(exception).hasMessage("Service 'yarn' not found").hasCause(cmError);
    }

    private void mockHosts(ApiHost... apiHosts) throws ApiException {
        Arrays.stream(apiHosts).forEach(apihost -> {
            apihost.setHealthSummary(ApiHealthSummary.GOOD);
            apihost.setCommissionState(ApiCommissionState.COMMISSIONED);
        });
        ApiHostList apiHostList = new ApiHostList().items(Arrays.asList(apiHosts));
        when(hostsResourceApi.readHosts(null, null, FULL_WITH_HEALTH_CHECK_EXPLANATION)).thenReturn(apiHostList);
    }

    private void mockRoles(ApiRole... roles) throws ApiException {
        Stream.of(roles).forEach(role -> {
            role.setCommissionState(ApiCommissionState.COMMISSIONED);
            role.setHealthSummary(ApiHealthSummary.GOOD);
        });
        ApiRoleList roleList = new ApiRoleList().items(Arrays.asList(roles));
        doReturn(roleList).when(rolesResourceApi).readRoles(eq(STACK_NAME), anyString(), any(), eq(FULL_WITH_HEALTH_CHECK_EXPLANATION));
    }
}