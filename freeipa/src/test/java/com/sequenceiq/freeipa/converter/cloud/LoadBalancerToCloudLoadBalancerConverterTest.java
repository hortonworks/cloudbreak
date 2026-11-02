package com.sequenceiq.freeipa.converter.cloud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.cloud.model.CloudLoadBalancer;
import com.sequenceiq.cloudbreak.cloud.model.Group;
import com.sequenceiq.cloudbreak.cloud.model.HealthProbeParameters;
import com.sequenceiq.cloudbreak.cloud.model.NetworkProtocol;
import com.sequenceiq.cloudbreak.cloud.model.TargetGroupPortPair;
import com.sequenceiq.freeipa.entity.LoadBalancer;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.entity.TargetGroup;
import com.sequenceiq.freeipa.service.loadbalancer.FreeIpaLoadBalancerService;
import com.sequenceiq.freeipa.service.loadbalancer.LoadBalancerHealthCheckScopes;
import com.sequenceiq.freeipa.util.HealthCheckAvailabilityChecker;

@ExtendWith(MockitoExtension.class)
class LoadBalancerToCloudLoadBalancerConverterTest {

    private static final long STACK_ID = 1L;

    private static final int HEALTH_CHECK_PORT = 1234;

    private static final String HEALTH_CHECK_PATH = "/check";

    private static final String HEALTH_CHECK_PROTOCOL = "HTTPS";

    private static final int HEALTH_CHECK_INTERVAL = 10;

    private static final int HEALTH_CHECK_THRESHOLD = 2;

    private static final int TRAFFIC_PORT = 5678;

    private static final String AWS_NATIVE = "AWS_NATIVE";

    private static final String GCP = "GCP";

    @InjectMocks
    private LoadBalancerToCloudLoadBalancerConverter underTest;

    @Mock
    private FreeIpaLoadBalancerService freeIpaLoadBalancerService;

    @Mock
    private HealthCheckAvailabilityChecker healthCheckAvailabilityChecker;

    @Mock
    private Stack stack;

    @Spy
    private LoadBalancerHealthCheckScopes healthCheckScopes = new LoadBalancerHealthCheckScopes();

    @BeforeEach
    public void before() {
        ReflectionTestUtils.setField(underTest, "healthCheckPath", HEALTH_CHECK_PATH);
        ReflectionTestUtils.setField(underTest, "healthCheckPort", HEALTH_CHECK_PORT);
        ReflectionTestUtils.setField(underTest, "healthCheckProtocol", HEALTH_CHECK_PROTOCOL);
        ReflectionTestUtils.setField(underTest, "healthCheckInterval", HEALTH_CHECK_INTERVAL);
        ReflectionTestUtils.setField(underTest, "healthCheckProbeDownThreshold", HEALTH_CHECK_THRESHOLD);
        healthCheckScopes.setScopes(Map.of("53", "dns", "88", "kdc", "636", "ldap"));
        healthCheckScopes.setScopedVariants(Set.of(AWS_NATIVE, "AZURE"));
        lenient().when(stack.getId()).thenReturn(STACK_ID);
        lenient().when(stack.getPlatformvariant()).thenReturn(AWS_NATIVE);
        lenient().when(healthCheckAvailabilityChecker.isScopedHealthCheckSupported(stack)).thenReturn(true);
    }

    @Test
    void testConvertLoadBalancerShouldReturnsCloudLoadBalancerIfLoadBalancerIsPresentForTheStack() {
        Set<Group> groups = Set.of(mock(Group.class));
        LoadBalancer loadBalancer = createLoadBalancer(TRAFFIC_PORT);
        when(freeIpaLoadBalancerService.findByStackId(STACK_ID)).thenReturn(Optional.of(loadBalancer));

        List<CloudLoadBalancer> actual = underTest.convertLoadBalancer(stack, groups);

        CloudLoadBalancer cloudLoadBalancer = actual.getFirst();
        assertTrue(cloudLoadBalancer.getPortToTargetGroupMapping().entrySet().stream()
                .anyMatch(
                        entry -> entry.getKey().getHealthCheckPort().equals(HEALTH_CHECK_PORT) &&
                                entry.getKey().getTrafficPort().equals(TRAFFIC_PORT) &&
                                entry.getKey().getHealthProbeParameters().getPath().equals(HEALTH_CHECK_PATH) &&
                                entry.getKey().getTrafficProtocol().equals(NetworkProtocol.TCP) &&
                                entry.getKey().getHealthProbeParameters().getProtocol().equals(NetworkProtocol.HTTPS) &&
                                entry.getValue().equals(groups)));
    }

    @Test
    void testConvertLoadBalancerShouldReturnsEmptyListIfLoadBalancerIsNotPresentForTheStack() {
        Set<Group> groups = Set.of(mock(Group.class));
        when(freeIpaLoadBalancerService.findByStackId(STACK_ID)).thenReturn(Optional.empty());

        List<CloudLoadBalancer> actual = underTest.convertLoadBalancer(stack, groups);

        assertTrue(actual.isEmpty());
    }

    @Test
    void testScopedVariantWithSupportingHealthAgentGetsOneHealthCheckPathAndNamePerTargetGroup() {
        when(freeIpaLoadBalancerService.findByStackId(STACK_ID)).thenReturn(Optional.of(createLoadBalancer(53, 88, 636)));

        Map<Integer, HealthProbeParameters> probes = probesByTrafficPort(underTest.convertLoadBalancer(stack, Set.of()));

        assertThat(probes).containsOnly(
                Map.entry(53, scopedProbe("dns")),
                Map.entry(88, scopedProbe("kdc")),
                Map.entry(636, scopedProbe("ldap")));
    }

    @Test
    void testScopedVariantWithHealthAgentWithoutScopeSupportKeepsTheSharedHealthCheck() {
        when(healthCheckAvailabilityChecker.isScopedHealthCheckSupported(stack)).thenReturn(false);
        when(freeIpaLoadBalancerService.findByStackId(STACK_ID)).thenReturn(Optional.of(createLoadBalancer(53, 88, 636)));

        Map<Integer, HealthProbeParameters> probes = probesByTrafficPort(underTest.convertLoadBalancer(stack, Set.of()));

        assertThat(probes).hasSize(3);
        assertThat(probes.values()).containsOnly(sharedProbe());
        assertThat(probes.values()).extracting(HealthProbeParameters::getName).containsOnlyNulls();
        assertThat(probes.values()).extracting(HealthProbeParameters::isHealthCheckPathUpdateAllowed).containsOnly(false);
    }

    @Test
    void testVariantWithoutScopesKeepsOneSharedHealthCheckAndDoesNotLookAtTheImage() {
        when(stack.getPlatformvariant()).thenReturn(GCP);
        when(freeIpaLoadBalancerService.findByStackId(STACK_ID)).thenReturn(Optional.of(createLoadBalancer(53, 88, 636)));

        Map<Integer, HealthProbeParameters> probes = probesByTrafficPort(underTest.convertLoadBalancer(stack, Set.of()));

        assertThat(probes.values()).containsOnly(sharedProbe());
        assertThat(probes).hasSize(3);
        verify(healthCheckAvailabilityChecker, never()).isScopedHealthCheckSupported(stack);
    }

    @Test
    void testEmptyScopedVariantsKeepsOneSharedHealthCheckEverywhere() {
        healthCheckScopes.setScopedVariants(Set.of());
        when(freeIpaLoadBalancerService.findByStackId(STACK_ID)).thenReturn(Optional.of(createLoadBalancer(53, 88, 636)));

        Map<Integer, HealthProbeParameters> probes = probesByTrafficPort(underTest.convertLoadBalancer(stack, Set.of()));

        assertThat(probes.values()).containsOnly(sharedProbe());
    }

    @Test
    void testPortWithoutScopeKeepsSharedHealthCheck() {
        when(freeIpaLoadBalancerService.findByStackId(STACK_ID)).thenReturn(Optional.of(createLoadBalancer(53, TRAFFIC_PORT)));

        Map<Integer, HealthProbeParameters> probes = probesByTrafficPort(underTest.convertLoadBalancer(stack, Set.of()));

        assertThat(probes).containsOnly(Map.entry(53, scopedProbe("dns")), Map.entry(TRAFFIC_PORT, sharedProbe()));
    }

    private Map<Integer, HealthProbeParameters> probesByTrafficPort(List<CloudLoadBalancer> loadBalancers) {
        return loadBalancers.getFirst().getPortToTargetGroupMapping().keySet().stream()
                .collect(Collectors.toMap(TargetGroupPortPair::getTrafficPort, TargetGroupPortPair::getHealthProbeParameters));
    }

    private HealthProbeParameters scopedProbe(String scope) {
        return new HealthProbeParameters(HEALTH_CHECK_PATH + "?scope=" + scope, HEALTH_CHECK_PORT, NetworkProtocol.HTTPS, HEALTH_CHECK_INTERVAL,
                HEALTH_CHECK_THRESHOLD, "port-" + HEALTH_CHECK_PORT + "-" + scope + "-probe", true);
    }

    private HealthProbeParameters sharedProbe() {
        return new HealthProbeParameters(HEALTH_CHECK_PATH, HEALTH_CHECK_PORT, NetworkProtocol.HTTPS, HEALTH_CHECK_INTERVAL, HEALTH_CHECK_THRESHOLD);
    }

    private LoadBalancer createLoadBalancer(int... trafficPorts) {
        Set<TargetGroup> targetGroups = Arrays.stream(trafficPorts).mapToObj(port -> {
            TargetGroup targetGroup = new TargetGroup();
            targetGroup.setTrafficPort(port);
            targetGroup.setProtocol(NetworkProtocol.TCP.name());
            return targetGroup;
        }).collect(Collectors.toSet());
        LoadBalancer loadBalancer = new LoadBalancer();
        loadBalancer.setTargetGroups(targetGroups);
        return loadBalancer;
    }
}
