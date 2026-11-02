package com.sequenceiq.cloudbreak.cloud.azure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.cloud.azure.loadbalancer.AzureLoadBalancer;
import com.sequenceiq.cloudbreak.cloud.azure.loadbalancer.AzureLoadBalancerProbe;
import com.sequenceiq.cloudbreak.cloud.azure.loadbalancer.AzureLoadBalancingRule;
import com.sequenceiq.cloudbreak.cloud.model.CloudInstance;
import com.sequenceiq.cloudbreak.cloud.model.CloudLoadBalancer;
import com.sequenceiq.cloudbreak.cloud.model.CloudStack;
import com.sequenceiq.cloudbreak.cloud.model.Group;
import com.sequenceiq.cloudbreak.cloud.model.HealthProbeParameters;
import com.sequenceiq.cloudbreak.cloud.model.NetworkProtocol;
import com.sequenceiq.cloudbreak.cloud.model.TargetGroupPortPair;
import com.sequenceiq.common.api.type.InstanceGroupType;
import com.sequenceiq.common.api.type.LoadBalancerSku;
import com.sequenceiq.common.api.type.LoadBalancerType;

class AzureLoadBalancerModelBuilderTest {
    public static final String STACK_NAME = "stack-name";

    public static final String INSTANCE_GROUP_NAME = "bderriso-linz-sdx-gateway";

    public static final String INSTANCE_NAME = "bderriso-linz-sdx-g0";

    public static final String LOAD_BALANCERS_KEY = "loadBalancers";

    public static final String LOAD_BALANCER_STACK_NAME = "LoadBalancerstack-namePRIVATE";

    public static final String LOAD_BALANCER_MAPPING_KEY = "loadBalancerMapping";

    private static final String GATEWAY_PRIVATE_LB_NEEDED_KEY = "gatewayPrivateLbNeeded";

    private static final boolean LOADBALANCER_TARGET_STICKY_SESSION = false;

    private AzureLoadBalancerModelBuilder underTest;

    @Test
    void testGetModel() {
        CloudStack mockCloudStack = mock(CloudStack.class);
        Group targetGroup = Group.builder()
                .withName(INSTANCE_GROUP_NAME)
                .withType(InstanceGroupType.GATEWAY)
                .withInstances(List.of(new CloudInstance(INSTANCE_NAME, null, null, "subnet-1", "az1")))
                .build();
        CloudLoadBalancer cloudLoadBalancer = new CloudLoadBalancer(LoadBalancerType.PRIVATE);
        cloudLoadBalancer.addPortToTargetGroupMapping(new TargetGroupPortPair(443, 443), Set.of(targetGroup));
        when(mockCloudStack.getLoadBalancers()).thenReturn(List.of(cloudLoadBalancer));

        underTest = new AzureLoadBalancerModelBuilder(mockCloudStack, STACK_NAME);

        Map<String, Object> result = underTest.buildModel();

        assertThat(result).containsKey(GATEWAY_PRIVATE_LB_NEEDED_KEY).matches(r -> Boolean.FALSE.equals(r.get(GATEWAY_PRIVATE_LB_NEEDED_KEY)));
        assertTrue(result.containsKey(LOAD_BALANCERS_KEY));
        assertTrue(result.get(LOAD_BALANCERS_KEY) instanceof List);
        List<AzureLoadBalancer> loadBalancers = (List<AzureLoadBalancer>) result.get(LOAD_BALANCERS_KEY);
        assertEquals(1, loadBalancers.size());
        AzureLoadBalancer lb = loadBalancers.get(0);
        assertEquals(LOAD_BALANCER_STACK_NAME, lb.getName());
        assertEquals(LoadBalancerType.PRIVATE, lb.getType());

        assertTrue(result.containsKey(LOAD_BALANCER_MAPPING_KEY));
        assertTrue(result.get(LOAD_BALANCER_MAPPING_KEY) instanceof Map);
        Map<String, List<AzureLoadBalancer>> mapping = (Map<String, List<AzureLoadBalancer>>) result.get(LOAD_BALANCER_MAPPING_KEY);
        List<AzureLoadBalancer> mappingList = mapping.get(INSTANCE_GROUP_NAME);
        assertEquals(1, mappingList.size());
        assertEquals(LOAD_BALANCER_STACK_NAME, mappingList.get(0).getName());
    }

    @Test
    void testGetModelWithDefaultSku() {
        CloudStack mockCloudStack = mock(CloudStack.class);
        CloudLoadBalancer cloudLoadBalancer = createCloudLoadBalancer();
        when(mockCloudStack.getLoadBalancers()).thenReturn(List.of(cloudLoadBalancer));

        underTest = new AzureLoadBalancerModelBuilder(mockCloudStack, STACK_NAME);

        Map<String, Object> result = underTest.buildModel();

        assertThat(result).containsKey(GATEWAY_PRIVATE_LB_NEEDED_KEY).matches(r -> Boolean.FALSE.equals(r.get(GATEWAY_PRIVATE_LB_NEEDED_KEY)));
        assertTrue(result.containsKey(LOAD_BALANCERS_KEY));
        assertTrue(result.get(LOAD_BALANCERS_KEY) instanceof List);
        List<AzureLoadBalancer> loadBalancers = (List<AzureLoadBalancer>) result.get(LOAD_BALANCERS_KEY);
        assertEquals(1, loadBalancers.size());
        AzureLoadBalancer lb = loadBalancers.get(0);
        assertEquals(LoadBalancerSku.getDefault(), lb.getSku());
    }

    @Test
    void testGetModelWithBasicSku() {
        CloudStack mockCloudStack = mock(CloudStack.class);
        CloudLoadBalancer cloudLoadBalancer = createCloudLoadBalancer(LoadBalancerSku.BASIC);
        when(mockCloudStack.getLoadBalancers()).thenReturn(List.of(cloudLoadBalancer));

        underTest = new AzureLoadBalancerModelBuilder(mockCloudStack, STACK_NAME);

        Map<String, Object> result = underTest.buildModel();

        assertThat(result).containsKey(GATEWAY_PRIVATE_LB_NEEDED_KEY).matches(r -> Boolean.FALSE.equals(r.get(GATEWAY_PRIVATE_LB_NEEDED_KEY)));
        assertTrue(result.containsKey(LOAD_BALANCERS_KEY));
        assertTrue(result.get(LOAD_BALANCERS_KEY) instanceof List);
        List<AzureLoadBalancer> loadBalancers = (List<AzureLoadBalancer>) result.get(LOAD_BALANCERS_KEY);
        assertEquals(1, loadBalancers.size());
        AzureLoadBalancer lb = loadBalancers.get(0);
        assertEquals(LoadBalancerSku.BASIC, lb.getSku());
    }

    @Test
    void testGetModelWithStandardSku() {
        CloudStack mockCloudStack = mock(CloudStack.class);
        CloudLoadBalancer cloudLoadBalancer = createCloudLoadBalancer(LoadBalancerSku.STANDARD);
        when(mockCloudStack.getLoadBalancers()).thenReturn(List.of(cloudLoadBalancer));

        underTest = new AzureLoadBalancerModelBuilder(mockCloudStack, STACK_NAME);

        Map<String, Object> result = underTest.buildModel();

        assertThat(result).containsKey(GATEWAY_PRIVATE_LB_NEEDED_KEY).matches(r -> Boolean.FALSE.equals(r.get(GATEWAY_PRIVATE_LB_NEEDED_KEY)));
        assertTrue(result.containsKey(LOAD_BALANCERS_KEY));
        assertTrue(result.get(LOAD_BALANCERS_KEY) instanceof List);
        List<AzureLoadBalancer> loadBalancers = (List<AzureLoadBalancer>) result.get(LOAD_BALANCERS_KEY);
        assertEquals(1, loadBalancers.size());
        AzureLoadBalancer lb = loadBalancers.get(0);
        assertEquals(LoadBalancerSku.STANDARD, lb.getSku());
    }

    @Test
    void testGetModelWithOutboundLoadBalancer() {
        CloudStack mockCloudStack = mock(CloudStack.class);
        CloudLoadBalancer privateLoadBalancer = createCloudLoadBalancer(LoadBalancerSku.STANDARD);
        CloudLoadBalancer outboundLoadBalancer = createOutboundCloudLoadBalancer();
        when(mockCloudStack.getLoadBalancers()).thenReturn(List.of(privateLoadBalancer, outboundLoadBalancer));

        underTest = new AzureLoadBalancerModelBuilder(mockCloudStack, STACK_NAME);

        Map<String, Object> result = underTest.buildModel();

        assertThat(result).containsKey(GATEWAY_PRIVATE_LB_NEEDED_KEY).matches(r -> Boolean.FALSE.equals(r.get(GATEWAY_PRIVATE_LB_NEEDED_KEY)));
        assertTrue(result.containsKey(LOAD_BALANCERS_KEY));
        assertTrue(result.get(LOAD_BALANCERS_KEY) instanceof List);
        List<AzureLoadBalancer> loadBalancers = (List<AzureLoadBalancer>) result.get(LOAD_BALANCERS_KEY);
        assertEquals(2, loadBalancers.size());
        assertTrue(loadBalancers.stream().allMatch(lb -> LoadBalancerSku.STANDARD.equals(lb.getSku())));
        assertTrue(loadBalancers.stream().anyMatch(lb -> LoadBalancerType.PRIVATE.equals(lb.getType())));
        assertTrue(loadBalancers.stream().anyMatch(lb -> LoadBalancerType.OUTBOUND.equals(lb.getType())));
    }

    @Test
    void gatewayLoadBalancerIsRemoved() {
        CloudStack mockCloudStack = mock(CloudStack.class);
        CloudLoadBalancer privateLoadBalancer = createCloudLoadBalancer(LoadBalancerSku.STANDARD, LoadBalancerType.PRIVATE);
        CloudLoadBalancer gatewayLoadBalancer = createCloudLoadBalancer(LoadBalancerSku.STANDARD, LoadBalancerType.GATEWAY_PRIVATE);
        when(mockCloudStack.getLoadBalancers()).thenReturn(List.of(privateLoadBalancer, gatewayLoadBalancer));

        underTest = new AzureLoadBalancerModelBuilder(mockCloudStack, STACK_NAME);
        Map<String, Object> result = underTest.buildModel();
        assertThat(result).containsKey(GATEWAY_PRIVATE_LB_NEEDED_KEY).matches(r -> Boolean.TRUE.equals(r.get(GATEWAY_PRIVATE_LB_NEEDED_KEY)));
        List<AzureLoadBalancer> loadBalancers = (List<AzureLoadBalancer>) result.get(LOAD_BALANCERS_KEY);
        assertThat(loadBalancers).hasSize(1).matches(lb -> lb.get(0).getType() == LoadBalancerType.PRIVATE);
    }

    @Test
    void testNamedHealthProbesGiveOneProbePerTargetGroup() {
        AzureLoadBalancer lb = buildFreeIpaLikeLoadBalancer(
                new HealthProbeParameters("/lb-health-check?scope=dns", 5080, NetworkProtocol.HTTPS, 10, 2, "port-5080-dns-probe", true),
                new HealthProbeParameters("/lb-health-check?scope=kdc", 5080, NetworkProtocol.HTTPS, 10, 2, "port-5080-kdc-probe", true),
                new HealthProbeParameters("/lb-health-check?scope=ldap", 5080, NetworkProtocol.HTTPS, 10, 2, "port-5080-ldap-probe", true));

        assertThat(lb.getProbes()).extracting(AzureLoadBalancerProbe::getName, AzureLoadBalancerProbe::getPath).containsExactlyInAnyOrder(
                tuple("port-5080-dns-probe", "/lb-health-check?scope=dns"),
                tuple("port-5080-kdc-probe", "/lb-health-check?scope=kdc"),
                tuple("port-5080-ldap-probe", "/lb-health-check?scope=ldap"));
        assertThat(lb.getRules()).extracting(AzureLoadBalancingRule::getName, rule -> rule.getProbe().getName()).containsExactlyInAnyOrder(
                tuple("port-53TCP-rule", "port-5080-dns-probe"),
                tuple("port-53UDP-rule", "port-5080-dns-probe"),
                tuple("port-88TCP-rule", "port-5080-kdc-probe"),
                tuple("port-88UDP-rule", "port-5080-kdc-probe"),
                tuple("port-636TCP-rule", "port-5080-ldap-probe"));
    }

    @Test
    void testUnnamedHealthProbesKeepOneSharedProbe() {
        HealthProbeParameters shared = new HealthProbeParameters("/lb-health-check", 5080, NetworkProtocol.HTTPS, 10, 2);

        AzureLoadBalancer lb = buildFreeIpaLikeLoadBalancer(shared, shared, shared);

        assertThat(lb.getProbes()).extracting(AzureLoadBalancerProbe::getName).containsExactly("port-5080-probe");
        assertThat(lb.getRules()).extracting(rule -> rule.getProbe().getName()).containsOnly("port-5080-probe");
    }

    private AzureLoadBalancer buildFreeIpaLikeLoadBalancer(HealthProbeParameters dns, HealthProbeParameters kdc, HealthProbeParameters ldap) {
        CloudStack mockCloudStack = mock(CloudStack.class);
        Group group = Group.builder()
                .withName(INSTANCE_GROUP_NAME)
                .withType(InstanceGroupType.GATEWAY)
                .withInstances(List.of(new CloudInstance(INSTANCE_NAME, null, null, "subnet-1", "az1")))
                .build();
        CloudLoadBalancer cloudLoadBalancer = new CloudLoadBalancer(LoadBalancerType.PRIVATE, LoadBalancerSku.STANDARD, false);
        cloudLoadBalancer.addPortToTargetGroupMapping(new TargetGroupPortPair(53, NetworkProtocol.TCP_UDP, dns), Set.of(group));
        cloudLoadBalancer.addPortToTargetGroupMapping(new TargetGroupPortPair(88, NetworkProtocol.TCP_UDP, kdc), Set.of(group));
        cloudLoadBalancer.addPortToTargetGroupMapping(new TargetGroupPortPair(636, NetworkProtocol.TCP, ldap), Set.of(group));
        when(mockCloudStack.getLoadBalancers()).thenReturn(List.of(cloudLoadBalancer));

        Map<String, Object> result = new AzureLoadBalancerModelBuilder(mockCloudStack, STACK_NAME).buildModel();

        return ((List<AzureLoadBalancer>) result.get(LOAD_BALANCERS_KEY)).getFirst();
    }

    private CloudLoadBalancer createCloudLoadBalancer() {
        return createCloudLoadBalancer(null);
    }

    private CloudLoadBalancer createOutboundCloudLoadBalancer() {
        return createCloudLoadBalancer(LoadBalancerSku.STANDARD, LoadBalancerType.OUTBOUND);
    }

    private CloudLoadBalancer createCloudLoadBalancer(LoadBalancerSku sku) {
        return createCloudLoadBalancer(sku, LoadBalancerType.PRIVATE);
    }

    private CloudLoadBalancer createCloudLoadBalancer(LoadBalancerSku sku, LoadBalancerType type) {
        Group targetGroup = Group.builder()
                .withName(INSTANCE_GROUP_NAME)
                .withType(InstanceGroupType.GATEWAY)
                .withInstances(List.of(new CloudInstance(INSTANCE_NAME, null, null, "subnet-1", "az1")))
                .build();
        CloudLoadBalancer cloudLoadBalancer = new CloudLoadBalancer(type, sku, LOADBALANCER_TARGET_STICKY_SESSION);
        cloudLoadBalancer.addPortToTargetGroupMapping(new TargetGroupPortPair(443, 443), Set.of(targetGroup));
        return cloudLoadBalancer;
    }
}
