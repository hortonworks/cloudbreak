package com.sequenceiq.it.cloudbreak.preflight;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import com.google.api.services.compute.model.Quota;
import com.sequenceiq.cloudbreak.common.mappable.CloudPlatform;
import com.sequenceiq.it.cloudbreak.cloud.v4.gcp.GcpProperties;

@ExtendWith(MockitoExtension.class)
class GcpComputeQuotaCheckTest {

    @Mock
    private CloudProviderEndpointResolver endpointResolver;

    @InjectMocks
    private GcpComputeQuotaCheck underTest;

    private MockEnvironment environment;

    @BeforeEach
    void setUp() {
        environment = new MockEnvironment();
        ReflectionTestUtils.setField(underTest, "environment", environment);
        ReflectionTestUtils.setField(underTest, "minQuotaHeadroom", 10);
        ReflectionTestUtils.setField(underTest, "minCpuQuotaHeadroom", 64);
    }

    @Test
    void testCheckSkippedWhenNotGcp() {
        when(endpointResolver.activeCloudPlatform()).thenReturn(CloudPlatform.AWS);

        PreflightCheckResult result = underTest.check();

        assertThat(result.isSkipped()).isTrue();
    }

    @Test
    void testFindQuotaReturnsMatchingMetric() {
        Quota backendServices = createQuota("REGIONAL_INTERNAL_LB_BACKEND_SERVICES", 150, 140);
        Quota other = createQuota("CPUS", 1000, 10);

        Optional<Quota> found = GcpComputeQuotaCheck.findQuota(List.of(other, backendServices), "REGIONAL_INTERNAL_LB_BACKEND_SERVICES");

        assertThat(found).isPresent();
        assertThat(found.get().getMetric()).isEqualTo("REGIONAL_INTERNAL_LB_BACKEND_SERVICES");
    }

    @Test
    void testFindQuotaReturnsEmptyWhenMetricAbsent() {
        Quota other = createQuota("CPUS", 1000, 10);

        Optional<Quota> found = GcpComputeQuotaCheck.findQuota(List.of(other), "REGIONAL_INTERNAL_LB_BACKEND_SERVICES");

        assertThat(found).isEmpty();
    }

    @Test
    void testFindQuotaReturnsEmptyWhenListNull() {
        Optional<Quota> found = GcpComputeQuotaCheck.findQuota(null, "REGIONAL_INTERNAL_LB_BACKEND_SERVICES");

        assertThat(found).isEmpty();
    }

    @Test
    void testIsHeadroomBelowThresholdFlagsLowHeadroom() {
        assertThat(GcpComputeQuotaCheck.isHeadroomBelowThreshold(status("REGIONAL_INTERNAL_LB_BACKEND_SERVICES", 150, 145), 10)).isTrue();
    }

    @Test
    void testIsHeadroomBelowThresholdPassesWithEnoughHeadroom() {
        assertThat(GcpComputeQuotaCheck.isHeadroomBelowThreshold(status("REGIONAL_INTERNAL_LB_BACKEND_SERVICES", 150, 50), 10)).isFalse();
    }

    @Test
    void testCollectConfiguredInstanceTypesSkipsBlanksAndNullDatalakeMap() {
        GcpProperties properties = new GcpProperties();
        properties.getInstance().getTypes().setDefault("e2-highmem-8");
        properties.getInstance().setHyperDiskInstanceType("n4-highmem-8");
        properties.getFreeipa().setInstanceType("");

        assertThat(GcpComputeQuotaCheck.collectConfiguredInstanceTypes(properties)).containsExactly("e2-highmem-8", "n4-highmem-8");
    }

    @Test
    void testCollectConfiguredInstanceTypesIncludesDatalakeFreeipaAndStorageOptimized() {
        GcpProperties properties = new GcpProperties();
        properties.getInstance().getTypes().setDefault("e2-highmem-8");
        properties.getInstance().getTypes().setDatalake(new HashMap<>(Map.of("idbroker", "n4-standard-2", "custom", "c3d-highcpu-8")));
        properties.getFreeipa().setInstanceType("n4-standard-2");
        properties.getStorageOptimizedInstance().setType("c3d-highmem-8");

        assertThat(GcpComputeQuotaCheck.collectConfiguredInstanceTypes(properties))
                .containsExactly("c3d-highcpu-8", "c3d-highmem-8", "e2-highmem-8", "n4-standard-2");
    }

    @Test
    void testCpuQuotaMetricsMapsSharedAndDedicatedFamilies() {
        Set<String> types = Set.of("e2-highmem-8", "n1-standard-16", "n4-standard-2", "n4-highmem-8", "c3d-standard-8", "c3-highmem-8");

        assertThat(GcpComputeQuotaCheck.cpuQuotaMetrics(types)).containsExactly("C3D_CPUS", "C3_CPUS", "CPUS", "N4_CPUS");
    }

    @Test
    void testToQuotaStatusesMapsMetricsAndHandlesNull() {
        Map<String, QuotaStatus> statuses = GcpComputeQuotaCheck.toQuotaStatuses(List.of(createQuota("CPUS", 1000, 10)));

        assertThat(statuses).containsOnlyKeys("CPUS");
        assertThat(statuses.get("CPUS").headroom()).isEqualTo(990);
        assertThat(GcpComputeQuotaCheck.toQuotaStatuses(null)).isEmpty();
    }

    @Test
    void testEvaluateQuotasReportsMetricWithoutQuotaAsNotVerified() {
        Map<String, QuotaStatus> quotas = quotas(status("REGIONAL_INTERNAL_LB_BACKEND_SERVICES", 150, 50), status("CPUS", 1000, 0));

        PreflightCheckResult result = underTest.evaluateQuotas("us-west1", quotas, Set.of("CPUS", "N4_CPUS"));

        assertThat(result.isPassed()).isTrue();
        assertThat(result.getMessage())
                .contains("checked: CPUS, REGIONAL_INTERNAL_LB_BACKEND_SERVICES)")
                .contains("NOT verified, quota could not be determined: N4_CPUS");
    }

    @Test
    void testEvaluateQuotasChecksPerVmFamilyMetricWhenQuotaIsResolved() {
        Map<String, QuotaStatus> quotas = quotas(status("REGIONAL_INTERNAL_LB_BACKEND_SERVICES", 150, 50), status("C3D_CPUS", 500, 0));

        PreflightCheckResult result = underTest.evaluateQuotas("us-west1", quotas, Set.of("C3D_CPUS"));

        assertThat(result.isPassed()).isTrue();
        assertThat(result.getMessage()).contains("checked: C3D_CPUS,").doesNotContain("NOT verified");
    }

    @Test
    void testEvaluateQuotasFailsWhenMetricHasLowHeadroom() {
        Map<String, QuotaStatus> quotas = quotas(status("REGIONAL_INTERNAL_LB_BACKEND_SERVICES", 150, 50), status("N2D_CPUS", 8, 0));

        PreflightCheckResult result = underTest.evaluateQuotas("us-west1", quotas, Set.of("N2D_CPUS", "N4_CPUS"));

        assertThat(result.isPassed()).isFalse();
        assertThat(result.getMessage()).contains("headroom below 64 for N2D_CPUS");
    }

    @Test
    void testEvaluateQuotasUsesPerMetricThresholdInsteadOfDefault() {
        environment.setProperty(GcpComputeQuotaCheck.CPU_HEADROOM_PER_METRIC_PROPERTY_PREFIX + "CPUS", "320");
        Map<String, QuotaStatus> quotas = quotas(
                status("REGIONAL_INTERNAL_LB_BACKEND_SERVICES", 150, 50), status("CPUS", 1000, 800), status("C3_CPUS", 500, 400));

        PreflightCheckResult result = underTest.evaluateQuotas("us-west1", quotas, Set.of("CPUS", "C3_CPUS"));

        assertThat(result.isPassed()).isFalse();
        assertThat(result.getMessage()).contains("headroom below 320 for CPUS").doesNotContain("C3_CPUS");
    }

    @Test
    void testEvaluateQuotasReportsLoadBalancerMetricMissingAsNotVerified() {
        PreflightCheckResult result = underTest.evaluateQuotas("us-west1", quotas(status("CPUS", 1000, 0)), Set.of("CPUS"));

        assertThat(result.isPassed()).isTrue();
        assertThat(result.getMessage()).contains("NOT verified, quota could not be determined: REGIONAL_INTERNAL_LB_BACKEND_SERVICES");
    }

    @Test
    void testApplicationYmlDefinesPerMetricHeadroomForUsedFamilies() throws IOException {
        MockEnvironment ymlEnvironment = new MockEnvironment();
        new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml")).forEach(ymlEnvironment.getPropertySources()::addLast);

        for (String metric : List.of("CPUS", "C3_CPUS", "C3D_CPUS", "N4_CPUS")) {
            assertThat(ymlEnvironment.getProperty(GcpComputeQuotaCheck.CPU_HEADROOM_PER_METRIC_PROPERTY_PREFIX + metric, Integer.class))
                    .as(metric).isPositive();
        }
    }

    private QuotaStatus status(String metric, double limit, double usage) {
        return new QuotaStatus(metric, limit, usage);
    }

    private Map<String, QuotaStatus> quotas(QuotaStatus... statuses) {
        Map<String, QuotaStatus> result = new HashMap<>();
        for (QuotaStatus status : statuses) {
            result.put(status.metric(), status);
        }
        return result;
    }

    private Quota createQuota(String metric, double limit, double usage) {
        return new Quota().setMetric(metric).setLimit(limit).setUsage(usage);
    }
}
