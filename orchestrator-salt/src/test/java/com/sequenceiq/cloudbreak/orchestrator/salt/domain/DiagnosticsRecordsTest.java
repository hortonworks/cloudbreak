package com.sequenceiq.cloudbreak.orchestrator.salt.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

class DiagnosticsRecordsTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void responseIsDeserializedAndUnknownFieldsAreIgnored() throws Exception {
        String json = "{\"checks\":[{\"id\":\"clock\",\"status\":\"ok\",\"message\":\"m\",\"nodes\":[\"10.0.0.1\"],\"extra\":1},"
                + "{\"id\":\"salt-user\",\"status\":\"fail\"}],\"errorText\":\"err\",\"statusCode\":500,\"nodes\":[{\"a\":1}]}";

        DiagnosticsResponse response = mapper.readValue(json, DiagnosticsResponse.class);

        assertEquals(new DiagnosticsResponse(List.of(
                new DiagnosticsCheck("clock", "ok", "m", List.of("10.0.0.1")),
                new DiagnosticsCheck("salt-user", "fail", null, List.of())), "err", 500), response);
    }

    @Test
    void missingChecksAndNodesBecomeEmptyLists() throws Exception {
        assertEquals(List.of(), mapper.readValue("{}", DiagnosticsResponse.class).checks());
        assertEquals(List.of(), mapper.readValue("{\"checks\":null}", DiagnosticsResponse.class).checks());
        assertEquals(List.of(), mapper.readValue("{\"nodes\":null}", DiagnosticsCheck.class).nodes());
        assertEquals(List.of(), new DiagnosticsCheck("id", "ok", null, null).nodes());
        assertEquals(List.of(), new DiagnosticsResponse(null, null, 0).checks());
    }

    @Test
    void requestOmitsNullFieldsWhenSerialized() throws Exception {
        JsonNode json = mapper.readTree(mapper.writeValueAsString(new DiagnosticsRequest(List.of("10.0.0.1"), 10, null, null, null)));

        assertEquals(Set.of("targets", "logLines"), Set.copyOf(json.properties().stream().map(Map.Entry::getKey).toList()));
        assertEquals(10, json.get("logLines").asInt());
    }

    @Test
    void requestSerializesAllTheFieldsWhenSet() throws Exception {
        JsonNode json = mapper.readTree(mapper.writeValueAsString(
                new DiagnosticsRequest(List.of("10.0.0.1"), 10, Set.of("nginx"), "secret", "10s")));

        assertEquals("secret", json.get("saltUserPassword").asText());
        assertEquals("10s", json.get("probeDeadline").asText());
        assertEquals("nginx", json.get("additionalUnits").get(0).asText());
    }

    @Test
    void requestToStringNeverContainsThePassword() {
        String withPassword = new DiagnosticsRequest(List.of("10.0.0.1"), 10, Set.of("nginx"), "secret", null).toString();
        String withoutPassword = new DiagnosticsRequest(List.of("10.0.0.1"), 10, Set.of("nginx"), null, null).toString();

        assertFalse(withPassword.contains("secret"), withPassword);
        assertTrue(withPassword.contains("saltUserPasswordSet=true"), withPassword);
        assertTrue(withoutPassword.contains("saltUserPasswordSet=false"), withoutPassword);
    }
}
