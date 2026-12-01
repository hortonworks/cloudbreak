package com.sequenceiq.cloudbreak.orchestrator.salt;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyStore;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Executes check_kraft_acls.sh with stubbed hostname/klist/kinit/kdestroy/timeout/kafka-acls commands. The kafka-acls stub keeps a copy of the
 * client configuration it was called with, so the tests can check the configuration and the temporary files of the script after the run.
 */
@EnabledOnOs({OS.LINUX, OS.MAC})
class CheckKraftAclsScriptTest {

    private static final Path SCRIPT = Path.of("src/main/resources/salt/salt/kafka/scripts/check_kraft_acls.sh");

    private static final String BOOTSTRAP_SERVER = "broker1.example.com:9093";

    private static final String KRAFT_CLUSTER_ACLS = """
            Current ACLs for resource `ResourcePattern(resourceType=CLUSTER, name=kafka-cluster, patternType=LITERAL)`:\s
            \t(principal=USER:kraft, host=*, operation=CLUSTER_ACTION, permissionType=ALLOW)
            """;

    private static final String CLIENT_CONF_WITH_EMPTY_TRUSTSTORE = """
            bootstrap.servers=%s
            security.protocol=SASL_SSL
            sasl.kerberos.service.name=kafka
            ssl.truststore.location=
            """.formatted(BOOTSTRAP_SERVER);

    private static final String CLIENT_CONF_WITH_TRUSTSTORE = """
            bootstrap.servers=%s
            security.protocol=SASL_SSL
            ssl.truststore.location=/opt/cloudera/security/truststore.jks
            """.formatted(BOOTSTRAP_SERVER);

    private static final String TRUSTSTORE_HINT = "ssl.truststore.location is empty in";

    private static final String KEYTOOL_STORE_SECRET = "changeit";

    private static final String STUB_HOSTNAME = """
            #!/usr/bin/env bash
            echo broker1.example.com
            """;

    // The broker keytab lists other service principals before the kafka one
    private static final String STUB_KLIST = """
            #!/usr/bin/env bash
            echo "Keytab name: FILE:$2"
            echo "KVNO Timestamp           Principal"
            echo "   1 11/26/2026 10:00:00 cc_metric_reporter/broker1.example.com@EXAMPLE.COM (aes256-cts-hmac-sha1-96)"
            echo "   1 11/26/2026 10:00:00 kafka/broker1.example.com@EXAMPLE.COM (aes256-cts-hmac-sha1-96)"
            """;

    private static final String STUB_NOOP = """
            #!/usr/bin/env bash
            exit 0
            """;

    private static final String STUB_KDESTROY = """
            #!/usr/bin/env bash
            echo "$KRB5CCNAME" > "$STUB_FIXTURES/kdestroy.ccache"
            """;

    private static final String STUB_TIMEOUT = """
            #!/usr/bin/env bash
            if [ -e "$STUB_FIXTURES/timeout.expired" ]; then
                exit 124
            fi
            shift
            exec "$@"
            """;

    // The literal --cluster and the match pattern type calls are answered by separate fixtures
    private static final String STUB_KAFKA_ACLS = """
            #!/usr/bin/env bash
            config=""
            call=literal
            while [ $# -gt 0 ]; do
                case "$1" in
                    --command-config) config="$2"; shift 2;;
                    --resource-pattern-type) call=match; shift 2;;
                    *) shift;;
                esac
            done
            cp -p "$config" "$STUB_FIXTURES/$call.conf"
            echo "$config" > "$STUB_FIXTURES/$call.conf.path"
            ls -ld "$(dirname "$config")" > "$STUB_FIXTURES/$call.conf.dir"
            if [ -f "$STUB_FIXTURES/$call.out" ]; then cat "$STUB_FIXTURES/$call.out"; fi
            if [ -f "$STUB_FIXTURES/$call.err" ]; then cat "$STUB_FIXTURES/$call.err" >&2; fi
            exit "$(cat "$STUB_FIXTURES/$call.exit" 2> /dev/null || echo 0)"
            """;

    @TempDir
    Path binDir;

    @TempDir
    Path fixtureDir;

    @TempDir
    Path nodeDir;

    private Path clientConf;

    private Path autoTlsTruststore;

    private Path logFile;

    private Path tmpDir;

    @BeforeEach
    void setUp() throws IOException {
        writeStub("hostname", STUB_HOSTNAME);
        writeStub("klist", STUB_KLIST);
        writeStub("kinit", STUB_NOOP);
        writeStub("kdestroy", STUB_KDESTROY);
        writeStub("timeout", STUB_TIMEOUT);
        writeStub("kafka-acls", STUB_KAFKA_ACLS);

        Path brokerProcessDir = Files.createDirectories(nodeDir.resolve("process/1546-kafka-KAFKA_BROKER"));
        Files.writeString(brokerProcessDir.resolve("kafka.keytab"), "keytab");
        clientConf = Files.createDirectories(nodeDir.resolve("etc/kafka/conf")).resolve("kafka-client.conf");
        autoTlsTruststore = Files.createDirectories(nodeDir.resolve("agent-cert")).resolve("cm-auto-global_truststore.jks");
        logFile = Files.createDirectories(nodeDir.resolve("log")).resolve("kraft_acl_check.log");
        tmpDir = Files.createDirectories(nodeDir.resolve("tmp"));

        Files.writeString(clientConf, CLIENT_CONF_WITH_EMPTY_TRUSTSTORE);
        Files.writeString(autoTlsTruststore, "truststore");
        Files.writeString(fixtureDir.resolve("literal.out"), KRAFT_CLUSTER_ACLS);
    }

    @Test
    void testEmptyTruststoreWithAutoTlsUsesCopyWithAutoTlsTruststore() throws Exception {
        long sourceLastModified = Files.getLastModifiedTime(clientConf).toMillis();

        ScriptResult result = runScript("true");

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("the check uses the Auto-TLS truststore " + autoTlsTruststore);
        Path usedConf = Path.of(Files.readString(fixtureDir.resolve("literal.conf.path")).trim());
        assertThat(usedConf).isNotEqualTo(clientConf).hasFileName("kafka-client.conf");
        assertThat(usedConf.getParent().getParent()).isEqualTo(tmpDir);
        assertThat(Files.readString(fixtureDir.resolve("literal.conf"))).isEqualTo("""
                bootstrap.servers=%s
                security.protocol=SASL_SSL
                sasl.kerberos.service.name=kafka
                ssl.truststore.location=%s
                """.formatted(BOOTSTRAP_SERVER, autoTlsTruststore));
        assertThat(Files.readString(clientConf)).isEqualTo(CLIENT_CONF_WITH_EMPTY_TRUSTSTORE);
        assertThat(Files.getLastModifiedTime(clientConf).toMillis()).isEqualTo(sourceLastModified);
    }

    @ParameterizedTest(name = "AUTO_TLS_ENABLED={0}, truststore={1}")
    @MethodSource("truststoreCannotBeUsedParameters")
    void testEmptyTruststoreWithoutUsableAutoTlsTruststoreUsesSourceAndReportsHint(String autoTlsEnabled, TruststoreFile truststoreFile)
            throws Exception {
        truststoreFile.prepare(autoTlsTruststore);
        Files.writeString(fixtureDir.resolve("literal.exit"), "1");
        Files.writeString(fixtureDir.resolve("literal.out"), "Error while executing ACL command: SSL handshake failed\n");

        ScriptResult result = runScript(autoTlsEnabled);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(Path.of(Files.readString(fixtureDir.resolve("literal.conf.path")).trim())).isEqualTo(clientConf);
        assertThat(result.stdout()).contains("the Auto-TLS truststore cannot be used (Auto-TLS enabled: " + (autoTlsEnabled == null ? "false" : autoTlsEnabled));
        assertThat(result.stderr()).contains(TRUSTSTORE_HINT + " " + clientConf + ", set the Gateway TLS/SSL Certificate Trust Store File");
        assertThat(Files.readString(clientConf)).isEqualTo(CLIENT_CONF_WITH_EMPTY_TRUSTSTORE);
    }

    static Stream<Arguments> truststoreCannotBeUsedParameters() {
        return Stream.of(
                Arguments.of("true", TruststoreFile.MISSING),
                Arguments.of("true", TruststoreFile.EMPTY),
                Arguments.of("false", TruststoreFile.PRESENT),
                Arguments.of("false", TruststoreFile.MISSING),
                Arguments.of(null, TruststoreFile.PRESENT)
        );
    }

    @ParameterizedTest(name = "AUTO_TLS_ENABLED={0}")
    @ValueSource(strings = {"true", "false"})
    void testNonEmptyTruststoreUsesSourceUnchanged(String autoTlsEnabled) throws Exception {
        Files.writeString(clientConf, CLIENT_CONF_WITH_TRUSTSTORE);
        Files.writeString(fixtureDir.resolve("literal.exit"), "1");
        Files.writeString(fixtureDir.resolve("literal.out"), "Error while executing ACL command: SSL handshake failed\n");

        ScriptResult result = runScript(autoTlsEnabled);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(Path.of(Files.readString(fixtureDir.resolve("literal.conf.path")).trim())).isEqualTo(clientConf);
        assertThat(result.stdout()).doesNotContain("ssl.truststore.location is empty");
        assertThat(result.stderr()).doesNotContain(TRUSTSTORE_HINT);
        assertThat(Files.readString(clientConf)).isEqualTo(CLIENT_CONF_WITH_TRUSTSTORE);
    }

    @Test
    void testCopiedConfigurationLoadsRealAutoTlsJksTruststore() throws Exception {
        createJksTruststore(autoTlsTruststore);

        ScriptResult result = runScript("true");

        assertThat(result.exitCode()).isZero();
        Properties usedConf = new Properties();
        usedConf.load(new StringReader(Files.readString(fixtureDir.resolve("literal.conf"))));
        // the client configuration sets no truststore password, so the Kafka client loads the truststore without one
        KeyStore truststore = KeyStore.getInstance("JKS");
        try (InputStream in = Files.newInputStream(Path.of(usedConf.getProperty("ssl.truststore.location")))) {
            truststore.load(in, null);
        }
        assertThat(truststore.containsAlias("cm-auto-ca")).isTrue();
    }

    @Test
    void testFailureReportsStdoutCommandErrorAndInnermostStderrExceptions() throws Exception {
        Files.writeString(fixtureDir.resolve("literal.exit"), "1");
        Files.writeString(fixtureDir.resolve("literal.out"), """
                Error while executing ACL command: org.apache.kafka.common.errors.TimeoutException: \
                Timed out waiting for a node assignment. Call: describeAcls
                java.util.concurrent.ExecutionException: org.apache.kafka.common.errors.TimeoutException: \
                Timed out waiting for a node assignment. Call: describeAcls
                \tat java.base/java.util.concurrent.CompletableFuture.reportGet(CompletableFuture.java:396)
                \tat kafka.admin.AclCommand$AdminClientService.listAcls(AclCommand.scala:209)
                Caused by: org.apache.kafka.common.errors.TimeoutException: Timed out waiting for a node assignment. Call: describeAcls
                """);
        Files.writeString(fixtureDir.resolve("literal.err"), """
                26/11/26 10:00:01 INFO utils.AppInfoParser: Kafka version: 3.9.2.7.3.2.20000-258
                26/11/26 10:00:02 ERROR network.Selector: [AdminClient clientId=adminclient-1] Connection to node -1 (broker1.example.com/10.0.0.1:9093) \
                failed authentication due to: SSL handshake failed
                org.apache.kafka.common.errors.SslAuthenticationException: SSL handshake failed
                Caused by: javax.net.ssl.SSLHandshakeException: PKIX path building failed: \
                sun.security.provider.certpath.SunCertPathBuilderException: unable to find valid certification path to requested target
                \tat java.base/sun.security.ssl.Alert.createSSLException(Alert.java:130)
                Caused by: sun.security.validator.ValidatorException: PKIX path building failed: \
                sun.security.provider.certpath.SunCertPathBuilderException: unable to find valid certification path to requested target
                \tat java.base/sun.security.validator.PKIXValidator.doBuild(PKIXValidator.java:388)
                Caused by: sun.security.provider.certpath.SunCertPathBuilderException: unable to find valid certification path to requested target
                \tat java.base/sun.security.provider.certpath.SunCertPathBuilder.build(SunCertPathBuilder.java:148)
                26/11/26 10:00:03 INFO internals.AdminMetadataManager: [AdminClient clientId=adminclient-1] Metadata update failed
                26/11/26 10:00:33 INFO utils.AppInfoParser: App info kafka.admin.client for adminclient-1 unregistered
                26/11/26 10:00:33 INFO metrics.Metrics: Metrics scheduler closed
                """);

        ScriptResult result = runScript("true");

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr().trim()).isEqualTo(String.join(" | ",
                "Listing the cluster ACLs on " + BOOTSTRAP_SERVER + " failed with exit code 1: Error while executing ACL command: "
                        + "org.apache.kafka.common.errors.TimeoutException: Timed out waiting for a node assignment. Call: describeAcls",
                "Caused by: org.apache.kafka.common.errors.TimeoutException: Timed out waiting for a node assignment. Call: describeAcls",
                "ERROR network.Selector: [AdminClient clientId=adminclient-1] Connection to node -1 (broker1.example.com/10.0.0.1:9093) "
                        + "failed authentication due to: SSL handshake failed",
                "Caused by: sun.security.validator.ValidatorException: PKIX path building failed: "
                        + "sun.security.provider.certpath.SunCertPathBuilderException: unable to find valid certification path to requested target",
                "Caused by: sun.security.provider.certpath.SunCertPathBuilderException: unable to find valid certification path to requested target. "
                        + "The full output is in " + logFile + "."));
        assertThat(Files.readString(logFile))
                .contains("26/11/26 10:00:33 INFO utils.AppInfoParser: App info kafka.admin.client for adminclient-1 unregistered");
    }

    @Test
    void testFailureReportsRepeatedLinesOnce() throws Exception {
        String rootCause = "Caused by: org.apache.kafka.common.errors.SaslAuthenticationException: GSSAPI authentication failed";
        Files.writeString(clientConf, CLIENT_CONF_WITH_TRUSTSTORE);
        Files.writeString(fixtureDir.resolve("literal.exit"), "1");
        Files.writeString(fixtureDir.resolve("literal.out"), "Error while executing ACL command: Authentication failed\n" + rootCause + "\n");
        Files.writeString(fixtureDir.resolve("literal.err"), """
                26/11/26 10:00:02 ERROR admin.AclCommand: Authentication failed
                26/11/26 10:00:04 ERROR admin.AclCommand: Authentication failed
                %s
                """.formatted(rootCause));

        ScriptResult result = runScript("false");

        assertThat(result.stderr().trim()).isEqualTo("Listing the cluster ACLs on " + BOOTSTRAP_SERVER + " failed with exit code 1: "
                + "Error while executing ACL command: Authentication failed | " + rootCause + " | ERROR admin.AclCommand: Authentication failed. "
                + "The full output is in " + logFile + ".");
    }

    @Test
    void testFailureWithoutErrorLinesReportsTheEndOfStderr() throws Exception {
        Files.writeString(clientConf, CLIENT_CONF_WITH_TRUSTSTORE);
        Files.writeString(fixtureDir.resolve("literal.exit"), "2");
        Files.writeString(fixtureDir.resolve("literal.out"), "");
        Files.writeString(fixtureDir.resolve("literal.err"), "line1\nline2\nline3\nline4\nline5\nline6\n");

        ScriptResult result = runScript("false");

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("failed with exit code 2: line2 | line3 | line4 | line5 | line6. The full output is in");
    }

    @Test
    void testTimeoutIsReported() throws Exception {
        Files.writeString(fixtureDir.resolve("timeout.expired"), "");

        ScriptResult result = runScript("false");

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("Listing the cluster ACLs on " + BOOTSTRAP_SERVER + " did not finish within 120 seconds.");
    }

    @ParameterizedTest(name = "kafka-acls exit code: {0}")
    @ValueSource(ints = {0, 1})
    void testTemporaryFilesArePrivateAndRemoved(int kafkaAclsExitCode) throws Exception {
        Files.writeString(fixtureDir.resolve("literal.exit"), String.valueOf(kafkaAclsExitCode));

        ScriptResult result = runScript("true");

        assertThat(result.exitCode()).isEqualTo(kafkaAclsExitCode);
        assertThat(Files.readString(fixtureDir.resolve("literal.conf.dir"))).startsWith("drwx------");
        assertThat(Files.getPosixFilePermissions(fixtureDir.resolve("literal.conf"))).isEqualTo(PosixFilePermissions.fromString("rw-------"));
        Path workDir = Path.of(Files.readString(fixtureDir.resolve("literal.conf.path")).trim()).getParent();
        assertThat(Files.readString(fixtureDir.resolve("kdestroy.ccache")).trim()).isEqualTo(workDir.resolve("krb5cc").toString());
        assertThat(workDir).doesNotExist();
        assertThat(listTmpDir()).isEmpty();
        assertThat(Files.getPosixFilePermissions(logFile)).isEqualTo(PosixFilePermissions.fromString("rw-------"));
    }

    @Test
    void testTemporaryFilesAreRemovedOnEarlyFailure() throws Exception {
        Files.delete(nodeDir.resolve("process/1546-kafka-KAFKA_BROKER/kafka.keytab"));

        ScriptResult result = runScript("true");

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("No kafka.keytab found in");
        assertThat(fixtureDir.resolve("kdestroy.ccache")).exists();
        assertThat(listTmpDir()).isEmpty();
    }

    private List<Path> listTmpDir() throws IOException {
        try (Stream<Path> entries = Files.list(tmpDir)) {
            return entries.toList();
        }
    }

    private ScriptResult runScript(String autoTlsEnabled) throws IOException, InterruptedException {
        assertThat(SCRIPT).exists();
        File stdoutFile = fixtureDir.resolve("script.stdout").toFile();
        File stderrFile = fixtureDir.resolve("script.stderr").toFile();
        ProcessBuilder processBuilder = new ProcessBuilder("bash", SCRIPT.toAbsolutePath().toString());
        processBuilder.environment().put("PATH", binDir + File.pathSeparator + System.getenv("PATH"));
        processBuilder.environment().put("STUB_FIXTURES", fixtureDir.toAbsolutePath().toString());
        processBuilder.environment().put("CM_PROCESS_DIR", nodeDir.resolve("process").toString());
        processBuilder.environment().put("KAFKA_CLIENT_CONF", clientConf.toString());
        processBuilder.environment().put("AUTO_TLS_TRUSTSTORE", autoTlsTruststore.toString());
        processBuilder.environment().put("LOG_FILE", logFile.toString());
        processBuilder.environment().put("TMPDIR", tmpDir.toString());
        if (autoTlsEnabled == null) {
            processBuilder.environment().remove("AUTO_TLS_ENABLED");
        } else {
            processBuilder.environment().put("AUTO_TLS_ENABLED", autoTlsEnabled);
        }
        processBuilder.redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")));
        processBuilder.redirectOutput(stdoutFile);
        processBuilder.redirectError(stderrFile);
        Process process = processBuilder.start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("Script did not finish within 30 seconds, stdout so far: " + Files.readString(stdoutFile.toPath()));
        }
        return new ScriptResult(process.exitValue(), Files.readString(stdoutFile.toPath()), Files.readString(stderrFile.toPath()));
    }

    private void writeStub(String name, String content) throws IOException {
        Path stub = binDir.resolve(name);
        Files.writeString(stub, content, StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(stub, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    // A JKS truststore with a CA certificate, as CM Auto-TLS creates it. keytool requires a store password, the JDK default one is used.
    private void createJksTruststore(Path truststore) throws IOException, InterruptedException {
        Files.delete(truststore);
        Path keystore = nodeDir.resolve("ca.p12");
        Path certificate = nodeDir.resolve("ca.crt");
        keytool("-genkeypair", "-alias", "cm-auto-ca", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=cm-auto-ca", "-validity", "1",
                "-storetype", "PKCS12", "-keystore", keystore.toString(), "-storepass", KEYTOOL_STORE_SECRET);
        keytool("-exportcert", "-alias", "cm-auto-ca", "-keystore", keystore.toString(), "-storepass", KEYTOOL_STORE_SECRET, "-file", certificate.toString());
        keytool("-importcert", "-noprompt", "-alias", "cm-auto-ca", "-file", certificate.toString(), "-storetype", "JKS",
                "-keystore", truststore.toString(), "-storepass", KEYTOOL_STORE_SECRET);
    }

    private void keytool(String... args) throws IOException, InterruptedException {
        List<String> command = Stream.concat(Stream.of(Path.of(System.getProperty("java.home"), "bin", "keytool").toString()), Stream.of(args))
                .toList();
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as("keytool %s failed: %s", args[0], output).isZero();
    }

    private enum TruststoreFile {
        PRESENT,
        EMPTY,
        MISSING;

        void prepare(Path truststore) throws IOException {
            switch (this) {
                case PRESENT -> Files.writeString(truststore, "truststore");
                case EMPTY -> Files.writeString(truststore, "");
                case MISSING -> Files.deleteIfExists(truststore);
                default -> throw new IllegalStateException("Unexpected value: " + this);
            }
        }
    }

    private record ScriptResult(int exitCode, String stdout, String stderr) {
    }
}
