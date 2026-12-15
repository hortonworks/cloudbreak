package com.sequenceiq.cloudbreak.orchestrator.salt.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import javax.net.ssl.SSLContext;

import jakarta.ws.rs.WebApplicationException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.certificate.PkiUtil;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.orchestrator.salt.SaltErrorResolver;
import com.sequenceiq.cloudbreak.orchestrator.salt.domain.DiagnosticsCheck;
import com.sequenceiq.cloudbreak.orchestrator.salt.domain.DiagnosticsResponse;
import com.sequenceiq.cloudbreak.util.BouncyCastleFipsProviderLoader;
import com.sequenceiq.cloudbreak.util.FileReaderUtils;
import com.sun.net.httpserver.HttpServer;

class SaltConnectorDoDiagnosticsTest {

    private static final String DIAGNOSTICS_PATH = "/saltboot/diagnostics/distribute";

    private static final String RESPONSE_FILE = "diagnostics_distribute_response.json";

    private HttpServer server;

    private SaltConnector saltConnector;

    @BeforeAll
    static void loadSecurityProvider() {
        BouncyCastleFipsProviderLoader.load();
    }

    @AfterEach
    void tearDown() {
        if (saltConnector != null) {
            saltConnector.close();
        }
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void parsesChecksAndIgnoresUnknownFields() throws Exception {
        startServer(FileReaderUtils.readFileFromClasspath(RESPONSE_FILE));

        DiagnosticsResponse response = saltConnector.doDiagnostics(Set.of("10.0.0.1", "10.0.0.2"), 0, Set.of(), "secret");

        List<DiagnosticsCheck> checks = response.checks();
        assertEquals(List.of("node-reachable", "timed-out-probes", "config-consistent", "salt-units", "additional-units", "master-ports",
                        "master-keys-consistent", "minion-master-key", "minion-key-accepted", "unknown-accepted-keys", "minion-id", "host-resolution",
                        "salt-version", "salt-user", "salt-jobs", "clock", "resources"),
                checks.stream().map(DiagnosticsCheck::id).toList());
        assertEquals(11, checks.stream().filter(check -> !"ok".equals(check.status())).count());

        DiagnosticsCheck nodeReachable = checks.get(0);
        assertEquals("fail", nodeReachable.status());
        assertTrue(nodeReachable.message().startsWith("10.84.171.118: status 500: "), nodeReachable.message());
        assertEquals(List.of("10.84.171.118"), nodeReachable.nodes());

        DiagnosticsCheck timedOutProbes = checks.get(1);
        assertEquals("ok", timedOutProbes.status());
        assertEquals("no probe timed out or failed", timedOutProbes.message());
        assertEquals(List.of(), timedOutProbes.nodes());

        DiagnosticsCheck saltUser = checks.get(13);
        assertEquals("fail", saltUser.status());
        assertEquals("10.84.185.17: password does not match", saltUser.message());
        assertEquals(List.of("10.84.185.17"), saltUser.nodes());

        assertNull(response.errorText());
        assertEquals(0, response.statusCode());
    }

    @Test
    void invalidJsonBodyThrowsIllegalStateException() throws Exception {
        startServer("{\"checks\": [ this is not json");

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> saltConnector.doDiagnostics(Set.of("10.0.0.1"), 0, Set.of(), "secret"));

        assertEquals("Failed to parse the salt-bootstrap diagnostics response", exception.getMessage());
    }

    @Test
    void notFoundMeansThatDiagnosticsAreUnsupported() throws Exception {
        startServer(404, "404 page not found");

        assertThrows(SaltBootstrapDiagnosticsUnsupportedException.class,
                () -> saltConnector.doDiagnostics(Set.of("10.0.0.1"), 0, Set.of(), "secret"));
    }

    @Test
    void otherErrorStatusIsNotUnsupported() throws Exception {
        startServer(500, "boom");

        assertThrows(WebApplicationException.class, () -> saltConnector.doDiagnostics(Set.of("10.0.0.1"), 0, Set.of(), "secret"));
    }

    private void startServer(String body) throws Exception {
        startServer(200, body);
    }

    private void startServer(int status, String body) throws Exception {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext(DIAGNOSTICS_PATH, exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        server.start();
        GatewayConfig gatewayConfig = GatewayConfig.builder()
                .withConnectionAddress("localhost")
                .withGatewayPort(server.getAddress().getPort())
                .withProtocol("http")
                .withHostname("localhost")
                .withSignatureKey(PkiUtil.convert(PkiUtil.generateKeypair().getPrivate()))
                .build();
        saltConnector = new SaltConnector(gatewayConfig, SSLContext.getDefault(), mock(SaltErrorResolver.class), false, false, false,
                SaltConnectorTimeouts.defaults(), mock(SaltConnectorExecutor.class));
    }
}
