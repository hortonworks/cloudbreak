package com.sequenceiq.it.cloudbreak.preflight;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.http.GenericUrl;
import com.google.api.client.http.HttpRequestFactory;
import com.google.api.client.http.HttpTransport;
import com.google.api.services.compute.Compute;
import com.google.api.services.compute.ComputeScopes;
import com.google.api.services.compute.model.Instance;
import com.google.api.services.compute.model.InstanceAggregatedList;
import com.google.api.services.compute.model.InstancesScopedList;
import com.google.auth.http.HttpCredentialsAdapter;
import com.sequenceiq.cloudbreak.common.json.JsonUtil;
import com.sequenceiq.it.cloudbreak.util.gcp.client.GcpClient;

// Newer families (N4, C3D, C4, ...) are absent from the compute regions API: limit from Cloud Quotas API, usage summed from instances
@Component
public class GcpVmFamilyQuotaClient extends GcpClient {

    static final String CPUS_METRIC_SUFFIX = "_CPUS";

    private static final Logger LOGGER = LoggerFactory.getLogger(GcpVmFamilyQuotaClient.class);

    private static final String CLOUD_QUOTAS_URL = "https://cloudquotas.googleapis.com/v1/projects/%s/locations/global/services/compute.googleapis.com"
            + "/quotaInfos/CPUS-PER-VM-FAMILY-per-project-region";

    private static final Set<String> QUOTA_COUNTED_INSTANCE_STATUSES = Set.of("PROVISIONING", "STAGING", "RUNNING", "STOPPING", "REPAIRING");

    private static final double UNLIMITED = Double.MAX_VALUE;

    public Map<String, QuotaStatus> getFamilyQuotas(String region, Set<String> families) {
        Map<String, QuotaStatus> result = new HashMap<>();
        if (families.isEmpty()) {
            return result;
        }
        try {
            String projectId = getProjectId();
            JsonNode quotaInfo = fetchQuotaInfo(projectId);
            Map<String, Double> usageByFamily = fetchCpuUsageByFamily(projectId, region, families);
            for (String family : families) {
                findLimit(quotaInfo, region, family).ifPresent(limit -> {
                    String metric = family.toUpperCase(Locale.ROOT) + CPUS_METRIC_SUFFIX;
                    result.put(metric, new QuotaStatus(metric, limit, usageByFamily.getOrDefault(family, 0.0)));
                });
            }
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            LOGGER.warn("Could not determine the per VM family CPU quotas of {} in {}", families, region, e);
        }
        return result;
    }

    static Optional<Double> findLimit(JsonNode quotaInfo, String region, String family) {
        JsonNode dimensionsInfos = quotaInfo.path("dimensionsInfos");
        Optional<Double> regionalLimit = Optional.empty();
        Optional<Double> globalLimit = Optional.empty();
        for (JsonNode dimensionsInfo : dimensionsInfos) {
            JsonNode dimensions = dimensionsInfo.path("dimensions");
            if (!family.equalsIgnoreCase(dimensions.path("vm_family").asText())) {
                continue;
            }
            Optional<Double> value = parseLimit(dimensionsInfo.path("details").path("value").asText());
            if (value.isEmpty()) {
                continue;
            }
            String dimensionRegion = dimensions.path("region").asText();
            if (region.equals(dimensionRegion)) {
                regionalLimit = value;
            } else if (StringUtils.isEmpty(dimensionRegion)) {
                globalLimit = value;
            }
        }
        return regionalLimit.isPresent() ? regionalLimit : globalLimit;
    }

    private static Optional<Double> parseLimit(String value) {
        if (StringUtils.isBlank(value)) {
            return Optional.empty();
        }
        double limit = Double.parseDouble(value);
        return Optional.of(limit < 0 ? UNLIMITED : limit);
    }

    static String machineTypeName(String machineTypeUrl) {
        return StringUtils.substringAfterLast(machineTypeUrl, "/");
    }

    static String machineFamily(String machineTypeName) {
        return StringUtils.substringBefore(machineTypeName, "-").toLowerCase(Locale.ROOT);
    }

    static boolean isCountedAgainstQuota(String instanceStatus) {
        return QUOTA_COUNTED_INSTANCE_STATUSES.contains(instanceStatus);
    }

    private JsonNode fetchQuotaInfo(String projectId) throws IOException, GeneralSecurityException {
        HttpTransport httpTransport = GoogleNetHttpTransport.newTrustedTransport();
        HttpRequestFactory requestFactory = httpTransport.createRequestFactory(
                new HttpCredentialsAdapter(buildCredentialWithScopes(List.of(ComputeScopes.CLOUD_PLATFORM))));
        String body = requestFactory.buildGetRequest(new GenericUrl(String.format(CLOUD_QUOTAS_URL, projectId))).execute().parseAsString();
        return JsonUtil.readTree(body);
    }

    private Map<String, Double> fetchCpuUsageByFamily(String projectId, String region, Set<String> families) throws IOException {
        Compute compute = buildCompute();
        Map<String, Integer> cpusByZoneAndMachineType = new HashMap<>();
        Map<String, Map<String, Integer>> instanceCountByFamilyAndZoneMachineType = new HashMap<>();
        Compute.Instances.AggregatedList request = compute.instances().aggregatedList(projectId);
        InstanceAggregatedList response;
        do {
            response = request.execute();
            if (response.getItems() != null) {
                for (Map.Entry<String, InstancesScopedList> scope : response.getItems().entrySet()) {
                    String zone = StringUtils.substringAfter(scope.getKey(), "zones/");
                    if (!zone.startsWith(region + "-") || scope.getValue().getInstances() == null) {
                        continue;
                    }
                    for (Instance instance : scope.getValue().getInstances()) {
                        String machineTypeName = machineTypeName(instance.getMachineType());
                        String family = machineFamily(machineTypeName);
                        if (families.contains(family) && isCountedAgainstQuota(instance.getStatus())) {
                            instanceCountByFamilyAndZoneMachineType.computeIfAbsent(family, f -> new HashMap<>())
                                    .merge(zone + "/" + machineTypeName, 1, Integer::sum);
                        }
                    }
                }
            }
            request.setPageToken(response.getNextPageToken());
        } while (response.getNextPageToken() != null);
        Map<String, Double> usageByFamily = new HashMap<>();
        for (Map.Entry<String, Map<String, Integer>> familyEntry : instanceCountByFamilyAndZoneMachineType.entrySet()) {
            double usage = 0;
            for (Map.Entry<String, Integer> typeEntry : familyEntry.getValue().entrySet()) {
                String zone = StringUtils.substringBefore(typeEntry.getKey(), "/");
                String machineTypeName = StringUtils.substringAfter(typeEntry.getKey(), "/");
                int cpus = cpusByZoneAndMachineType.computeIfAbsent(typeEntry.getKey(), key -> guestCpus(compute, projectId, zone, machineTypeName));
                usage += (double) cpus * typeEntry.getValue();
            }
            usageByFamily.put(familyEntry.getKey(), usage);
        }
        return usageByFamily;
    }

    private int guestCpus(Compute compute, String projectId, String zone, String machineTypeName) {
        try {
            return compute.machineTypes().get(projectId, zone, machineTypeName).execute().getGuestCpus();
        } catch (IOException e) {
            throw new IllegalStateException("Could not get the vCPU count of " + machineTypeName + " in " + zone, e);
        }
    }
}
