package com.sequenceiq.cloudbreak.orchestrator.model;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class GatewayConfigTest {

    @Test
    void testIsIdentifiedByHostnameIgnoringCase() {
        GatewayConfig underTest = gateway("Gateway1.example.com");

        assertTrue(underTest.isIdentifiedBy("Gateway1.example.com"));
        assertTrue(underTest.isIdentifiedBy("GATEWAY1.EXAMPLE.COM"));
    }

    @Test
    void testIsNotIdentifiedByOtherKey() {
        GatewayConfig underTest = gateway("gateway1.example.com");

        assertFalse(underTest.isIdentifiedBy("gateway2.example.com"));
        assertFalse(underTest.isIdentifiedBy("gateway1"));
        assertFalse(underTest.isIdentifiedBy("10.0.0.1"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void testBlankKeyIsNeverIdentified(String key) {
        assertFalse(gateway("gateway1.example.com").isIdentifiedBy(key));
        assertFalse(gateway(null).isIdentifiedBy(key));
    }

    @Test
    void testGatewayWithoutHostnameIsNotIdentified() {
        assertFalse(gateway(null).isIdentifiedBy("gateway1.example.com"));
    }

    private GatewayConfig gateway(String hostname) {
        return GatewayConfig.builder()
                .withPrivateAddress("10.0.0.1")
                .withHostname(hostname)
                .build();
    }
}
