package com.sequenceiq.cloudbreak.common.orchestration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class NodeTest {

    private static final String PRIVATE_IP = "10.0.0.1";

    @Test
    void testIsIdentifiedByPrivateIp() {
        assertTrue(node("host1", "example.com").isIdentifiedBy(PRIVATE_IP));
    }

    @Test
    void testIsIdentifiedByHostnameIgnoringCase() {
        Node node = node("Host1", "example.com");

        assertTrue(node.isIdentifiedBy("Host1"));
        assertTrue(node.isIdentifiedBy("HOST1"));
    }

    @Test
    void testIsIdentifiedByFqdnIgnoringCase() {
        Node node = node("host1", "Example.com");

        assertTrue(node.isIdentifiedBy("host1.example.com"));
        assertTrue(node.isIdentifiedBy("HOST1.EXAMPLE.COM"));
    }

    @Test
    void testIsNotIdentifiedByFqdnWithoutDomain() {
        assertFalse(node("host1", null).isIdentifiedBy("host1.example.com"));
        assertFalse(node("host1", null).isIdentifiedBy("host1.null"));
    }

    @Test
    void testIsNotIdentifiedByOtherKey() {
        Node node = node("host1", "example.com");

        assertFalse(node.isIdentifiedBy("10.0.0.2"));
        assertFalse(node.isIdentifiedBy("host2"));
        assertFalse(node.isIdentifiedBy("host1.other.com"));
        assertFalse(node.isIdentifiedBy("HOST1.EXAMPLE"));
    }

    @Test
    void testPrivateIpMatchIsExact() {
        assertFalse(node("host1", "example.com").isIdentifiedBy(" 10.0.0.1"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void testBlankKeyIsNeverIdentified(String key) {
        assertFalse(node("host1", "example.com").isIdentifiedBy(key));
    }

    @Test
    void testNodeWithoutHostnameAndDomain() {
        Node node = new Node(PRIVATE_IP, "1.1.1.1", "i-1", "m5.xlarge");

        assertTrue(node.isIdentifiedBy(PRIVATE_IP));
        assertFalse(node.isIdentifiedBy("host1"));
        assertFalse(node.isIdentifiedBy("null.null"));
    }

    private Node node(String hostname, String domain) {
        return new Node(PRIVATE_IP, "1.1.1.1", "i-1", "m5.xlarge", hostname, domain, "master");
    }
}
