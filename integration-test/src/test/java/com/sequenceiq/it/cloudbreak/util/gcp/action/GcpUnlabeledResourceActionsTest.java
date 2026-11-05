package com.sequenceiq.it.cloudbreak.util.gcp.action;

import static com.sequenceiq.common.api.type.ResourceType.GCP_BACKEND_SERVICE;
import static com.sequenceiq.common.api.type.ResourceType.GCP_DISK;
import static com.sequenceiq.common.api.type.ResourceType.GCP_FIREWALL_IN;
import static com.sequenceiq.common.api.type.ResourceType.GCP_FIREWALL_INTERNAL;
import static com.sequenceiq.common.api.type.ResourceType.GCP_HEALTHCHECK_FIREWALL;
import static com.sequenceiq.common.api.type.ResourceType.GCP_HEALTH_CHECK;
import static com.sequenceiq.common.api.type.ResourceType.GCP_INSTANCE;
import static com.sequenceiq.common.api.type.ResourceType.GCP_INSTANCE_GROUP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.google.api.client.http.LowLevelHttpRequest;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.client.testing.http.MockHttpTransport;
import com.google.api.client.testing.http.MockLowLevelHttpRequest;
import com.google.api.client.testing.http.MockLowLevelHttpResponse;
import com.google.api.services.compute.Compute;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.resource.ResourceV4Response;
import com.sequenceiq.common.api.type.ResourceType;

class GcpUnlabeledResourceActionsTest {

    private static final String PROJECT = "p";

    private static final String REGION = "us-west2";

    private static final String PREFIX = "//compute.googleapis.com/projects/p/";

    private static final int OK = 200;

    private static final int INTERNAL_SERVER_ERROR = 500;

    private final GcpUnlabeledResourceActions underTest = new GcpUnlabeledResourceActions();

    private final List<String> requestedUrls = new ArrayList<>();

    private final List<MockLowLevelHttpResponse> responses = new ArrayList<>();

    private Compute compute;

    @BeforeEach
    void setUp() {
        MockHttpTransport transport = new MockHttpTransport() {
            @Override
            public LowLevelHttpRequest buildRequest(String method, String url) {
                requestedUrls.add(url);
                if (responses.size() < requestedUrls.size()) {
                    throw new IllegalStateException("Unexpected request to " + url);
                }
                return new MockLowLevelHttpRequest(url).setResponse(responses.get(requestedUrls.size() - 1));
            }
        };
        compute = new Compute.Builder(transport, GsonFactory.getDefaultInstance(), null).build();
    }

    @Test
    void testFirewallsHealthChecksAndBackendServicesAreMappedWithoutAnyRequest() {
        List<ResourceV4Response> resources = List.of(
                resource(GCP_FIREWALL_IN, "fw-in"),
                resource(GCP_FIREWALL_INTERNAL, "fw-internal"),
                resource(GCP_HEALTHCHECK_FIREWALL, "fw-hc"),
                resource(GCP_HEALTH_CHECK, "hc"),
                resource(GCP_BACKEND_SERVICE, "bs"));

        assertThat(underTest.getFullResourceNames(resources, compute, PROJECT, REGION)).containsExactlyInAnyOrder(
                PREFIX + "global/firewalls/fw-in",
                PREFIX + "global/firewalls/fw-internal",
                PREFIX + "global/firewalls/fw-hc",
                PREFIX + "regions/us-west2/healthChecks/hc",
                PREFIX + "regions/us-west2/backendServices/bs");
        assertThat(requestedUrls).isEmpty();
    }

    @Test
    void testInstanceGroupsAreMappedWithTheZoneFoundOnTheProviderSide() {
        respond(OK, "{\"items\":{"
                + "\"zones/us-west2-a\":{\"instanceGroups\":[{\"name\":\"ig-a\"},{\"name\":\"other\"}]},"
                + "\"zones/us-west2-b\":{\"instanceGroups\":[{\"name\":\"ig-b\"}]},"
                + "\"zones/us-west2-c\":{\"warning\":{\"code\":\"NO_RESULTS_ON_PAGE\"}},"
                + "\"regions/us-west2\":{\"instanceGroups\":[{\"name\":\"ig-regional\"}]}}}");
        List<ResourceV4Response> resources = List.of(resource(GCP_INSTANCE_GROUP, "ig-a"), resource(GCP_INSTANCE_GROUP, "ig-b"));

        assertThat(underTest.getFullResourceNames(resources, compute, PROJECT, REGION)).containsExactlyInAnyOrder(
                PREFIX + "zones/us-west2-a/instanceGroups/ig-a",
                PREFIX + "zones/us-west2-b/instanceGroups/ig-b");
        assertThat(requestedUrls).hasSize(1);
        assertThat(requestedUrls.get(0)).contains("/projects/p/aggregated/instanceGroups").contains("filter=");
    }

    @Test
    void testInstanceGroupsAreCollectedFromEveryPage() {
        respond(OK, "{\"nextPageToken\":\"page2\",\"items\":{\"zones/z1\":{\"instanceGroups\":[{\"name\":\"ig-1\"}]}}}");
        respond(OK, "{\"items\":{\"zones/z2\":{\"instanceGroups\":[{\"name\":\"ig-2\"}]}}}");
        List<ResourceV4Response> resources = List.of(resource(GCP_INSTANCE_GROUP, "ig-1"), resource(GCP_INSTANCE_GROUP, "ig-2"));

        assertThat(underTest.getFullResourceNames(resources, compute, PROJECT, REGION)).containsExactlyInAnyOrder(
                PREFIX + "zones/z1/instanceGroups/ig-1",
                PREFIX + "zones/z2/instanceGroups/ig-2");
        assertThat(requestedUrls).hasSize(2);
        assertThat(requestedUrls.get(0)).doesNotContain("pageToken");
        assertThat(requestedUrls.get(1)).contains("pageToken=page2");
    }

    @Test
    void testInstanceGroupNotFoundOnTheProviderSideIsSkipped() {
        respond(OK, "{\"items\":{\"zones/z1\":{\"warning\":{\"code\":\"NO_RESULTS_ON_PAGE\"}}}}");
        List<ResourceV4Response> resources = List.of(resource(GCP_INSTANCE_GROUP, "gone"), resource(GCP_FIREWALL_IN, "fw"));

        assertThat(underTest.getFullResourceNames(resources, compute, PROJECT, REGION)).containsExactly(PREFIX + "global/firewalls/fw");
    }

    @Test
    void testResponseWithoutItemsIsHandled() {
        respond(OK, "{}");

        assertThat(underTest.getFullResourceNames(List.of(resource(GCP_INSTANCE_GROUP, "ig")), compute, PROJECT, REGION)).isEmpty();
    }

    @Test
    void testOtherResourceTypesAndMissingNamesAreIgnored() {
        List<ResourceV4Response> resources = List.of(
                resource(GCP_INSTANCE, "instance"),
                resource(GCP_DISK, "disk"),
                resource(GCP_FIREWALL_IN, null),
                resource(null, "unknown"));

        assertThat(underTest.getFullResourceNames(resources, compute, PROJECT, REGION)).isEmpty();
        assertThat(requestedUrls).isEmpty();
    }

    @Test
    void testNoRecordedResources() {
        assertThat(underTest.getFullResourceNames(List.of(), compute, PROJECT, REGION)).isEmpty();
        assertThat(requestedUrls).isEmpty();
    }

    @Test
    void testDuplicatedRecordedResourcesAreMappedOnce() {
        List<ResourceV4Response> resources = List.of(resource(GCP_FIREWALL_IN, "fw"), resource(GCP_FIREWALL_IN, "fw"));

        assertThat(underTest.getFullResourceNames(resources, compute, PROJECT, REGION)).containsExactly(PREFIX + "global/firewalls/fw");
    }

    @Test
    void testListingFailureIsRetryableIllegalStateException() {
        respond(INTERNAL_SERVER_ERROR, "{\"error\":{\"code\":500,\"message\":\"boom\"}}");
        List<ResourceV4Response> resources = List.of(resource(GCP_INSTANCE_GROUP, "ig"));

        assertThatThrownBy(() -> underTest.getFullResourceNames(resources, compute, PROJECT, REGION))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot list the GCP instance groups")
                .hasCauseInstanceOf(IOException.class);
    }

    private ResourceV4Response resource(ResourceType type, String name) {
        ResourceV4Response resource = new ResourceV4Response();
        resource.setResourceType(type);
        resource.setResourceName(name);
        return resource;
    }

    private void respond(int statusCode, String body) {
        responses.add(new MockLowLevelHttpResponse()
                .setStatusCode(statusCode)
                .setContentType("application/json")
                .setContent(body));
    }
}
