package com.sequenceiq.it.cloudbreak.util.gcp.action;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.api.client.http.HttpRequestFactory;
import com.google.api.client.http.LowLevelHttpRequest;
import com.google.api.client.http.LowLevelHttpResponse;
import com.google.api.client.testing.http.MockHttpTransport;
import com.google.api.client.testing.http.MockLowLevelHttpRequest;
import com.google.api.client.testing.http.MockLowLevelHttpResponse;
import com.sequenceiq.it.cloudbreak.exception.TestFailException;

class GcpResourceStateActionsTest {

    private static final String EXISTS = "EXISTS";

    private static final String COMPUTE_INSTANCE = "//compute.googleapis.com/projects/p/zones/z/instances/i";

    private static final String COMPUTE_INSTANCE_URL = "https://compute.googleapis.com/compute/v1/projects/p/zones/z/instances/i";

    private static final String CLOUDSQL_INSTANCE = "//cloudsql.googleapis.com/projects/p/instances/db";

    private static final String SQLADMIN_INSTANCE = "//sqladmin.googleapis.com/projects/p/instances/db";

    private static final String SQL_INSTANCE_URL = "https://sqladmin.googleapis.com/v1/projects/p/instances/db";

    private static final int OK = 200;

    private static final int BAD_REQUEST = 400;

    private static final int UNAUTHORIZED = 401;

    private static final int FORBIDDEN = 403;

    private static final int NOT_FOUND = 404;

    private static final int TOO_MANY_REQUESTS = 429;

    private static final int INTERNAL_SERVER_ERROR = 500;

    private static final int SERVICE_UNAVAILABLE = 503;

    private final GcpResourceStateActions underTest = new GcpResourceStateActions();

    private final Map<String, MockLowLevelHttpResponse> responsesByUrl = new HashMap<>();

    private final List<String> requestedUrls = new ArrayList<>();

    private final List<String> requestedMethods = new ArrayList<>();

    private MockHttpTransport transport;

    @BeforeEach
    void setUp() {
        transport = new MockHttpTransport() {
            @Override
            public LowLevelHttpRequest buildRequest(String method, String url) {
                requestedMethods.add(method);
                requestedUrls.add(url);
                MockLowLevelHttpResponse response = responsesByUrl.get(url);
                if (response == null) {
                    throw new IllegalStateException("Unexpected request to " + url);
                }
                return new MockLowLevelHttpRequest(url).setResponse(response);
            }
        };
    }

    @ParameterizedTest
    @CsvSource({
            "//compute.googleapis.com/projects/p/zones/z/instances/i, https://compute.googleapis.com/compute/v1/projects/p/zones/z/instances/i",
            "//compute.googleapis.com/projects/p/zones/z/disks/d, https://compute.googleapis.com/compute/v1/projects/p/zones/z/disks/d",
            "//compute.googleapis.com/projects/p/global/networks/n, https://compute.googleapis.com/compute/v1/projects/p/global/networks/n",
            "//compute.googleapis.com/projects/p/global/firewalls/fw, https://compute.googleapis.com/compute/v1/projects/p/global/firewalls/fw",
            "//compute.googleapis.com/projects/p/regions/r/subnetworks/s, https://compute.googleapis.com/compute/v1/projects/p/regions/r/subnetworks/s",
            "//compute.googleapis.com/projects/p/regions/r/addresses/a, https://compute.googleapis.com/compute/v1/projects/p/regions/r/addresses/a",
            "//compute.googleapis.com/projects/p/global/images/img, https://compute.googleapis.com/compute/v1/projects/p/global/images/img",
            "compute.googleapis.com/projects/p/zones/z/instances/i, https://compute.googleapis.com/compute/v1/projects/p/zones/z/instances/i",
            "//cloudsql.googleapis.com/projects/p/instances/db, https://sqladmin.googleapis.com/v1/projects/p/instances/db",
            "//sqladmin.googleapis.com/projects/p/instances/db, https://sqladmin.googleapis.com/v1/projects/p/instances/db"
    })
    void testAssetNameIsMappedToTheServiceApiUrl(String resourceName, String expectedUrl) {
        respond(expectedUrl, OK, "{\"name\":\"x\"}");

        assertThat(underTest.getStatesOfExistingResources(List.of(resourceName), requestFactory())).containsExactly(entry(resourceName, EXISTS));
        assertThat(requestedMethods).containsExactly("GET");
        assertThat(requestedUrls).containsExactly(expectedUrl);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "//storage.googleapis.com/my-bucket",
            "//iam.googleapis.com/projects/p/serviceAccounts/sa@p.iam.gserviceaccount.com",
            "//cloudkms.googleapis.com/projects/p/locations/l/keyRings/k",
            "//container.googleapis.com/projects/p/zones/z/clusters/c"
    })
    void testUnsupportedServiceThrows(String resourceName) {
        assertThatThrownBy(() -> underTest.getStatesOfExistingResources(List.of(resourceName), requestFactory()))
                .isInstanceOf(TestFailException.class)
                .hasMessageContaining("Unsupported GCP service")
                .hasMessageContaining(resourceName);
        assertThat(requestedUrls).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{\"name\":\"i\",\"status\":\"RUNNING\"}                     | RUNNING",
            "{\"name\":\"i\",\"status\":\"STOPPING\",\"state\":\"x\"}    | STOPPING",
            "{\"name\":\"db\",\"state\":\"RUNNABLE\"}                    | RUNNABLE",
            "{\"name\":\"n\",\"status\":null,\"state\":\"READY\"}        | READY",
            "{\"name\":\"fw\"}                                           | EXISTS",
            "{\"name\":\"fw\",\"status\":null,\"state\":null}            | EXISTS",
            "{\"name\":\"a\",\"Status\":\"RESERVED\"}                    | EXISTS"
    })
    void testStateIsReadFromTheBody(String body, String expectedState) {
        respond(COMPUTE_INSTANCE_URL, OK, body);

        assertThat(underTest.getStatesOfExistingResources(List.of(COMPUTE_INSTANCE), requestFactory()))
                .containsExactly(entry(COMPUTE_INSTANCE, expectedState));
    }

    @Test
    void testNotFoundComputeResourceIsGone() {
        MockLowLevelHttpResponse response = respond(COMPUTE_INSTANCE_URL, NOT_FOUND, "{\"error\":{\"code\":404,\"message\":\"was not found\"}}");

        assertThat(underTest.getStatesOfExistingResources(List.of(COMPUTE_INSTANCE), requestFactory())).isEmpty();
        assertThat(response.isDisconnected()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {CLOUDSQL_INSTANCE, SQLADMIN_INSTANCE})
    void testDeletedSqlInstanceIsGone(String resourceName) {
        respond(SQL_INSTANCE_URL, NOT_FOUND, "{\"error\":{\"code\":404,\"message\":\"The Cloud SQL instance does not exist.\"}}");

        assertThat(underTest.getStatesOfExistingResources(List.of(resourceName), requestFactory())).isEmpty();
        assertThat(requestedUrls).containsExactly(SQL_INSTANCE_URL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RUNNABLE", "PENDING_DELETE", "SUSPENDED"})
    void testExistingSqlInstanceStateIsReadFromTheStateField(String state) {
        respond(SQL_INSTANCE_URL, OK, "{\"name\":\"db\",\"state\":\"" + state + "\"}");

        assertThat(underTest.getStatesOfExistingResources(List.of(CLOUDSQL_INSTANCE), requestFactory())).containsExactly(entry(CLOUDSQL_INSTANCE, state));
    }

    @ParameterizedTest
    @ValueSource(ints = {BAD_REQUEST, UNAUTHORIZED, FORBIDDEN})
    void testNonTransientErrorStatusThrowsTestFailException(int statusCode) {
        MockLowLevelHttpResponse response = respond(COMPUTE_INSTANCE_URL, statusCode, "{\"error\":\"boom\"}");

        assertThatThrownBy(() -> underTest.getStatesOfExistingResources(List.of(COMPUTE_INSTANCE), requestFactory()))
                .isInstanceOf(TestFailException.class)
                .hasMessageContaining(COMPUTE_INSTANCE)
                .hasMessageContaining("status code: " + statusCode)
                .hasMessageContaining("{\"error\":\"boom\"}");
        assertThat(response.isDisconnected()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {TOO_MANY_REQUESTS, INTERNAL_SERVER_ERROR, SERVICE_UNAVAILABLE})
    void testTransientErrorStatusThrowsRetryableException(int statusCode) {
        MockLowLevelHttpResponse response = respond(COMPUTE_INSTANCE_URL, statusCode, "{\"error\":\"boom\"}");

        assertThatThrownBy(() -> underTest.getStatesOfExistingResources(List.of(COMPUTE_INSTANCE), requestFactory()))
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessageContaining(COMPUTE_INSTANCE)
                .hasMessageContaining("status code: " + statusCode)
                .hasMessageContaining("{\"error\":\"boom\"}");
        assertThat(response.isDisconnected()).isTrue();
    }

    @Test
    void testInvalidBodyThrowsTestFailException() {
        MockLowLevelHttpResponse response = respond(COMPUTE_INSTANCE_URL, OK, "not json");

        assertThatThrownBy(() -> underTest.getStatesOfExistingResources(List.of(COMPUTE_INSTANCE), requestFactory()))
                .isInstanceOf(TestFailException.class)
                .hasMessageContaining(COMPUTE_INSTANCE)
                .hasCauseInstanceOf(IOException.class);
        assertThat(response.isDisconnected()).isTrue();
    }

    @Test
    void testIoErrorThrowsRetryableException() {
        MockHttpTransport failingTransport = new MockHttpTransport() {
            @Override
            public LowLevelHttpRequest buildRequest(String method, String url) {
                return new MockLowLevelHttpRequest(url) {
                    @Override
                    public LowLevelHttpResponse execute() throws IOException {
                        throw new IOException("Connection reset");
                    }
                };
            }
        };

        assertThatThrownBy(() -> underTest.getStatesOfExistingResources(List.of(COMPUTE_INSTANCE), failingTransport.createRequestFactory()))
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessageContaining(COMPUTE_INSTANCE)
                .hasRootCauseMessage("Connection reset");
    }

    @Test
    void testOnlyTheExistingResourcesAreReturned() {
        String disk = "//compute.googleapis.com/projects/p/zones/z/disks/d";
        respond(COMPUTE_INSTANCE_URL, OK, "{\"status\":\"STOPPING\"}");
        respond("https://compute.googleapis.com/compute/v1/projects/p/zones/z/disks/d", NOT_FOUND, "");
        respond(SQL_INSTANCE_URL, NOT_FOUND, "");

        assertThat(underTest.getStatesOfExistingResources(List.of(COMPUTE_INSTANCE, disk, CLOUDSQL_INSTANCE), requestFactory()))
                .containsOnly(entry(COMPUTE_INSTANCE, "STOPPING"));
    }

    private MockLowLevelHttpResponse respond(String url, int statusCode, String body) {
        MockLowLevelHttpResponse response = new MockLowLevelHttpResponse()
                .setStatusCode(statusCode)
                .setContentType("application/json")
                .setContent(body);
        responsesByUrl.put(url, response);
        return response;
    }

    private HttpRequestFactory requestFactory() {
        return transport.createRequestFactory();
    }
}
