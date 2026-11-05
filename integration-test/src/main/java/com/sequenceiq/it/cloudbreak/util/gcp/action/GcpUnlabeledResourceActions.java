package com.sequenceiq.it.cloudbreak.util.gcp.action;

import static com.sequenceiq.common.api.type.ResourceType.GCP_BACKEND_SERVICE;
import static com.sequenceiq.common.api.type.ResourceType.GCP_FIREWALL_IN;
import static com.sequenceiq.common.api.type.ResourceType.GCP_FIREWALL_INTERNAL;
import static com.sequenceiq.common.api.type.ResourceType.GCP_HEALTHCHECK_FIREWALL;
import static com.sequenceiq.common.api.type.ResourceType.GCP_HEALTH_CHECK;
import static com.sequenceiq.common.api.type.ResourceType.GCP_INSTANCE_GROUP;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.google.api.services.compute.Compute;
import com.google.api.services.compute.Compute.InstanceGroups.AggregatedList;
import com.google.api.services.compute.model.InstanceGroup;
import com.google.api.services.compute.model.InstanceGroupAggregatedList;
import com.google.api.services.compute.model.InstanceGroupsScopedList;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.resource.ResourceV4Response;
import com.sequenceiq.common.api.type.ResourceType;
import com.sequenceiq.it.cloudbreak.cloud.v4.gcp.GcpProperties;
import com.sequenceiq.it.cloudbreak.util.gcp.client.GcpClient;

/**
 * Maps the resources recorded by Cloudbreak, which have no labels (firewalls, unmanaged instance groups, health checks and backend services),
 * to Cloud Asset Inventory full resource names, so they can be checked together with the labelled resources.
 * The recorded resources have no zone, so the zone of an instance group is looked up by its name on the provider side.
 */
@Component
public class GcpUnlabeledResourceActions extends GcpClient {

    private static final Logger LOGGER = LoggerFactory.getLogger(GcpUnlabeledResourceActions.class);

    private static final String COMPUTE_FULL_NAME_PREFIX = "//compute.googleapis.com/projects/";

    private static final String ZONES_SCOPE_PREFIX = "zones/";

    private static final Set<ResourceType> GLOBAL_FIREWALL_TYPES = Set.of(GCP_FIREWALL_IN, GCP_FIREWALL_INTERNAL, GCP_HEALTHCHECK_FIREWALL);

    private static final Map<ResourceType, String> REGIONAL_COLLECTIONS = Map.of(
            GCP_HEALTH_CHECK, "healthChecks",
            GCP_BACKEND_SERVICE, "backendServices");

    @Inject
    private GcpProperties gcpProperties;

    /**
     * @param recordedResources the resources recorded by Cloudbreak, of any type
     * @return the Cloud Asset Inventory full names of the recorded resources which have no labels; the instance groups which are not found
     * on the provider side are left out
     */
    public Set<String> getFullResourceNames(List<ResourceV4Response> recordedResources) {
        return getFullResourceNames(recordedResources, buildCompute(), getProjectId(), gcpProperties.getRegion());
    }

    Set<String> getFullResourceNames(List<ResourceV4Response> recordedResources, Compute compute, String projectId, String region) {
        Set<String> fullNames = new HashSet<>();
        Set<String> instanceGroupNames = getNamesOfType(recordedResources, GCP_INSTANCE_GROUP);
        if (!instanceGroupNames.isEmpty()) {
            Map<String, String> zonesByInstanceGroupName = getZonesByInstanceGroupName(compute, projectId, instanceGroupNames);
            instanceGroupNames.forEach(name -> {
                String zone = zonesByInstanceGroupName.get(name);
                if (zone == null) {
                    LOGGER.warn("RESOURCE LEAK CHECK: The recorded GCP instance group {} is not found in project {}, skipping it.", name, projectId);
                } else {
                    fullNames.add(String.format("%s%s/zones/%s/instanceGroups/%s", COMPUTE_FULL_NAME_PREFIX, projectId, zone, name));
                }
            });
        }
        GLOBAL_FIREWALL_TYPES.forEach(type -> getNamesOfType(recordedResources, type)
                .forEach(name -> fullNames.add(String.format("%s%s/global/firewalls/%s", COMPUTE_FULL_NAME_PREFIX, projectId, name))));
        REGIONAL_COLLECTIONS.forEach((type, collection) -> getNamesOfType(recordedResources, type)
                .forEach(name -> fullNames.add(String.format("%s%s/regions/%s/%s/%s", COMPUTE_FULL_NAME_PREFIX, projectId, region, collection, name))));
        LOGGER.info("RESOURCE LEAK CHECK: Mapped the recorded unlabeled GCP resources to {} full names: {}", fullNames.size(), fullNames);
        return fullNames;
    }

    private Set<String> getNamesOfType(List<ResourceV4Response> recordedResources, ResourceType type) {
        return recordedResources.stream()
                .filter(resource -> type == resource.getResourceType())
                .map(ResourceV4Response::getResourceName)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    /**
     * @throws IllegalStateException if the instance groups cannot be listed, so it is worth retrying
     */
    private Map<String, String> getZonesByInstanceGroupName(Compute compute, String projectId, Set<String> instanceGroupNames) {
        Map<String, String> zonesByName = new HashMap<>();
        try {
            AggregatedList request = compute.instanceGroups().aggregatedList(projectId)
                    .setFilter(instanceGroupNames.stream()
                            .map(name -> String.format("(name = \"%s\")", name))
                            .collect(Collectors.joining(" OR ")));
            String pageToken = null;
            do {
                InstanceGroupAggregatedList response = request.setPageToken(pageToken).execute();
                if (response.getItems() != null) {
                    response.getItems().forEach((scope, scopedList) -> collectZones(scope, scopedList, instanceGroupNames, zonesByName));
                }
                pageToken = response.getNextPageToken();
            } while (StringUtils.isNotEmpty(pageToken));
        } catch (IOException e) {
            throw new IllegalStateException(String.format("Cannot list the GCP instance groups %s in project %s", instanceGroupNames, projectId), e);
        }
        return zonesByName;
    }

    private void collectZones(String scope, InstanceGroupsScopedList scopedList, Set<String> instanceGroupNames, Map<String, String> zonesByName) {
        if (scope.startsWith(ZONES_SCOPE_PREFIX) && scopedList != null && scopedList.getInstanceGroups() != null) {
            scopedList.getInstanceGroups().stream()
                    .map(InstanceGroup::getName)
                    .filter(instanceGroupNames::contains)
                    .forEach(name -> zonesByName.put(name, scope.substring(ZONES_SCOPE_PREFIX.length())));
        }
    }
}
