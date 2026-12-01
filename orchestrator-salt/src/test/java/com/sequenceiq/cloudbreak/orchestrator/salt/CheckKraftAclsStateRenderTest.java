package com.sequenceiq.cloudbreak.orchestrator.salt;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.yaml.snakeyaml.Yaml;

import com.hubspot.jinjava.Jinjava;
import com.hubspot.jinjava.interpret.RenderResult;
import com.sequenceiq.cloudbreak.util.FileReaderUtils;

class CheckKraftAclsStateRenderTest {

    private static final String STATE_PATH = "salt/salt/kafka/check-kraft-acls.sls";

    private static final String SETTINGS_IMPORT_PATTERN = "(?m)^\\{%-? from .*$\\R";

    @ParameterizedTest(name = "autotls_enabled={0} -> AUTO_TLS_ENABLED={1}")
    @MethodSource("autoTlsParameters")
    void testAutoTlsEnabledIsPassedToTheScript(Object autoTlsEnabled, String expectedEnvValue) throws IOException {
        Map<String, Object> state = render(autoTlsEnabled);

        List<Map<String, Object>> cmdRun = (List<Map<String, Object>>) ((Map<String, Object>) state.get("check_kraft_acls")).get("cmd.run");
        assertThat(cmdRun).contains(Map.of("name", "/opt/salt/scripts/check_kraft_acls.sh"));
        List<Map<String, Object>> env = cmdRun.stream()
                .filter(argument -> argument.containsKey("env"))
                .map(argument -> (List<Map<String, Object>>) argument.get("env"))
                .findFirst()
                .orElseThrow();
        assertThat(env).containsExactly(Map.of("AUTO_TLS_ENABLED", expectedEnvValue));
    }

    static Stream<Arguments> autoTlsParameters() {
        return Stream.of(
                Arguments.of(true, "true"),
                Arguments.of(false, "false"),
                Arguments.of(null, "false")
        );
    }

    private Map<String, Object> render(Object autoTlsEnabled) throws IOException {
        // the settings.sls import resolves the pillars through the salt runtime, the context it builds is provided directly instead
        String template = FileReaderUtils.readFileFromClasspath(STATE_PATH).replaceAll(SETTINGS_IMPORT_PATTERN, "");
        Map<String, Object> communication = new HashMap<>();
        communication.put("autotls_enabled", autoTlsEnabled);

        RenderResult renderResult = new Jinjava().renderForResult(template, Map.of("cloudera_manager", Map.of("communication", communication)));

        assertThat(renderResult.getErrors()).as("Jinja rendering failed for %s", STATE_PATH).isEmpty();
        return new Yaml().load(renderResult.getOutput());
    }
}
