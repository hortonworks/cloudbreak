package com.sequenceiq.cloudbreak.orchestrator.salt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import com.hubspot.jinjava.Jinjava;
import com.hubspot.jinjava.interpret.RenderResult;
import com.sequenceiq.cloudbreak.util.FileReaderUtils;

/**
 * Renders cloudera/csd/csd-downloader.sh with Jinjava from a pillar map (salt's pillar.get is replaced by a map lookup) and executes it with a
 * stubbed curl. The hardcoded CSD directory and log file of the script are redirected into temporary directories.
 * The curl stub writes the output file of '-o', or basename(URL) in the working directory for '-O'. It serves the jar built by the test
 * (jar.FILENAME), and its behaviour per file comes from the fixture file mode.FILENAME: missing or 'ok' writes the complete jar and exits 0,
 * '404' writes nothing and exits 22 like 'curl --fail' on an HTTP error, 'truncated' writes the first bytes of the jar and exits 18 like curl
 * when the connection is closed mid-transfer, 'html' writes an HTML page and exits 0 like a proxy answering 200, 'complete-then-error' writes the
 * complete jar and exits 18 like curl when the connection drops after the last byte. Every call is recorded with its arguments, one line per
 * call, in curl-calls.log.
 * The script uses bash 4 features ('|&', associative arrays), so the tests are skipped when the bash on the PATH is older (macOS /bin/bash).
 */
@EnabledOnOs({OS.LINUX, OS.MAC})
class CsdDownloaderScriptTest {

    private static final String SCRIPT_PATH = "salt/salt/cloudera/csd/csd-downloader.sh";

    private static final String CSD_DIR = "/opt/cloudera/csd";

    private static final String LOG_FILE = "/var/log/csd_downloader.log";

    private static final String PILLAR_GET_PATTERN = "salt\\['pillar\\.get'\\]\\('([^']*)'(?:,[^)]*)?\\)";

    private static final String OLD_FLINK_CSD = "FLINK-1.19.1-csadh1.12.0.300.jar";

    private static final String OLD_SSB_CSD = "SQL_STREAM_BUILDER-1.19.1-csadh1.12.0.300.jar";

    private static final String NEW_FLINK_CSD = "FLINK-1.20.1-csa1.16.1.0.jar";

    private static final String NEW_SSB_CSD = "SQL_STREAM_BUILDER-1.20.1-csa1.16.1.0.jar";

    private static final String ARCHIVE_BASE_URL = "https://archive.cloudera.com/p/csa/1.16.1.0/csd/";

    private static final String MIRROR_BASE_URL = "https://mirror.example.com/csa/1.16.1.0/csd/";

    private static final String PROXY_HOST = "proxy.example.com";

    private static final int PROXY_PORT = 3128;

    private static final String PROXY_USER = "proxyuser";

    private static final String PROXY_PASSWORD = "proxypassword";

    private static final String PAYWALL_USER = "paywalluser";

    private static final String PAYWALL_PASSWORD = "paywallpassword";

    private static final String STUB_CURL = """
            #!/usr/bin/env bash
            url="${*: -1}"
            file="$(basename "$url")"
            out="$file"
            CALL="$*"
            while [ $# -gt 0 ]; do
                if [ "$1" = "-o" ]; then out="$2"; fi
                shift
            done
            echo "${CALL}" >> "$STUB_FIXTURES/curl-calls.log"
            mode=ok
            if [ -f "$STUB_FIXTURES/mode.$file" ]; then mode="$(cat "$STUB_FIXTURES/mode.$file")"; fi
            case "$mode" in
                ok)
                    cp "$STUB_FIXTURES/jar.$file" "$out"
                    exit 0;;
                404)
                    echo "curl: (22) The requested URL returned error: 404" >&2
                    exit 22;;
                truncated)
                    head -c 64 "$STUB_FIXTURES/jar.$file" > "$out"
                    echo "curl: (18) transfer closed with outstanding read data remaining" >&2
                    exit 18;;
                html)
                    echo "<html><body>Access denied</body></html>" > "$out"
                    exit 0;;
                complete-then-error)
                    cp "$STUB_FIXTURES/jar.$file" "$out"
                    echo "curl: (18) transfer closed with outstanding read data remaining" >&2
                    exit 18;;
            esac
            """;

    @TempDir
    Path binDir;

    @TempDir
    Path fixtureDir;

    @TempDir
    Path csdDir;

    @TempDir
    Path scriptDir;

    @BeforeAll
    static void requireBash4() throws IOException, InterruptedException {
        Process process = new ProcessBuilder("bash", "-c", "echo ${BASH_VERSINFO[0]}").redirectErrorStream(true).start();
        assertThat(process.waitFor(10, TimeUnit.SECONDS)).as("bash did not report its version").isTrue();
        String major = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        assumeTrue(major.matches("\\d+") && Integer.parseInt(major) >= 4, "csd-downloader.sh needs bash 4 or newer, the bash on the PATH is " + major);
    }

    @BeforeEach
    void setUp() throws IOException {
        Path stub = binDir.resolve("curl");
        Files.writeString(stub, STUB_CURL, StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(stub, PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.writeString(csdDir.resolve(OLD_FLINK_CSD), "old");
        Files.writeString(csdDir.resolve(OLD_SSB_CSD), "old");
        writeJar(fixtureDir.resolve("jar." + NEW_FLINK_CSD), NEW_FLINK_CSD);
        writeJar(fixtureDir.resolve("jar." + NEW_SSB_CSD), NEW_SSB_CSD);
    }

    @Test
    void testNewCsdsReplaceTheOldOnes() throws Exception {
        ScriptResult result = run(render(pillar(List.of(archiveUrl(NEW_FLINK_CSD), archiveUrl(NEW_SSB_CSD)), false)));

        assertThat(result.exitCode()).as(result.toString()).isZero();
        assertThat(csdFiles()).containsExactlyInAnyOrder(NEW_FLINK_CSD, NEW_SSB_CSD);
        assertThat(csdDir.resolve(NEW_FLINK_CSD)).hasSameBinaryContentAs(jarFixture(NEW_FLINK_CSD));
        assertThat(csdDir.resolve(NEW_SSB_CSD)).hasSameBinaryContentAs(jarFixture(NEW_SSB_CSD));
        assertThat(downloadDirsLeftBehind()).isEmpty();
    }

    @Test
    void testUpgradePreparationDownloadsTheNewCsdsAndDeletesNothing() throws Exception {
        ScriptResult result = run(render(pillar(List.of(archiveUrl(NEW_FLINK_CSD), archiveUrl(NEW_SSB_CSD)), true)));

        assertThat(result.exitCode()).as(result.toString()).isZero();
        assertThat(csdFiles()).containsExactlyInAnyOrder(OLD_FLINK_CSD, OLD_SSB_CSD, NEW_FLINK_CSD, NEW_SSB_CSD);
    }

    @Test
    void testFailedDownloadFailsTheScriptAndKeepsTheOldCsds() throws Exception {
        curlMode(NEW_SSB_CSD, "404");

        ScriptResult result = run(render(pillar(List.of(archiveUrl(NEW_FLINK_CSD), archiveUrl(NEW_SSB_CSD)), false)));

        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(result.exitCode()).as("a failed CSD download must fail the salt state: %s", result).isNotZero();
        softly.assertThat(csdFiles()).as("the old CSDs must stay, otherwise CM has no handler for the service after its restart")
                .containsExactlyInAnyOrder(OLD_FLINK_CSD, OLD_SSB_CSD, NEW_FLINK_CSD);
        softly.assertThat(downloadDirsLeftBehind()).as("temporary download directories").isEmpty();
        softly.assertAll();
    }

    @Test
    void testFailedDownloadFailsTheScriptInUpgradePreparation() throws Exception {
        curlMode(NEW_SSB_CSD, "404");

        ScriptResult result = run(render(pillar(List.of(archiveUrl(NEW_FLINK_CSD), archiveUrl(NEW_SSB_CSD)), true)));

        assertThat(result.exitCode()).as("a failed CSD download must fail the upgrade preparation: %s", result).isNotZero();
        assertThat(csdFiles()).contains(OLD_FLINK_CSD, OLD_SSB_CSD);
    }

    @Test
    void testTruncatedDownloadIsNotTreatedAsPresentOnTheNextRun() throws Exception {
        Path script = render(pillar(List.of(archiveUrl(NEW_FLINK_CSD), archiveUrl(NEW_SSB_CSD)), false));
        curlMode(NEW_SSB_CSD, "truncated");
        ScriptResult firstRun = run(script);
        List<String> csdFilesAfterFirstRun = csdFiles();
        curlMode(NEW_SSB_CSD, "ok");
        ScriptResult secondRun = run(script);

        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(firstRun.exitCode()).as("a truncated CSD download must fail the salt state: %s", firstRun).isNotZero();
        softly.assertThat(csdFilesAfterFirstRun).as("a truncated download must never show up in the CSD directory").doesNotContain(NEW_SSB_CSD);
        softly.assertThat(secondRun.exitCode()).as(secondRun.toString()).isZero();
        softly.assertThat(curlCalls(NEW_SSB_CSD)).as("the truncated CSD must be downloaded again on the next run").hasSize(2);
        softly.assertThat(curlCalls(NEW_FLINK_CSD)).as("a complete CSD must not be downloaded again").hasSize(1);
        softly.assertThat(csdDir.resolve(NEW_SSB_CSD)).as("the CSD must be complete after the next run").hasSameBinaryContentAs(jarFixture(NEW_SSB_CSD));
        softly.assertAll();
    }

    @Test
    void testIncompleteCsdLeftByAnEarlierRunIsDownloadedAgain() throws Exception {
        // what the earlier version of the script left behind after a truncated download
        Files.write(csdDir.resolve(NEW_SSB_CSD), Arrays.copyOf(Files.readAllBytes(jarFixture(NEW_SSB_CSD)), 64));

        ScriptResult result = run(render(pillar(List.of(archiveUrl(NEW_FLINK_CSD), archiveUrl(NEW_SSB_CSD)), false)));

        assertThat(result.exitCode()).as(result.toString()).isZero();
        assertThat(curlCalls(NEW_SSB_CSD)).hasSize(1);
        assertThat(csdDir.resolve(NEW_SSB_CSD)).hasSameBinaryContentAs(jarFixture(NEW_SSB_CSD));
    }

    @Test
    void testNonJarResponseFailsTheScriptAndKeepsTheOldCsds() throws Exception {
        curlMode(NEW_SSB_CSD, "html");

        ScriptResult result = run(render(pillar(List.of(archiveUrl(NEW_FLINK_CSD), archiveUrl(NEW_SSB_CSD)), false)));

        assertThat(result.exitCode()).as(result.toString()).isNotZero();
        assertThat(csdFiles()).containsExactlyInAnyOrder(OLD_FLINK_CSD, OLD_SSB_CSD, NEW_FLINK_CSD);
    }

    @Test
    void testCurlErrorFailsTheScriptEvenWhenTheFileLooksComplete() throws Exception {
        curlMode(NEW_SSB_CSD, "complete-then-error");

        ScriptResult result = run(render(pillar(List.of(archiveUrl(NEW_FLINK_CSD), archiveUrl(NEW_SSB_CSD)), false)));

        assertThat(result.exitCode()).as(result.toString()).isNotZero();
        assertThat(csdFiles()).containsExactlyInAnyOrder(OLD_FLINK_CSD, OLD_SSB_CSD, NEW_FLINK_CSD);
    }

    @Test
    void testProxyArgumentsArePassedToEveryCurlCall() throws Exception {
        Map<String, Object> pillar = pillar(List.of(archiveUrl(NEW_FLINK_CSD), mirrorUrl(NEW_SSB_CSD)), false);
        addProxy(pillar);

        ScriptResult result = run(render(pillar));

        assertThat(result.exitCode()).as(result.toString()).isZero();
        assertThat(curlCalls()).hasSize(2).allSatisfy(call -> assertThat(call)
                .contains("-x http://" + PROXY_HOST + ":" + PROXY_PORT)
                .contains("--proxy-user " + PROXY_USER + ":" + PROXY_PASSWORD));
    }

    @Test
    void testPaywallCredentialIsSentOnlyToArchiveClouderaCom() throws Exception {
        Map<String, Object> pillar = pillar(List.of(archiveUrl(NEW_FLINK_CSD), mirrorUrl(NEW_SSB_CSD)), false);
        pillar.put("cloudera-manager:paywall_username", PAYWALL_USER);
        pillar.put("cloudera-manager:paywall_password", PAYWALL_PASSWORD);

        ScriptResult result = run(render(pillar));

        assertThat(result.exitCode()).as(result.toString()).isZero();
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(curlCalls(NEW_FLINK_CSD)).singleElement().asString().contains("-u " + PAYWALL_USER + ":" + PAYWALL_PASSWORD);
        softly.assertThat(curlCalls(NEW_SSB_CSD)).as("internal repos reject the paywall header (CB-18515)")
                .singleElement().asString().doesNotContain("-u ").doesNotContain(PAYWALL_PASSWORD);
        softly.assertAll();
    }

    private Map<String, Object> pillar(List<String> csdUrls, boolean upgradePreparation) {
        Map<String, Object> pillar = new HashMap<>();
        pillar.put("cloudera-manager:csd-urls", csdUrls);
        pillar.put("cloudera-manager:upgrade-preparation", upgradePreparation);
        return pillar;
    }

    private void addProxy(Map<String, Object> pillar) {
        // pillar.get('proxy:...') is a map lookup here, while the script also reads the nested pillar['proxy'][...] values
        pillar.put("proxy:host", PROXY_HOST);
        pillar.put("proxy:password", PROXY_PASSWORD);
        pillar.put("proxy", Map.of("protocol", "http", "host", PROXY_HOST, "port", PROXY_PORT, "user", PROXY_USER, "password", PROXY_PASSWORD));
    }

    private Path render(Map<String, Object> pillar) throws IOException {
        String template = FileReaderUtils.readFileFromClasspath(SCRIPT_PATH).replaceAll(PILLAR_GET_PATTERN, "pillar['$1']");
        RenderResult renderResult = new Jinjava().renderForResult(template, Map.of("pillar", pillar));
        assertThat(renderResult.getErrors()).as("Jinja rendering failed for %s", SCRIPT_PATH).isEmpty();
        String script = renderResult.getOutput()
                .replace(CSD_DIR, csdDir.toString())
                .replace(LOG_FILE, scriptDir.resolve("csd_downloader.log").toString());
        Path scriptFile = scriptDir.resolve("csd-downloader.sh");
        Files.writeString(scriptFile, script, StandardCharsets.UTF_8);
        return scriptFile;
    }

    private ScriptResult run(Path script) throws IOException, InterruptedException {
        File stdoutFile = Files.createTempFile(fixtureDir, "script", ".stdout").toFile();
        File stderrFile = Files.createTempFile(fixtureDir, "script", ".stderr").toFile();
        ProcessBuilder processBuilder = new ProcessBuilder("bash", script.toString());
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

    private void curlMode(String fileName, String mode) throws IOException {
        Files.writeString(fixtureDir.resolve("mode." + fileName), mode);
    }

    private List<String> curlCalls() throws IOException {
        Path calls = fixtureDir.resolve("curl-calls.log");
        return Files.exists(calls) ? Files.readAllLines(calls) : List.of();
    }

    private List<String> curlCalls(String fileName) throws IOException {
        return curlCalls().stream().filter(call -> call.endsWith("/" + fileName)).toList();
    }

    private List<String> csdFiles() throws IOException {
        try (Stream<Path> files = Files.list(csdDir)) {
            return files.map(file -> file.getFileName().toString()).toList();
        }
    }

    private List<Path> downloadDirsLeftBehind() throws IOException {
        String prefix = csdDir.getFileName() + ".download.";
        try (Stream<Path> files = Files.list(csdDir.getParent())) {
            return files.filter(file -> file.getFileName().toString().startsWith(prefix)).toList();
        }
    }

    private Path jarFixture(String fileName) {
        return fixtureDir.resolve("jar." + fileName);
    }

    private static void writeJar(Path jar, String csdName) throws IOException {
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("descriptor/service.sdl"));
            out.write(("{\"name\": \"" + csdName + "\", \"description\": \"CSD fixture of CsdDownloaderScriptTest\"}").getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
    }

    private static String archiveUrl(String fileName) {
        return ARCHIVE_BASE_URL + fileName;
    }

    private static String mirrorUrl(String fileName) {
        return MIRROR_BASE_URL + fileName;
    }

    private record ScriptResult(int exitCode, String stdout, String stderr) {
    }
}
