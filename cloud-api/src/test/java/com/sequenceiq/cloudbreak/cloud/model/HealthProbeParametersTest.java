package com.sequenceiq.cloudbreak.cloud.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.common.json.JsonUtil;

class HealthProbeParametersTest {

    @Test
    void testJsonWithoutNameIsUnchanged() {
        HealthProbeParameters parameters = new HealthProbeParameters("/lb-health-check", 5080, NetworkProtocol.HTTPS, 10, 2);

        String json = JsonUtil.writeValueAsStringUnchecked(parameters);

        assertThat(json).isEqualTo("{\"path\":\"/lb-health-check\",\"port\":5080,\"protocol\":\"HTTPS\",\"interval\":10,\"probeDownThreshold\":2}");
    }

    @Test
    void testJsonRoundTripWithName() throws Exception {
        HealthProbeParameters parameters = new HealthProbeParameters("/lb-health-check?scope=dns", 5080, NetworkProtocol.HTTPS, 10, 2,
                "port-5080-dns-probe", false);

        String json = JsonUtil.writeValueAsStringUnchecked(parameters);

        assertThat(json).contains("\"name\":\"port-5080-dns-probe\"").doesNotContain("healthCheckPathUpdateAllowed");
        assertThat(JsonUtil.readValue(json, HealthProbeParameters.class)).isEqualTo(parameters);
    }

    @Test
    void testJsonRoundTripWithPathUpdateAllowed() throws Exception {
        HealthProbeParameters parameters = new HealthProbeParameters("/lb-health-check?scope=dns", 5080, NetworkProtocol.HTTPS, 10, 2,
                "port-5080-dns-probe", true);

        String json = JsonUtil.writeValueAsStringUnchecked(parameters);

        assertThat(json).contains("\"healthCheckPathUpdateAllowed\":true");
        HealthProbeParameters read = JsonUtil.readValue(json, HealthProbeParameters.class);
        assertThat(read).isEqualTo(parameters);
        assertThat(read.isHealthCheckPathUpdateAllowed()).isTrue();
    }

    @Test
    void testJsonWrittenBeforeNameExistedIsReadable() throws Exception {
        String persisted = "{\"healthCheckPath\":\"/lb-health-check\",\"healthCheckPort\":5080,\"healthCheckProtocol\":\"HTTPS\","
                + "\"healthCheckInterval\":10,\"healthCheckProbeDownThreshold\":2}";
        String persistedWithAliases = "{\"path\":\"/lb-health-check\",\"port\":5080,\"protocol\":\"HTTPS\",\"interval\":10,\"probeDownThreshold\":2}";

        HealthProbeParameters expected = new HealthProbeParameters("/lb-health-check", 5080, NetworkProtocol.HTTPS, 10, 2);

        assertThat(JsonUtil.readValue(persisted, HealthProbeParameters.class)).isEqualTo(expected);
        assertThat(JsonUtil.readValue(persistedWithAliases, HealthProbeParameters.class)).isEqualTo(expected);
        assertThat(JsonUtil.readValue(persisted, HealthProbeParameters.class).isHealthCheckPathUpdateAllowed()).isFalse();
    }

    @Test
    void testNameIsPartOfEquality() {
        HealthProbeParameters dns = new HealthProbeParameters("/p", 5080, NetworkProtocol.HTTPS, 10, 2, "port-5080-dns-probe", false);
        HealthProbeParameters kdc = new HealthProbeParameters("/p", 5080, NetworkProtocol.HTTPS, 10, 2, "port-5080-kdc-probe", false);
        HealthProbeParameters unnamed = new HealthProbeParameters("/p", 5080, NetworkProtocol.HTTPS, 10, 2);

        assertThat(dns).isNotEqualTo(kdc).isNotEqualTo(unnamed);
        assertThat(unnamed).isEqualTo(new HealthProbeParameters("/p", 5080, NetworkProtocol.HTTPS, 10, 2, null, false));
        assertThat(unnamed.hashCode()).isEqualTo(new HealthProbeParameters("/p", 5080, NetworkProtocol.HTTPS, 10, 2, null, false).hashCode());
    }

    @Test
    void testPathUpdateAllowedIsPartOfEquality() {
        HealthProbeParameters allowed = new HealthProbeParameters("/p", 5080, NetworkProtocol.HTTPS, 10, 2, "port-5080-dns-probe", true);
        HealthProbeParameters notAllowed = new HealthProbeParameters("/p", 5080, NetworkProtocol.HTTPS, 10, 2, "port-5080-dns-probe", false);

        assertThat(allowed).isNotEqualTo(notAllowed);
        assertThat(allowed.hashCode()).isNotEqualTo(notAllowed.hashCode());
    }
}
