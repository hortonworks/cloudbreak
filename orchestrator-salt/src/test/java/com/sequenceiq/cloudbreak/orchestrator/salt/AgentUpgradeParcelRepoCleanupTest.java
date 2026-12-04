package com.sequenceiq.cloudbreak.orchestrator.salt;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.yaml.snakeyaml.Yaml;

import com.hubspot.jinjava.Jinjava;
import com.hubspot.jinjava.interpret.RenderResult;
import com.sequenceiq.cloudbreak.util.FileReaderUtils;

class AgentUpgradeParcelRepoCleanupTest {

    private static final String STATE_PATH = "salt/salt/cloudera/agent/upgrade.sls";

    private static final String STATE_ID = "empty_the_parcel_files_in_parcel_repo";

    private static final String PARCEL_REPO = "/opt/cloudera/parcel-repo";

    private static final String SETTINGS_IMPORT_PATTERN = "(?m)^\\{%-? from .*$\\R";

    private static final String PILLAR_GET_PATTERN = "salt\\['pillar\\.get'\\]\\('([^']*)'(?:,[^)]*)?\\)";

    private static final String PARCELS_TO_KEEP_KEY = "cloudera-manager:upgrade:parcels_to_keep";

    private static final String ORIGINAL_COMMAND = "find /opt/cloudera/parcel-repo -name \"*.parcel\" | while read file; do :>$file; done";

    private static final String TARGET_CDH = "CDH-7.3.5-1.cdh7.3.5.p0.85455666";

    @TempDir
    private Path tempDir;

    @Test
    void testCommandIsUnchangedWithoutParcelsToKeep() throws IOException {
        assertThat(renderCommand(null)).isEqualTo(ORIGINAL_COMMAND);
        assertThat(renderCommand(List.of())).isEqualTo(ORIGINAL_COMMAND);
    }

    @Test
    void testOnlyTheExactTargetParcelsAreKept() throws Exception {
        Path parcelRepo = Files.createDirectory(tempDir.resolve("parcel-repo"));
        List<String> kept = List.of(
                TARGET_CDH + "-el9.parcel",
                TARGET_CDH + "-el9.aarch64le.parcel",
                "SPARK3-3.5.4.7.3.5.0-167-el9.parcel",
                TARGET_CDH + "-el9.parcel.sha");
        List<String> emptied = List.of(
                "CDH-7.3.3-1.cdh7.3.3.p0.84928234-el9.parcel",
                "CDH-7.3.5-1.cdh7.3.5.p0.85455666-1.p0.123-el9.parcel",
                "SPARK-3.5.4.7.3.5.0-167-el9.parcel");
        for (String file : kept) {
            Files.writeString(parcelRepo.resolve(file), "content");
        }
        for (String file : emptied) {
            Files.writeString(parcelRepo.resolve(file), "content");
        }

        String command = renderCommand(List.of(TARGET_CDH, "SPARK3-3.5.4.7.3.5.0-167"));
        runBash(command.replace(PARCEL_REPO, parcelRepo.toString()));

        for (String file : kept) {
            assertThat(Files.size(parcelRepo.resolve(file))).as("%s should be kept", file).isPositive();
        }
        for (String file : emptied) {
            assertThat(Files.size(parcelRepo.resolve(file))).as("%s should be emptied", file).isZero();
        }
    }

    private String renderCommand(List<String> parcelsToKeep) throws IOException {
        // salt's pillar.get and the settings.sls import need the salt runtime, the pillar values are looked up from a map instead
        String template = FileReaderUtils.readFileFromClasspath(STATE_PATH)
                .replaceAll(SETTINGS_IMPORT_PATTERN, "")
                .replaceAll(PILLAR_GET_PATTERN, "pillar['$1']");
        Map<String, Object> pillar = new HashMap<>();
        pillar.put("cloudera-manager:repo:version", "7.13.5.0");
        pillar.put("cloudera-manager:repo:buildNumber", "85485902");
        pillar.put(PARCELS_TO_KEEP_KEY, parcelsToKeep);

        RenderResult renderResult = new Jinjava().renderForResult(template, Map.of("pillar", pillar));

        assertThat(renderResult.getErrors()).as("Jinja rendering failed for %s", STATE_PATH).isEmpty();
        Map<String, Object> state = new Yaml().load(renderResult.getOutput());
        List<Map<String, Object>> cmdRun = (List<Map<String, Object>>) ((Map<String, Object>) state.get(STATE_ID)).get("cmd.run");
        return cmdRun.stream()
                .filter(argument -> argument.containsKey("name"))
                .map(argument -> (String) argument.get("name"))
                .findFirst()
                .orElseThrow();
    }

    private void runBash(String command) throws Exception {
        Process process = new ProcessBuilder("bash", "-c", command).redirectErrorStream(true).start();
        boolean finished = process.waitFor(30, TimeUnit.SECONDS);
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(finished).as("command did not finish: %s", output).isTrue();
        assertThat(process.exitValue()).as("command failed: %s", output).isZero();
    }
}
