package com.sequenceiq.it.cloudbreak.preflight;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import com.google.api.services.compute.Compute;
import com.google.api.services.compute.model.Quota;
import com.google.api.services.compute.model.Region;
import com.sequenceiq.cloudbreak.common.mappable.CloudPlatform;
import com.sequenceiq.it.cloudbreak.cloud.v4.gcp.GcpProperties;
import com.sequenceiq.it.cloudbreak.util.gcp.client.GcpClient;

@Component
public class GcpComputeQuotaCheck extends GcpClient implements PreflightCheck {

    static final String CPU_HEADROOM_PER_METRIC_PROPERTY_PREFIX = "integrationtest.preflight.gcp.minCpuQuotaHeadroomByMetric.";

    private static final Logger LOGGER = LoggerFactory.getLogger(GcpComputeQuotaCheck.class);

    private static final String REGIONAL_INTERNAL_LB_BACKEND_SERVICES = "REGIONAL_INTERNAL_LB_BACKEND_SERVICES";

    private static final String SHARED_CPU_QUOTA_METRIC = "CPUS";

    private static final Set<String> SHARED_CPU_QUOTA_FAMILIES = Set.of("e2", "n1");

    @Value("${integrationtest.preflight.gcp.minQuotaHeadroom:10}")
    private int minQuotaHeadroom;

    @Value("${integrationtest.preflight.gcp.minCpuQuotaHeadroom:64}")
    private int minCpuQuotaHeadroom;

    @Inject
    private CloudProviderEndpointResolver endpointResolver;

    @Inject
    private GcpProperties gcpProperties;

    @Inject
    private GcpVmFamilyQuotaClient vmFamilyQuotaClient;

    @Inject
    private Environment environment;

    @Override
    public PreflightCheckResult check() {
        if (CloudPlatform.GCP != endpointResolver.activeCloudPlatform()) {
            return PreflightCheckResult.skip(getName(), "not a GCP run");
        }
        String region = gcpProperties.getRegion();
        try {
            Map<String, QuotaStatus> quotas = toQuotaStatuses(fetchRegionQuotas(region));
            Set<String> cpuQuotaMetrics = cpuQuotaMetrics(collectConfiguredInstanceTypes(gcpProperties));
            Set<String> missingFamilies = cpuQuotaMetrics.stream()
                    .filter(metric -> !quotas.containsKey(metric) && metric.endsWith(GcpVmFamilyQuotaClient.CPUS_METRIC_SUFFIX))
                    .map(metric -> StringUtils.removeEnd(metric, GcpVmFamilyQuotaClient.CPUS_METRIC_SUFFIX).toLowerCase(Locale.ROOT))
                    .collect(Collectors.toCollection(TreeSet::new));
            quotas.putAll(vmFamilyQuotaClient.getFamilyQuotas(region, missingFamilies));
            return evaluateQuotas(region, quotas, cpuQuotaMetrics);
        } catch (IOException e) {
            return PreflightCheckResult.fail(getName(), "could not fetch GCP compute quotas for " + region + ": " + e.getMessage());
        }
    }

    PreflightCheckResult evaluateQuotas(String region, Map<String, QuotaStatus> quotas, Set<String> cpuQuotaMetrics) {
        List<String> failures = new ArrayList<>();
        Set<String> checked = new TreeSet<>();
        Set<String> unverified = new TreeSet<>();
        evaluateMetric(region, quotas, REGIONAL_INTERNAL_LB_BACKEND_SERVICES, minQuotaHeadroom, failures, checked, unverified);
        cpuQuotaMetrics.forEach(metric -> evaluateMetric(region, quotas, metric, cpuHeadroomThreshold(metric), failures, checked, unverified));
        if (!unverified.isEmpty()) {
            LOGGER.warn("GCP quota metrics {} could not be found in {}, their headroom could not be verified", unverified, region);
        }
        if (!failures.isEmpty()) {
            return PreflightCheckResult.fail(getName(), String.join("; ", failures));
        }
        String message = "quotas OK in " + region + " (checked: " + String.join(", ", checked) + ")";
        if (!unverified.isEmpty()) {
            message += "; NOT verified, quota could not be determined: " + String.join(", ", unverified);
        }
        return PreflightCheckResult.pass(getName(), message);
    }

    private void evaluateMetric(String region, Map<String, QuotaStatus> quotas, String metric, int minHeadroom, List<String> failures,
            Set<String> checked, Set<String> unverified) {
        QuotaStatus quota = quotas.get(metric);
        if (quota == null) {
            unverified.add(metric);
            return;
        }
        checked.add(metric);
        if (isHeadroomBelowThreshold(quota, minHeadroom)) {
            failures.add(buildFailureMessage(region, quota, minHeadroom));
        }
    }

    private int cpuHeadroomThreshold(String metric) {
        return environment.getProperty(CPU_HEADROOM_PER_METRIC_PROPERTY_PREFIX + metric, Integer.class, minCpuQuotaHeadroom);
    }

    @Override
    public String getName() {
        return "gcp-compute-quota";
    }

    private List<Quota> fetchRegionQuotas(String region) throws IOException {
        Compute compute = buildCompute();
        Region regionInfo = compute.regions().get(getProjectId(), region).execute();
        return regionInfo.getQuotas();
    }

    static Map<String, QuotaStatus> toQuotaStatuses(List<Quota> quotas) {
        Map<String, QuotaStatus> result = new HashMap<>();
        if (quotas != null) {
            quotas.forEach(quota -> result.putIfAbsent(quota.getMetric(), new QuotaStatus(quota.getMetric(), quota.getLimit(), quota.getUsage())));
        }
        return result;
    }

    static Optional<Quota> findQuota(List<Quota> quotas, String metric) {
        if (quotas == null) {
            return Optional.empty();
        }
        return quotas.stream().filter(quota -> metric.equals(quota.getMetric())).findFirst();
    }

    static Set<String> collectConfiguredInstanceTypes(GcpProperties properties) {
        GcpProperties.Instance instance = properties.getInstance();
        Stream<String> datalakeTypes = instance.getTypes().getDatalake() == null
                ? Stream.empty()
                : instance.getTypes().getDatalake().values().stream();
        return Stream.concat(datalakeTypes, Stream.of(
                        instance.getTypes().getDefault(),
                        instance.getHyperDiskInstanceType(),
                        instance.getMixedInstanceType(),
                        properties.getFreeipa().getInstanceType(),
                        properties.getStorageOptimizedInstance().getType()))
                .filter(StringUtils::isNotBlank)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    static Set<String> cpuQuotaMetrics(Set<String> instanceTypes) {
        return instanceTypes.stream()
                .map(type -> StringUtils.substringBefore(type, "-").toLowerCase(Locale.ROOT))
                .map(family -> SHARED_CPU_QUOTA_FAMILIES.contains(family)
                        ? SHARED_CPU_QUOTA_METRIC
                        : family.toUpperCase(Locale.ROOT) + GcpVmFamilyQuotaClient.CPUS_METRIC_SUFFIX)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    static boolean isHeadroomBelowThreshold(QuotaStatus quota, int minHeadroom) {
        return quota.headroom() < minHeadroom;
    }

    private static String buildFailureMessage(String region, QuotaStatus quota, int minHeadroom) {
        return "GCP quota headroom below " + minHeadroom + " for " + quota.metric() + " in " + region
                + " (limit: " + quota.limit() + ", usage: " + quota.usage() + ")";
    }
}
