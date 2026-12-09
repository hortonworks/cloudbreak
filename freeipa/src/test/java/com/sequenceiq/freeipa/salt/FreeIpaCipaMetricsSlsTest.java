package com.sequenceiq.freeipa.salt;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import com.hubspot.jinjava.Jinjava;
import com.hubspot.jinjava.interpret.RenderResult;
import com.sequenceiq.cloudbreak.util.FileReaderUtils;

class FreeIpaCipaMetricsSlsTest {

    private static final String SLS_PATH = "freeipa-salt/salt/monitoring/textfiles/freeipa.sls";

    private static final String PATCHED_MAIN_PATH = "freeipa-salt/salt/monitoring/scripts/checkipaconsistency_main.py";

    private static final String CIPA_PACKAGE_DIR_PATTERN = "(?m)^\\{%- set cipa_package_dir = .*$";

    private static final String VENV_PACKAGE_DIR = "/opt/cipa_venv/lib/python3.9/site-packages/checkipaconsistency";

    private static final String PATCH_STATE = "patch_cipa_metrics_output";

    @Test
    void patchesStockCipaInVirtualenvWithMetricsOutput() throws IOException {
        Map<String, Object> patch = stateArguments(render(VENV_PACKAGE_DIR), PATCH_STATE, "file.managed");

        assertThat(patch)
                .containsEntry("name", VENV_PACKAGE_DIR + "/main.py")
                .containsEntry("source", "salt://monitoring/scripts/checkipaconsistency_main.py")
                .containsEntry("mode", 644)
                .containsEntry("onlyif", "grep -q '\"2.7.10\"' " + VENV_PACKAGE_DIR + "/__version__.py")
                .containsEntry("unless", "grep -q -- '--output' " + VENV_PACKAGE_DIR + "/main.py");
    }

    @Test
    void doesNotPatchWhenCipaIsNotInstalledInVirtualenv() throws IOException {
        Map<String, Object> states = render("");

        assertThat(states)
                .doesNotContainKey(PATCH_STATE)
                .containsKeys("/var/lib/node_exporter/scripts/cipa.py", "cipa_metrics_cron");
    }

    @Test
    void shippedMainIsSkippedByThePatchGuardOnceApplied() throws IOException {
        String patchedMain = FileReaderUtils.readFileFromClasspath(PATCHED_MAIN_PATH);

        assertThat(patchedMain)
                .contains("'--output'")
                .contains("def _print_metrics(self):");
    }

    private Map<String, Object> render(String cipaPackageDir) throws IOException {
        // the package dir is looked up by the salt runtime on the minion, it is provided as a literal instead
        String template = FileReaderUtils.readFileFromClasspath(SLS_PATH)
                .replaceAll(CIPA_PACKAGE_DIR_PATTERN, "{%- set cipa_package_dir = '" + cipaPackageDir + "' %}");

        RenderResult renderResult = new Jinjava().renderForResult(template, Map.of());

        assertThat(renderResult.getErrors()).as("Jinja rendering errors for %s", SLS_PATH).isEmpty();
        Map<String, Object> states = new Yaml().load(renderResult.getOutput());
        return states == null ? Map.of() : states;
    }

    private Map<String, Object> stateArguments(Map<String, Object> states, String stateId, String function) {
        Map<String, List<Map<String, Object>>> functions = (Map<String, List<Map<String, Object>>>) states.get(stateId);
        assertThat(functions).as("State %s is missing: %s", stateId, states.keySet()).isNotNull();
        List<Map<String, Object>> arguments = functions.get(function);
        assertThat(arguments).as("State %s should use %s: %s", stateId, function, functions.keySet()).isNotNull();
        Map<String, Object> result = new HashMap<>();
        arguments.forEach(result::putAll);
        return result;
    }
}
