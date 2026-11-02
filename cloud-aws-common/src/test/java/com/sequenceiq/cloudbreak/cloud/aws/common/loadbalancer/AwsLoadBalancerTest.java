package com.sequenceiq.cloudbreak.cloud.aws.common.loadbalancer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.cloud.model.HealthProbeParameters;
import com.sequenceiq.cloudbreak.cloud.model.NetworkProtocol;

import software.amazon.awssdk.services.elasticloadbalancingv2.model.ProtocolEnum;

class AwsLoadBalancerTest {

    @Test
    void testHealthProbeThatAllowsPathUpdateAllowsHealthCheckPathUpdate() {
        AwsLoadBalancer underTest = new AwsLoadBalancer(AwsLoadBalancerScheme.INTERNAL);

        AwsListener listener = underTest.getOrCreateListener(53, ProtocolEnum.TCP_UDP,
                new HealthProbeParameters("/lb-health-check?scope=dns", 5080, NetworkProtocol.HTTPS, 10, 2, "port-5080-dns-probe", true));

        assertThat(listener.getTargetGroup().getHealthCheckPath()).isEqualTo("/lb-health-check?scope=dns");
        assertThat(listener.getTargetGroup().isHealthCheckPathUpdateAllowed()).isTrue();
    }

    @Test
    void testNamedHealthProbeAloneDoesNotAllowHealthCheckPathUpdate() {
        AwsLoadBalancer underTest = new AwsLoadBalancer(AwsLoadBalancerScheme.INTERNAL);

        AwsListener listener = underTest.getOrCreateListener(53, ProtocolEnum.TCP_UDP,
                new HealthProbeParameters("/lb-health-check?scope=dns", 5080, NetworkProtocol.HTTPS, 10, 2, "port-5080-dns-probe", false));

        assertThat(listener.getTargetGroup().isHealthCheckPathUpdateAllowed()).isFalse();
    }

    @Test
    void testUnnamedHealthProbeKeepsTheExistingHealthCheck() {
        AwsLoadBalancer underTest = new AwsLoadBalancer(AwsLoadBalancerScheme.INTERNAL);

        AwsListener listener = underTest.getOrCreateListener(443, ProtocolEnum.TCP,
                new HealthProbeParameters("/health", 8443, NetworkProtocol.HTTPS, 10, 2));

        assertThat(listener.getTargetGroup().isHealthCheckPathUpdateAllowed()).isFalse();
    }
}
