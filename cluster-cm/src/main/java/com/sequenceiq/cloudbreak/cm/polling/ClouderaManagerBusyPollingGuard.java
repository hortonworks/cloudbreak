package com.sequenceiq.cloudbreak.cm.polling;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.cloudera.api.swagger.client.ApiException;
import com.sequenceiq.cloudbreak.cluster.service.ClusterManagerHostCommandExecutor;
import com.sequenceiq.cloudbreak.cluster.status.ClusterManagerServerProcessState;
import com.sequenceiq.cloudbreak.dto.StackDtoDelegate;

@Component
public class ClouderaManagerBusyPollingGuard {

    // Keep in sync with CmdRunSaltResponse#CM_SERVER_STATE_COMMAND in mock-infrastructure
    private static final String CM_SERVER_STATE_COMMAND = "systemctl show -p ActiveState -p MainPID cloudera-scm-server";

    private static final Logger LOGGER = LoggerFactory.getLogger(ClouderaManagerBusyPollingGuard.class);

    private static final String ACTIVE_STATE = "ActiveState";

    private static final String MAIN_PID = "MainPID";

    private static final String KEY_VALUE_SEPARATOR = "=";

    @Inject
    private ClusterManagerHostCommandExecutor clusterManagerHostCommandExecutor;

    @Value("${cb.cm.poll.busy.max.minutes:60}")
    private long maxBusyMinutes;

    public Optional<ClusterManagerServerProcessState> probe(StackDtoDelegate stack) {
        try {
            Optional<ClusterManagerServerProcessState> processState = clusterManagerHostCommandExecutor.runOnClusterManagerHost(stack, CM_SERVER_STATE_COMMAND)
                    .flatMap(this::parse);
            LOGGER.info("Cloudera Manager server process state: {}", processState.map(Object::toString).orElse("unknown"));
            return processState;
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to check the Cloudera Manager server process on its host.", e);
            return Optional.empty();
        }
    }

    public boolean isBusyButRunning(StackDtoDelegate stack, ApiException e) {
        if (e.getCode() == HttpStatus.GATEWAY_TIMEOUT.value() && probe(stack).map(ClusterManagerServerProcessState::isRunning).orElse(false)) {
            LOGGER.warn("Cloudera Manager did not respond in time (Gateway Timeout), but its server process is running, so it is considered running.", e);
            return true;
        } else {
            return false;
        }
    }

    public Optional<Duration> getMaxBusyDuration() {
        return maxBusyMinutes > 0 ? Optional.of(Duration.ofMinutes(maxBusyMinutes)) : Optional.empty();
    }

    private Optional<ClusterManagerServerProcessState> parse(String commandOutput) {
        Map<String, String> properties = commandOutput.lines()
                .map(String::strip)
                .filter(line -> line.contains(KEY_VALUE_SEPARATOR))
                .collect(Collectors.toMap(line -> StringUtils.substringBefore(line, KEY_VALUE_SEPARATOR),
                        line -> StringUtils.substringAfter(line, KEY_VALUE_SEPARATOR), (first, second) -> first));
        String activeState = properties.get(ACTIVE_STATE);
        if (StringUtils.isBlank(activeState)) {
            LOGGER.debug("Unexpected output of the Cloudera Manager server state command: {}", commandOutput);
            return Optional.empty();
        } else {
            return Optional.of(new ClusterManagerServerProcessState(activeState, properties.get(MAIN_PID)));
        }
    }
}
