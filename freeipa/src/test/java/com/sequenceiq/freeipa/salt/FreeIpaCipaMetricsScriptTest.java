package com.sequenceiq.freeipa.salt;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * Executes the cipa.py node_exporter textfile collector with stubbed cipa executables. The stubs mimic the stock checkipaconsistency
 * package (no --output option, argparse error) and the patched one that prints the OpenMetrics output.
 */
@EnabledOnOs(OS.LINUX)
class FreeIpaCipaMetricsScriptTest {

    private static final Path SCRIPT = Path.of("src/main/resources/freeipa-salt/salt/monitoring/scripts/cipa.py");

    private static final String CIPA_METRICS = """
            cipa_active_users{cipa_server="ipaserver0"} 737
            cipa_active_users{cipa_server="ipaserver1"} 737
            cipa_active_users_state{cipa_info="OK"} 0
            cipa_replication_status{cipa_server="ipaserver0", cipa_info="ipaserver1 0"} 0
            cipa_replication_status_state{cipa_info="OK"} 0
            """;

    private static final String COLLECTOR_UP = "cipa_collector_up 1";

    private static final String COLLECTOR_DOWN = "cipa_collector_up 0";

    private static final String PATCHED_CIPA_TEMPLATE = """
            #!/usr/bin/env bash
            if [ "$1" = "--help" ]; then
                echo "usage: cipa [-H [HOSTS ...]] [-o OUTPUT_MODE] [--help]"
                echo "  -o OUTPUT_MODE, --output OUTPUT_MODE  Set output mode. (table | json | metrics, default: table)"
                exit 0
            fi
            if [ "$1 $2" != "--output metrics" ]; then
                echo "unexpected arguments: $*" >&2
                exit 3
            fi
            cat <<'EOF'
            %sEOF
            """;

    private static final String STOCK_CIPA = """
            #!/usr/bin/env bash
            if [ "$1" = "--help" ]; then
                echo "usage: cipa [-H [HOSTS ...]] [-d [DOMAIN]] [--help] [--no-header] [--no-border]"
                exit 0
            fi
            echo "usage: cipa [-H [HOSTS ...]] [-d [DOMAIN]] [--help] [--no-header] [--no-border]" >&2
            echo "cipa: error: unrecognized arguments: $*" >&2
            exit 2
            """;

    private static final String FAILING_CIPA = """
            #!/usr/bin/env bash
            if [ "$1" = "--help" ]; then
                echo "  -o OUTPUT_MODE, --output OUTPUT_MODE  Set output mode."
                exit 0
            fi
            echo "IPA servers not set, also failed to find any in DNS" >&2
            exit 1
            """;

    private static final String SILENT_CIPA = """
            #!/usr/bin/env bash
            if [ "$1" = "--help" ]; then
                echo "  -o OUTPUT_MODE, --output OUTPUT_MODE  Set output mode."
            fi
            exit 0
            """;

    private static final String HANGING_CIPA = """
            #!/usr/bin/env bash
            if [ "$1" = "--help" ]; then
                echo "  -o OUTPUT_MODE, --output OUTPUT_MODE  Set output mode."
                exit 0
            fi
            exec sleep 30
            """;

    @TempDir
    Path tempDir;

    private Path venvCipa;

    private Path legacyCipa;

    private Path config;

    private Path metricsFile;

    @BeforeEach
    void setUp() throws IOException {
        Files.createDirectories(tempDir.resolve("venv"));
        Files.createDirectories(tempDir.resolve("legacy"));
        Files.createDirectories(tempDir.resolve("files"));
        venvCipa = tempDir.resolve("venv/cipa");
        legacyCipa = tempDir.resolve("legacy/cipa");
        config = tempDir.resolve("checkipaconsistency");
        metricsFile = tempDir.resolve("files/cipa.prom");
        Files.writeString(config, "[IPA]\ndomain = example.com\n", StandardCharsets.UTF_8);
    }

    @Test
    void writesCipaMetricsWithCollectorUpWhenMetricsOutputIsSupported() throws Exception {
        writeStub(venvCipa, patchedCipa(CIPA_METRICS));

        ScriptResult result = runScript();

        assertThat(result.exitCode()).as(result.toString()).isZero();
        assertThat(metrics())
                .contains(CIPA_METRICS)
                .endsWith(COLLECTOR_UP + "\n")
                .contains("# TYPE cipa_collector_up gauge");
        assertNoTemporaryMetricsFileLeft();
    }

    @Test
    void prefersVirtualenvCipaOverLegacyInstall() throws Exception {
        writeStub(venvCipa, patchedCipa("cipa_active_users{cipa_server=\"venv\"} 1\n"));
        writeStub(legacyCipa, patchedCipa("cipa_active_users{cipa_server=\"legacy\"} 1\n"));

        ScriptResult result = runScript();

        assertThat(result.exitCode()).as(result.toString()).isZero();
        assertThat(metrics())
                .contains("cipa_server=\"venv\"")
                .doesNotContain("cipa_server=\"legacy\"");
    }

    @Test
    void fallsBackToLegacyCipaWhenVirtualenvIsMissing() throws Exception {
        writeStub(legacyCipa, patchedCipa(CIPA_METRICS));

        ScriptResult result = runScript();

        assertThat(result.exitCode()).as(result.toString()).isZero();
        assertThat(metrics()).contains(CIPA_METRICS).contains(COLLECTOR_UP);
    }

    @Test
    void writesOnlyCollectorDownWhenStockCipaDoesNotSupportMetricsOutput() throws Exception {
        writeStub(venvCipa, STOCK_CIPA);
        Files.writeString(metricsFile, CIPA_METRICS + COLLECTOR_UP + "\n", StandardCharsets.UTF_8);

        ScriptResult result = runScript();

        assertThat(result.exitCode()).as(result.toString()).isZero();
        assertThat(result.stdout()).contains("OpenMetrics format output is not supported by " + venvCipa);
        assertCollectorDownOnly();
    }

    @Test
    void writesOnlyCollectorDownWhenCipaIsNotInstalled() throws Exception {
        ScriptResult result = runScript();

        assertThat(result.exitCode()).as(result.toString()).isZero();
        assertThat(result.stdout()).contains("[SKIP] cipa tool is required");
        assertCollectorDownOnly();
    }

    @Test
    void writesOnlyCollectorDownWhenConfigIsMissing() throws Exception {
        writeStub(venvCipa, patchedCipa(CIPA_METRICS));
        Files.delete(config);

        ScriptResult result = runScript();

        assertThat(result.exitCode()).as(result.toString()).isZero();
        assertThat(result.stdout()).contains("[SKIP] cipa tool is required");
        assertCollectorDownOnly();
    }

    @Test
    void writesOnlyCollectorDownAndFailsWhenCipaFails() throws Exception {
        writeStub(venvCipa, FAILING_CIPA);
        Files.writeString(metricsFile, CIPA_METRICS + COLLECTOR_UP + "\n", StandardCharsets.UTF_8);

        ScriptResult result = runScript();

        assertThat(result.exitCode()).as(result.toString()).isEqualTo(1);
        assertThat(result.stdout()).contains("exit code 1").contains("failed to find any in DNS");
        assertCollectorDownOnly();
    }

    @Test
    void writesOnlyCollectorDownAndFailsWhenCipaPrintsNoMetrics() throws Exception {
        writeStub(venvCipa, SILENT_CIPA);

        ScriptResult result = runScript();

        assertThat(result.exitCode()).as(result.toString()).isEqualTo(1);
        assertCollectorDownOnly();
    }

    @Test
    void writesOnlyCollectorDownAndFailsWhenCipaTimesOut() throws Exception {
        writeStub(venvCipa, HANGING_CIPA);

        ScriptResult result = runScript();

        assertThat(result.exitCode()).as(result.toString()).isEqualTo(1);
        assertThat(result.stdout()).contains("timed out");
        assertCollectorDownOnly();
    }

    private void assertCollectorDownOnly() throws IOException {
        assertThat(metrics())
                .contains(COLLECTOR_DOWN)
                .doesNotContain(COLLECTOR_UP)
                .doesNotContain("cipa_active_users")
                .doesNotContain("cipa_replication_status");
        assertNoTemporaryMetricsFileLeft();
    }

    private void assertNoTemporaryMetricsFileLeft() throws IOException {
        try (Stream<Path> files = Files.list(metricsFile.getParent())) {
            assertThat(files).containsExactly(metricsFile);
        }
    }

    private String metrics() throws IOException {
        assertThat(metricsFile).exists();
        return Files.readString(metricsFile, StandardCharsets.UTF_8);
    }

    private static String patchedCipa(String metrics) {
        return PATCHED_CIPA_TEMPLATE.formatted(metrics);
    }

    private void writeStub(Path stub, String content) throws IOException {
        Files.writeString(stub, content, StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(stub, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private ScriptResult runScript() throws IOException, InterruptedException {
        assertThat(SCRIPT).exists();
        File stdoutFile = tempDir.resolve("script.stdout").toFile();
        File stderrFile = tempDir.resolve("script.stderr").toFile();
        ProcessBuilder processBuilder = new ProcessBuilder("python3", SCRIPT.toAbsolutePath().toString());
        processBuilder.environment().put("CIPA_BIN_PATHS", venvCipa + File.pathSeparator + legacyCipa);
        processBuilder.environment().put("CIPA_CONFIG_PATH", config.toString());
        processBuilder.environment().put("CIPA_METRICS_PATH", metricsFile.toString());
        processBuilder.environment().put("CIPA_TIMEOUT_SECONDS", "2");
        processBuilder.redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")));
        processBuilder.redirectOutput(stdoutFile);
        processBuilder.redirectError(stderrFile);
        Process process = processBuilder.start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("Script did not finish within 30 seconds, stdout so far: "
                    + Files.readString(stdoutFile.toPath(), StandardCharsets.UTF_8));
        }
        return new ScriptResult(process.exitValue(),
                Files.readString(stdoutFile.toPath(), StandardCharsets.UTF_8),
                Files.readString(stderrFile.toPath(), StandardCharsets.UTF_8));
    }

    private record ScriptResult(int exitCode, String stdout, String stderr) {
    }
}
