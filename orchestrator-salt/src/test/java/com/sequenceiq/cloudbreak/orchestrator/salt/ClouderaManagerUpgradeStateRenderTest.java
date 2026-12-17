package com.sequenceiq.cloudbreak.orchestrator.salt;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.yaml.snakeyaml.Yaml;

import com.hubspot.jinjava.Jinjava;
import com.hubspot.jinjava.interpret.RenderResult;
import com.sequenceiq.cloudbreak.util.FileReaderUtils;

class ClouderaManagerUpgradeStateRenderTest {

    private static final String AGENT_STATE_PATH = "salt/salt/cloudera/agent/upgrade.sls";

    private static final String SERVER_STATE_PATH = "salt/salt/cloudera/manager/upgrade.sls";

    private static final String SETTINGS_IMPORT_PATTERN = "(?m)^\\{%-? from .*$\\R";

    private static final String PILLAR_GET_PATTERN = "salt\\['pillar\\.get'\\]\\('([^']*)'(?:,[^)]*)?\\)";

    private static final String VERSION = "7.13.1.1500";

    private static final String BUILD_NUMBER = "85241105";

    private static final String CM_VERSION = VERSION + '-' + BUILD_NUMBER;

    private static final int RHEL8 = 8;

    private static final String DAEMONS_PACKAGE = "cloudera-manager-daemons";

    private static Stream<Arguments> upgradeStates() {
        return Stream.of(
                Arguments.of(AGENT_STATE_PATH, "upgrade-cloudera-agent", "cloudera-manager-agent"),
                Arguments.of(SERVER_STATE_PATH, "upgrade-cloudera-server", "cloudera-manager-server"));
    }

    private static Stream<Arguments> upgradeStatesPerOs() {
        return upgradeStates().flatMap(state -> Stream.of(8, 9)
                .map(osMajorRelease -> Arguments.of(state.get()[0], state.get()[1], state.get()[2], osMajorRelease)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("upgradeStates")
    @DisplayName("Uses pkg.installed, because pkg.latest silently reports up-to-date when the repository is unreachable")
    void testPackagesAreInstalledInsteadOfUpgradedToLatest(String statePath, String stateId) throws IOException {
        Map<String, Object> state = renderState(statePath, stateId, RHEL8);

        assertThat(state).containsKey("pkg.installed").doesNotContainKey("pkg.latest");
    }

    @ParameterizedTest(name = "{0} on el{3}")
    @MethodSource("upgradeStatesPerOs")
    @DisplayName("Pins the packages to the full version-release that dnf matches, like the download in cloudera/repo/upgrade-preparation.sls")
    void testPackagesArePinnedToTheFullTargetVersionRelease(String statePath, String stateId, String mainPackage, int osMajorRelease) throws IOException {
        Map<String, Object> arguments = pkgInstalledArguments(renderState(statePath, stateId, osMajorRelease));

        String versionRelease = CM_VERSION + ".el" + osMajorRelease;
        assertThat(arguments.get("pkgs")).isEqualTo(List.of(Map.of(mainPackage, versionRelease), Map.of(DAEMONS_PACKAGE, versionRelease)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("upgradeStates")
    @DisplayName("Installs from the refreshed target Cloudera Manager repository and fails hard")
    void testPackagesAreInstalledFromTheTargetRepository(String statePath, String stateId) throws IOException {
        Map<String, Object> arguments = pkgInstalledArguments(renderState(statePath, stateId, RHEL8));

        assertThat(arguments.get("fromrepo")).isEqualTo("cloudera-manager-" + CM_VERSION);
        assertThat(arguments.get("refresh")).isEqualTo(true);
        assertThat(arguments.get("failhard")).isEqualTo(true);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("upgradeStates")
    @DisplayName("Has no version argument, because Salt ignores it when pkgs is given")
    void testStateHasNoVersionArgumentNextToPkgs(String statePath, String stateId) throws IOException {
        Map<String, Object> arguments = pkgInstalledArguments(renderState(statePath, stateId, RHEL8));

        assertThat(arguments).doesNotContainKey("version");
    }

    private Map<String, Object> pkgInstalledArguments(Map<String, Object> state) {
        Map<String, Object> arguments = new HashMap<>();
        ((List<Map<String, Object>>) state.get("pkg.installed")).forEach(arguments::putAll);
        return arguments;
    }

    private Map<String, Object> renderState(String statePath, String stateId, int osMajorRelease) throws IOException {
        String template = replaceSaltRuntimeCallsWithMapLookups(FileReaderUtils.readFileFromClasspath(statePath));
        Map<String, Object> pillar = new HashMap<>();
        pillar.put("cloudera-manager:repo:version", VERSION);
        pillar.put("cloudera-manager:repo:buildNumber", BUILD_NUMBER);
        pillar.put("cloudera-manager:upgrade:parcels_to_keep", List.of());
        pillar.put("cloudera-manager:settings:deterministic_uid_gid", false);

        RenderResult renderResult = new Jinjava().renderForResult(template, Map.of("pillar", pillar, "grains", Map.of("osmajorrelease", osMajorRelease)));

        assertThat(renderResult.getErrors()).as("Jinja rendering failed for %s", statePath).isEmpty();
        Map<String, Object> states = new Yaml().load(renderResult.getOutput());
        return (Map<String, Object>) states.get(stateId);
    }

    private String replaceSaltRuntimeCallsWithMapLookups(String template) {
        return template
                .replaceAll(SETTINGS_IMPORT_PATTERN, "")
                .replaceAll(PILLAR_GET_PATTERN, "pillar['$1']");
    }
}
