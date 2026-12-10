package com.sequenceiq.cloudbreak.orchestrator.salt;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * Executes the functions of embeddeddb_cert_utils.sh with a stubbed ipa command. The stub serves 'ipa cert-show' from per-serial fixture files
 * (show.SERIAL, optional show.SERIAL.exit), serves 'ipa cert-find' from the serial numbers listed in the find file (exit code 1 without output if
 * it is missing or empty, like ipa for 0 entries) and records every 'ipa cert-revoke' call with its arguments in revoke.log.
 * The expiry checks use GNU 'date -d', so the tests depending on it run on Linux only.
 */
@EnabledOnOs({OS.LINUX, OS.MAC})
class EmbeddedDbCertUtilsScriptTest {

    private static final Path HELPER = Path.of("src/main/resources/salt/salt/postgresql/embeddeddb-cert-rotate/scripts/embeddeddb_cert_utils.sh");

    private static final String PRINCIPAL = "postgres/m0.example.site";

    private static final String STUB_IPA = """
            #!/usr/bin/env bash
            case "$1" in
                cert-find)
                    if [ ! -s "$STUB_FIXTURES/find" ]; then exit 1; fi
                    sed 's/^/  Serial number: /' "$STUB_FIXTURES/find"
                    exit 0;;
                cert-show)
                    if [ -f "$STUB_FIXTURES/show.$2" ]; then cat "$STUB_FIXTURES/show.$2"; fi
                    rc=$(cat "$STUB_FIXTURES/show.$2.exit" 2> /dev/null || echo 0)
                    if [ -f "$STUB_FIXTURES/show.$2.err" ]; then cat "$STUB_FIXTURES/show.$2.err" >&2;
                    elif [ "$rc" -ne 0 ]; then echo "ipa: ERROR: failure for $2" >&2; fi
                    exit "$rc";;
                cert-revoke)
                    echo "$*" >> "$STUB_FIXTURES/revoke.log"
                    exit 0;;
                *)
                    echo "unexpected ipa call: $*" >&2
                    exit 99;;
            esac
            """;

    private static final String NOT_FOUND_404 = "ipa: ERROR: Certificate operation cannot be completed: Request failed with status 404: "
            + "Non-2xx response from CA REST API: 404. Certificate ID 0x3b9ac9ff not found (404)";

    private static final DateTimeFormatter IPA_DATE = DateTimeFormatter.ofPattern("EEE MMM dd HH:mm:ss yyyy 'UTC'", Locale.ENGLISH);

    @TempDir
    Path binDir;

    @TempDir
    Path fixtureDir;

    @BeforeEach
    void setUp() throws IOException {
        Path stub = binDir.resolve("ipa");
        Files.writeString(stub, STUB_IPA, StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(stub, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    @Test
    void testCertsNotOwnedByPostgresOfThisHostAreNeverRevoked() throws Exception {
        writeCert("1", "CM/m0.example.site@EXAMPLE.SITE", false, future());
        writeCert("2", "postgres/m1.example.site@EXAMPLE.SITE", false, future());
        writeCert("3", "postgres/m0.example.site0@EXAMPLE.SITE", false, future());

        ScriptResult result = revoke("1", "2", "3");

        assertThat(result.exitCode()).isZero();
        assertThat(revokeCalls()).isEmpty();
        assertThat(result.stdout()).contains("Skipping cert with serial number: 1, not owned by " + PRINCIPAL)
                .contains("Skipping cert with serial number: 2, not owned by " + PRINCIPAL)
                .contains("Skipping cert with serial number: 3, not owned by " + PRINCIPAL);
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void testRevokedAndExpiredCertsAreSkipped() throws Exception {
        writeCert("1", owner(), true, future());
        writeCert("2", owner(), false, past());

        ScriptResult result = revoke("1", "2");

        assertThat(result.exitCode()).isZero();
        assertThat(revokeCalls()).isEmpty();
        assertThat(result.stdout()).contains("Cert with serial number: 1 is already revoked")
                .contains("Cert with serial number: 2 is already expired");
    }

    @Test
    void testOwnedValidCertsAreRevokedOneSerialPerCall() throws Exception {
        writeCert("11", owner(), false, future());
        writeCert("12", owner(), false, future());
        writeCert("13", owner(), false, future());

        ScriptResult result = revoke("11", "12", "13");

        assertThat(result.exitCode()).isZero();
        assertThat(revokeCalls()).containsExactly("cert-revoke 11", "cert-revoke 12", "cert-revoke 13");
    }

    @Test
    void testCertNotFoundInFreeIpaIsSkippedAndTheLoopContinues() throws Exception {
        writeExitCode("21", 2);
        writeCert("22", owner(), false, future());

        ScriptResult result = revoke("21", "22");

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("Skipping cert with serial number: 21, not found in FreeIPA");
        assertThat(revokeCalls()).containsExactly("cert-revoke 22");
    }

    @Test
    void testCertNotFoundReportedAsFailedCaRequestIsSkippedAndTheLoopContinues() throws Exception {
        writeFailure("71", 1, NOT_FOUND_404);
        writeCert("72", owner(), false, future());

        ScriptResult result = revoke("71", "72");

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).contains("Skipping cert with serial number: 71, not found in FreeIPA");
        assertThat(revokeCalls()).containsExactly("cert-revoke 72");
    }

    @Test
    void testMissingKerberosTicketFailsTheFunction() throws Exception {
        writeFailure("81", 1, "ipa: ERROR: did not receive Kerberos credentials");
        writeCert("82", owner(), false, future());

        ScriptResult result = revoke("81", "82");

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.stdout()).contains("Failed to read cert with serial number: 81 (ipa exit code: 1)");
        assertThat(revokeCalls()).isEmpty();
    }

    @Test
    void testCertReadFailureFailsTheFunctionAndStopsRevoking() throws Exception {
        writeCert("31", owner(), false, future());
        writeExitCode("32", 1);
        writeCert("33", owner(), false, future());

        ScriptResult result = revoke("31", "32", "33");

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.stdout()).contains("Failed to read cert with serial number: 32 (ipa exit code: 1)");
        assertThat(revokeCalls()).containsExactly("cert-revoke 31");
    }

    @Test
    void testBlankLinesAndWhitespaceInSerialFileAreIgnored() throws Exception {
        writeCert("41", owner(), false, future());
        writeCert("42", owner(), false, future());

        ScriptResult result = run("revoke_postgres_owned_certs " + writeSerials("\n  41  \n\n\t\n 42\t\n   \n"));

        assertThat(result.exitCode()).isZero();
        assertThat(revokeCalls()).containsExactly("cert-revoke 41", "cert-revoke 42");
    }

    @Test
    void testLastSerialWithoutTrailingNewlineIsProcessed() throws Exception {
        writeCert("51", owner(), false, future());

        ScriptResult result = run("revoke_postgres_owned_certs " + writeSerials("51"));

        assertThat(result.exitCode()).isZero();
        assertThat(revokeCalls()).containsExactly("cert-revoke 51");
    }

    @Test
    void testIpaCertShowReturnsOutputAndExitCode() throws Exception {
        writeCert("61", owner(), false, future());
        writeExitCode("62", 2);
        writeFailure("63", 1, NOT_FOUND_404);
        writeFailure("64", 1, "ipa: ERROR: did not receive Kerberos credentials");

        ScriptResult result = run("rc=0; out=$(ipa_cert_show 61) || rc=$?; echo \"rc=$rc\"; echo \"$out\"; "
                + "rc=0; out=$(ipa_cert_show 62) || rc=$?; echo \"rc=$rc\"; "
                + "rc=0; out=$(ipa_cert_show 63) || rc=$?; echo \"rc=$rc\"; "
                + "rc=0; out=$(ipa_cert_show 64) || rc=$?; echo \"rc=$rc\"");

        assertThat(result.stdout()).contains("rc=0").contains("Serial number: 61");
        assertThat(result.stdout().lines().filter(line -> line.startsWith("rc=")).toList()).containsExactly("rc=0", "rc=2", "rc=2", "rc=1");
        assertThat(result.stderr()).contains("did not receive Kerberos credentials");
    }

    @Test
    void testNonRevokedSerialNumbersContainOnlyValidOwnCertsAndWarnAboutTheOthers() throws Exception {
        writeFind("101", "102", "103", "104", "105", "106", "107");
        writeCert("101", owner(), false, future());
        writeCert("102", "postgres/m1.example.site@EXAMPLE.SITE", false, future());
        writeCert("103", "postgres/m0.example.site0@EXAMPLE.SITE", false, future());
        writeCert("104", owner(), true, future());
        writeFailure("105", 1, "ipa: ERROR: did not receive Kerberos credentials");
        writeExitCode("106", 2);
        writeFailure("107", 1, NOT_FOUND_404);

        ScriptResult result = run("get_non_revoked_serial_numbers_array");

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout().trim()).isEqualTo("101");
        assertThat(result.stderr()).contains("WARNING: ipa cert-find returned 2 certificate(s) not owned by " + PRINCIPAL)
                .contains("WARNING: could not read 1 certificate(s) returned by ipa cert-find: 105\n");
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void testNonRevokedSerialNumbersSkipExpiredCerts() throws Exception {
        writeFind("111", "112", "113");
        writeCert("111", owner(), false, future());
        writeCert("112", owner(), false, past());
        writeCert("113", owner(), false, future());

        ScriptResult result = run("get_non_revoked_serial_numbers_array");

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout().trim()).isEqualTo("111 113");
        assertThat(result.stderr()).doesNotContain("WARNING");
    }

    @Test
    void testNonRevokedSerialNumbersAreEmptyIfCertFindReturnsNothing() throws Exception {
        ScriptResult result = run("get_non_revoked_serial_numbers_array");

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout().trim()).isEmpty();
        assertThat(result.stderr()).doesNotContain("WARNING");
    }

    @Test
    void testCertOwnedByPostgres() throws Exception {
        assertThat(ownedExitCode("Owner service: postgres/m0.example.site@EXAMPLE.SITE")).isZero();
        assertThat(ownedExitCode("Owner service: CM/m0.example.site@EXAMPLE.SITE")).isNotZero();
        assertThat(ownedExitCode("Owner service: postgres/m1.example.site@EXAMPLE.SITE")).isNotZero();
        assertThat(ownedExitCode("Owner service: postgres/m0.example.site0@EXAMPLE.SITE")).isNotZero();
        assertThat(ownedExitCode("")).isNotZero();
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void testCertIsExpired() throws Exception {
        assertThat(expiredExitCode("  Not After: " + past())).isZero();
        assertThat(expiredExitCode("  Not After: " + future())).isNotZero();
        assertThat(expiredExitCode("  Revoked: False")).isNotZero();
        assertThat(expiredExitCode("  Not After: not a date")).isNotZero();
    }

    private int ownedExitCode(String certShow) throws Exception {
        return run("cert_owned_by_postgres " + quote(certShow)).exitCode();
    }

    private int expiredExitCode(String certShow) throws Exception {
        return run("cert_is_expired " + quote(certShow)).exitCode();
    }

    private ScriptResult revoke(String... serials) throws Exception {
        return run("revoke_postgres_owned_certs " + writeSerials(String.join("\n", serials) + "\n"));
    }

    private Path writeSerials(String content) throws IOException {
        Path file = fixtureDir.resolve("serials");
        Files.writeString(file, content);
        return file;
    }

    @Test
    void testScriptsContainNoJinjaCommentMarker() throws IOException {
        // The rotate, finalize and rollback scripts are rendered with 'template: jinja', where '{#' starts a comment, e.g. in ${#array[@]}.
        try (Stream<Path> scripts = Files.list(HELPER.getParent())) {
            assertThat(scripts.filter(script -> script.toString().endsWith(".sh")))
                    .isNotEmpty()
                    .allSatisfy(script -> assertThat(Files.readString(script)).as(script.toString()).doesNotContain("{#"));
        }
    }

    private void writeCert(String serial, String ownerService, boolean revoked, String notAfter) throws IOException {
        Files.writeString(fixtureDir.resolve("show." + serial), String.join("\n",
                "  Serial number: " + serial,
                "  Issuer: CN=Certificate Authority,O=EXAMPLE.SITE",
                "  Not Before: Mon Dec 07 15:53:46 2026 UTC",
                "  Not After: " + notAfter,
                "  Fingerprint (SHA1): 00:11:22",
                "  Revoked: " + (revoked ? "True" : "False"),
                "  Owner service: " + ownerService,
                ""));
    }

    private void writeFind(String... serials) throws IOException {
        Files.writeString(fixtureDir.resolve("find"), String.join("\n", serials) + "\n");
    }

    private void writeFailure(String serial, int exitCode, String error) throws IOException {
        writeExitCode(serial, exitCode);
        Files.writeString(fixtureDir.resolve("show." + serial + ".err"), error + "\n");
    }

    private void writeExitCode(String serial, int exitCode) throws IOException {
        Files.writeString(fixtureDir.resolve("show." + serial + ".exit"), String.valueOf(exitCode));
    }

    private List<String> revokeCalls() throws IOException {
        Path log = fixtureDir.resolve("revoke.log");
        return Files.exists(log) ? Files.readAllLines(log) : List.of();
    }

    private static String owner() {
        return PRINCIPAL + "@EXAMPLE.SITE";
    }

    private static String future() {
        return ZonedDateTime.now(ZoneOffset.UTC).plusYears(5).format(IPA_DATE);
    }

    private static String past() {
        return ZonedDateTime.now(ZoneOffset.UTC).minusYears(5).format(IPA_DATE);
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private ScriptResult run(String commands) throws IOException, InterruptedException {
        assertThat(HELPER).exists();
        File stdoutFile = fixtureDir.resolve("script.stdout").toFile();
        File stderrFile = fixtureDir.resolve("script.stderr").toFile();
        String script = "set -e -u; PGSQL_PRINCIPAL=" + PRINCIPAL + "; source '" + HELPER.toAbsolutePath() + "'; " + commands;
        ProcessBuilder processBuilder = new ProcessBuilder("bash", "-c", script);
        processBuilder.environment().put("PATH", binDir + File.pathSeparator + System.getenv("PATH"));
        processBuilder.environment().put("STUB_FIXTURES", fixtureDir.toAbsolutePath().toString());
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

    private record ScriptResult(int exitCode, String stdout, String stderr) {
    }
}
