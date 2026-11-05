package com.sequenceiq.it.cloudbreak.util.gcp.action;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.http.GenericUrl;
import com.google.api.client.http.HttpRequestFactory;
import com.google.api.client.http.HttpResponse;
import com.google.api.services.compute.ComputeScopes;
import com.google.auth.http.HttpCredentialsAdapter;
import com.sequenceiq.cloudbreak.common.json.JsonUtil;
import com.sequenceiq.it.cloudbreak.exception.TestFailException;
import com.sequenceiq.it.cloudbreak.util.gcp.client.GcpClient;

/**
 * Gets resources one by one through their own service REST APIs to tell whether they still exist and in which state.
 * The resource names are the Cloud Asset Inventory full resource names, e.g. //compute.googleapis.com/projects/p/zones/z/instances/i
 */
@Component
public class GcpResourceStateActions extends GcpClient {

    private static final Logger LOGGER = LoggerFactory.getLogger(GcpResourceStateActions.class);

    private static final int NOT_FOUND_STATUS_CODE = 404;

    private static final int TOO_MANY_REQUESTS_STATUS_CODE = 429;

    private static final int INTERNAL_SERVER_ERROR_STATUS_CODE = 500;

    private static final String EXISTS = "EXISTS";

    private static final Map<String, String> SERVICE_API_BASE_URLS = Map.of(
            "compute.googleapis.com", "https://compute.googleapis.com/compute/v1/",
            "cloudsql.googleapis.com", "https://sqladmin.googleapis.com/v1/",
            "sqladmin.googleapis.com", "https://sqladmin.googleapis.com/v1/");

    private static final List<String> STATE_FIELDS = List.of("status", "state");

    /**
     * @param resourceNames Cloud Asset Inventory full resource names
     * @return the state of every resource that still exists by name; the deleted resources are not part of the result
     */
    public Map<String, String> getStatesOfExistingResources(Collection<String> resourceNames) {
        return getStatesOfExistingResources(resourceNames, buildRequestFactory());
    }

    Map<String, String> getStatesOfExistingResources(Collection<String> resourceNames, HttpRequestFactory requestFactory) {
        Map<String, String> existingResourceStates = new HashMap<>();
        for (String resourceName : resourceNames) {
            Optional<String> state = getState(requestFactory, resourceName);
            LOGGER.info("RESOURCE LEAK CHECK: GCP resource {} state: {}", resourceName, state.orElse("NOT FOUND"));
            state.ifPresent(s -> existingResourceStates.put(resourceName, s));
        }
        return existingResourceStates;
    }

    /**
     * @throws IllegalStateException if the error is transient (I/O error, throttling or server side error), so it is worth retrying
     * @throws TestFailException if the error is not transient, e.g. the resource type is not supported or the permission is missing
     */
    private Optional<String> getState(HttpRequestFactory requestFactory, String resourceName) {
        String apiUrl = toApiUrl(resourceName);
        HttpResponse response = executeGet(requestFactory, apiUrl, resourceName);
        try {
            int statusCode = response.getStatusCode();
            if (statusCode == NOT_FOUND_STATUS_CODE) {
                return Optional.empty();
            } else if (statusCode == TOO_MANY_REQUESTS_STATUS_CODE || statusCode >= INTERNAL_SERVER_ERROR_STATUS_CODE) {
                throw new IllegalStateException(String.format("Cannot get the state of GCP resource %s, status code: %s, response: %s",
                        resourceName, statusCode, parseAsString(response, resourceName)));
            } else if (!response.isSuccessStatusCode()) {
                throw new TestFailException(String.format("Cannot get the state of GCP resource %s, status code: %s, response: %s",
                        resourceName, statusCode, parseAsString(response, resourceName)));
            }
            return Optional.of(getStateFromBody(parseAsString(response, resourceName), resourceName));
        } finally {
            disconnect(response);
        }
    }

    private HttpResponse executeGet(HttpRequestFactory requestFactory, String apiUrl, String resourceName) {
        try {
            return requestFactory.buildGetRequest(new GenericUrl(apiUrl))
                    .setThrowExceptionOnExecuteError(false)
                    .execute();
        } catch (IOException e) {
            throw new IllegalStateException(String.format("Cannot get the state of GCP resource %s", resourceName), e);
        }
    }

    private String parseAsString(HttpResponse response, String resourceName) {
        try {
            return response.parseAsString();
        } catch (IOException e) {
            throw new IllegalStateException(String.format("Cannot read the response for GCP resource %s", resourceName), e);
        }
    }

    private void disconnect(HttpResponse response) {
        try {
            response.disconnect();
        } catch (IOException e) {
            LOGGER.debug("RESOURCE LEAK CHECK: Cannot disconnect the GCP response", e);
        }
    }

    private String toApiUrl(String resourceName) {
        String nameWithoutPrefix = resourceName.startsWith("//") ? resourceName.substring(2) : resourceName;
        int serviceSeparatorIndex = nameWithoutPrefix.indexOf('/');
        String service = nameWithoutPrefix.substring(0, serviceSeparatorIndex);
        String baseUrl = SERVICE_API_BASE_URLS.get(service);
        if (baseUrl == null) {
            throw new TestFailException(String.format("Unsupported GCP service '%s' for resource %s", service, resourceName));
        }
        return baseUrl + nameWithoutPrefix.substring(serviceSeparatorIndex + 1);
    }

    private String getStateFromBody(String body, String resourceName) {
        JsonNode resource;
        try {
            resource = JsonUtil.readTree(body);
        } catch (JsonProcessingException e) {
            throw new TestFailException(String.format("Cannot parse the response for GCP resource %s", resourceName), e);
        }
        return STATE_FIELDS.stream()
                .map(resource::get)
                .filter(field -> field != null && !field.isNull())
                .map(JsonNode::asText)
                .findFirst()
                .orElse(EXISTS);
    }

    private HttpRequestFactory buildRequestFactory() {
        try {
            return GoogleNetHttpTransport.newTrustedTransport()
                    .createRequestFactory(new HttpCredentialsAdapter(buildCredentialWithScopes(List.of(ComputeScopes.CLOUD_PLATFORM))));
        } catch (GeneralSecurityException | IOException e) {
            throw new TestFailException("Cannot create the GCP HTTP transport!", e);
        }
    }
}
