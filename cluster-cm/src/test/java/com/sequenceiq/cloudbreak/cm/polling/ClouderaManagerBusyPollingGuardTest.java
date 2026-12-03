package com.sequenceiq.cloudbreak.cm.polling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.cloudera.api.swagger.client.ApiException;
import com.sequenceiq.cloudbreak.cluster.service.ClusterManagerHostCommandExecutor;
import com.sequenceiq.cloudbreak.cluster.status.ClusterManagerServerProcessState;
import com.sequenceiq.cloudbreak.domain.stack.Stack;

@ExtendWith(MockitoExtension.class)
class ClouderaManagerBusyPollingGuardTest {

    private static final String CM_SERVER_STATE_COMMAND = "systemctl show -p ActiveState -p MainPID cloudera-scm-server";

    private static final String MAX_BUSY_MINUTES_FIELD = "maxBusyMinutes";

    @Mock
    private ClusterManagerHostCommandExecutor clusterManagerHostCommandExecutor;

    @InjectMocks
    private ClouderaManagerBusyPollingGuard underTest;

    static Stream<Arguments> commandOutputs() {
        return Stream.of(
                Arguments.of("active", "ActiveState=active\nMainPID=1234", "active", "1234"),
                Arguments.of("inactive", "ActiveState=inactive\nMainPID=0", "inactive", "0"),
                Arguments.of("failed", "ActiveState=failed\nMainPID=0", "failed", "0"),
                Arguments.of("PID 0", "ActiveState=active\nMainPID=0", "active", "0"),
                Arguments.of("reversed order", "MainPID=42\nActiveState=active", "active", "42"),
                Arguments.of("extra whitespace", "\n  ActiveState=active  \n\t MainPID=1234 \n\n", "active", "1234"),
                Arguments.of("windows line endings", "ActiveState=active\r\nMainPID=1234\r\n", "active", "1234"),
                Arguments.of("unrelated lines", "Foo=bar\nActiveState=active\nsome text\nMainPID=7", "active", "7"),
                Arguments.of("duplicate keys, first wins", "ActiveState=active\nMainPID=1\nActiveState=failed\nMainPID=2", "active", "1"));
    }

    static Stream<Arguments> runningOutputs() {
        return Stream.of(
                Arguments.of("running", "ActiveState=active\nMainPID=1234", true),
                Arguments.of("inactive", "ActiveState=inactive\nMainPID=0", false),
                Arguments.of("failed", "ActiveState=failed\nMainPID=0", false),
                Arguments.of("PID 0", "ActiveState=active\nMainPID=0", false));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("commandOutputs")
    void testProbeParsesTheCommandOutput(String name, String output, String expectedActiveState, String expectedMainPid) {
        Stack stack = new Stack();
        when(clusterManagerHostCommandExecutor.runOnClusterManagerHost(stack, CM_SERVER_STATE_COMMAND))
                .thenReturn(Optional.of(output));

        Optional<ClusterManagerServerProcessState> result = underTest.probe(stack);

        assertThat(result).contains(new ClusterManagerServerProcessState(expectedActiveState, expectedMainPid));
        verify(clusterManagerHostCommandExecutor).runOnClusterManagerHost(stack, CM_SERVER_STATE_COMMAND);
    }

    @Test
    void testProbeWithoutMainPid() {
        Stack stack = new Stack();
        when(clusterManagerHostCommandExecutor.runOnClusterManagerHost(stack, CM_SERVER_STATE_COMMAND))
                .thenReturn(Optional.of("ActiveState=active"));

        Optional<ClusterManagerServerProcessState> result = underTest.probe(stack);

        assertThat(result).contains(new ClusterManagerServerProcessState("active", null));
        assertThat(result.get().isRunning()).isFalse();
    }

    @Test
    void testProbeWithBlankMainPidIsNotRunning() {
        Stack stack = new Stack();
        when(clusterManagerHostCommandExecutor.runOnClusterManagerHost(stack, CM_SERVER_STATE_COMMAND))
                .thenReturn(Optional.of("ActiveState=active\nMainPID="));

        Optional<ClusterManagerServerProcessState> result = underTest.probe(stack);

        assertThat(result).contains(new ClusterManagerServerProcessState("active", ""));
        assertThat(result.get().isRunning()).isFalse();
    }

    @ParameterizedTest(name = "output={0}")
    @ValueSource(strings = {"unexpected output", "MainPID=1234", "ActiveState=", "ActiveState=   \nMainPID=1234", "ActiveState"})
    void testProbeIsEmptyIfTheActiveStateIsMissingOrBlank(String output) {
        Stack stack = new Stack();
        when(clusterManagerHostCommandExecutor.runOnClusterManagerHost(stack, CM_SERVER_STATE_COMMAND))
                .thenReturn(Optional.of(output));

        assertThat(underTest.probe(stack)).isEmpty();
    }

    @Test
    void testProbeIsEmptyIfTheCommandHasNoOutput() {
        Stack stack = new Stack();
        when(clusterManagerHostCommandExecutor.runOnClusterManagerHost(stack, CM_SERVER_STATE_COMMAND))
                .thenReturn(Optional.empty());

        assertThat(underTest.probe(stack)).isEmpty();

        verify(clusterManagerHostCommandExecutor).runOnClusterManagerHost(stack, CM_SERVER_STATE_COMMAND);
    }

    @Test
    void testProbeIsEmptyIfTheExecutorThrows() {
        Stack stack = new Stack();
        when(clusterManagerHostCommandExecutor.runOnClusterManagerHost(stack, CM_SERVER_STATE_COMMAND))
                .thenThrow(new IllegalStateException("salt is down"));

        assertThat(underTest.probe(stack)).isEmpty();

        verify(clusterManagerHostCommandExecutor).runOnClusterManagerHost(stack, CM_SERVER_STATE_COMMAND);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("runningOutputs")
    void testIsBusyButRunningOnGatewayTimeout(String name, String output, boolean expected) {
        Stack stack = new Stack();
        when(clusterManagerHostCommandExecutor.runOnClusterManagerHost(stack, CM_SERVER_STATE_COMMAND))
                .thenReturn(Optional.of(output));

        assertThat(underTest.isBusyButRunning(stack, new ApiException(504, "Gateway Timeout"))).isEqualTo(expected);
    }

    @Test
    void testIsBusyButRunningIsFalseOnGatewayTimeoutIfTheCommandHasNoOutput() {
        Stack stack = new Stack();
        when(clusterManagerHostCommandExecutor.runOnClusterManagerHost(stack, CM_SERVER_STATE_COMMAND))
                .thenReturn(Optional.empty());

        assertThat(underTest.isBusyButRunning(stack, new ApiException(504, "Gateway Timeout"))).isFalse();
    }

    @Test
    void testIsBusyButRunningIsFalseOnGatewayTimeoutIfTheOutputIsUnexpected() {
        Stack stack = new Stack();
        when(clusterManagerHostCommandExecutor.runOnClusterManagerHost(stack, CM_SERVER_STATE_COMMAND))
                .thenReturn(Optional.of("unexpected output"));

        assertThat(underTest.isBusyButRunning(stack, new ApiException(504, "Gateway Timeout"))).isFalse();
    }

    @Test
    void testIsBusyButRunningIsFalseOnGatewayTimeoutIfTheExecutorThrows() {
        Stack stack = new Stack();
        when(clusterManagerHostCommandExecutor.runOnClusterManagerHost(stack, CM_SERVER_STATE_COMMAND))
                .thenThrow(new IllegalStateException("salt is down"));

        assertThat(underTest.isBusyButRunning(stack, new ApiException(504, "Gateway Timeout"))).isFalse();
    }

    @ParameterizedTest(name = "code={0}")
    @ValueSource(ints = {500, 502, 503, 0})
    void testIsBusyButRunningIsFalseAndTheProcessIsNotProbedIfNotGatewayTimeout(int code) {
        Stack stack = new Stack();

        assertThat(underTest.isBusyButRunning(stack, new ApiException(code, "error"))).isFalse();

        verifyNoInteractions(clusterManagerHostCommandExecutor);
    }

    @Test
    void testMaxBusyDurationIsTheConfiguredMinutes() {
        ReflectionTestUtils.setField(underTest, MAX_BUSY_MINUTES_FIELD, 1L);

        assertThat(underTest.getMaxBusyDuration()).contains(Duration.ofMinutes(1));
    }

    @ParameterizedTest(name = "maxBusyMinutes={0}")
    @ValueSource(longs = {0L, -1L, Long.MIN_VALUE})
    void testMaxBusyDurationIsEmptyIfNotPositive(long maxBusyMinutes) {
        ReflectionTestUtils.setField(underTest, MAX_BUSY_MINUTES_FIELD, maxBusyMinutes);

        assertThat(underTest.getMaxBusyDuration()).isEmpty();
    }
}
