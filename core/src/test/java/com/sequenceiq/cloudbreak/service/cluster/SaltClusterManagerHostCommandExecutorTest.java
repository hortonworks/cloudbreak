package com.sequenceiq.cloudbreak.service.cluster;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.dto.StackDtoDelegate;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorFailedException;
import com.sequenceiq.cloudbreak.orchestrator.host.HostOrchestrator;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.service.GatewayConfigService;
import com.sequenceiq.cloudbreak.service.retry.RetryType;

@ExtendWith(MockitoExtension.class)
class SaltClusterManagerHostCommandExecutorTest {

    private static final String COMMAND = "systemctl show --property=ActiveState cloudera-scm-server";

    private static final String HOSTNAME = "pgw.example.com";

    @Mock
    private GatewayConfigService gatewayConfigService;

    @Mock
    private HostOrchestrator hostOrchestrator;

    @Mock
    private StackDtoDelegate stack;

    @Mock
    private GatewayConfig gatewayConfig;

    @InjectMocks
    private SaltClusterManagerHostCommandExecutor underTest;

    @BeforeEach
    void setUp() {
        lenient().when(gatewayConfigService.getPrimaryGatewayConfig(stack)).thenReturn(gatewayConfig);
        lenient().when(gatewayConfig.getHostname()).thenReturn(HOSTNAME);
    }

    @Test
    void testRunsTheCommandOnThePrimaryGatewayWithoutRetryAndReturnsTheOutput() throws CloudbreakOrchestratorFailedException {
        when(hostOrchestrator.runCommandOnHosts(List.of(gatewayConfig), Set.of(HOSTNAME), COMMAND, RetryType.NO_RETRY))
                .thenReturn(Map.of(HOSTNAME, "ActiveState=active\nMainPID=1234"));

        Optional<String> result = underTest.runOnClusterManagerHost(stack, COMMAND);

        assertThat(result).contains("ActiveState=active\nMainPID=1234");
        verify(hostOrchestrator).runCommandOnHosts(List.of(gatewayConfig), Set.of(HOSTNAME), COMMAND, RetryType.NO_RETRY);
    }

    @Test
    void testEmptyIfTheResultHasNoOutputForTheHost() throws CloudbreakOrchestratorFailedException {
        when(hostOrchestrator.runCommandOnHosts(List.of(gatewayConfig), Set.of(HOSTNAME), COMMAND, RetryType.NO_RETRY))
                .thenReturn(Map.of("other.example.com", "ActiveState=active"));

        assertThat(underTest.runOnClusterManagerHost(stack, COMMAND)).isEmpty();
    }

    @Test
    void testEmptyIfTheResultIsEmpty() throws CloudbreakOrchestratorFailedException {
        when(hostOrchestrator.runCommandOnHosts(List.of(gatewayConfig), Set.of(HOSTNAME), COMMAND, RetryType.NO_RETRY)).thenReturn(Map.of());

        assertThat(underTest.runOnClusterManagerHost(stack, COMMAND)).isEmpty();
    }

    @ParameterizedTest(name = "output=''{0}''")
    @ValueSource(strings = {"", " ", "\n", " \t\r\n "})
    void testEmptyIfTheOutputIsBlank(String output) throws CloudbreakOrchestratorFailedException {
        when(hostOrchestrator.runCommandOnHosts(List.of(gatewayConfig), Set.of(HOSTNAME), COMMAND, RetryType.NO_RETRY))
                .thenReturn(Map.of(HOSTNAME, output));

        assertThat(underTest.runOnClusterManagerHost(stack, COMMAND)).isEmpty();
    }

    @Test
    void testEmptyIfTheGatewayConfigCannotBeResolved() {
        when(gatewayConfigService.getPrimaryGatewayConfig(stack)).thenThrow(new IllegalStateException("no gateway"));

        assertThat(underTest.runOnClusterManagerHost(stack, COMMAND)).isEmpty();

        verifyNoInteractions(hostOrchestrator);
    }

    @Test
    void testEmptyIfTheOrchestratorFails() throws CloudbreakOrchestratorFailedException {
        when(hostOrchestrator.runCommandOnHosts(any(), any(), anyString(), eq(RetryType.NO_RETRY)))
                .thenThrow(new CloudbreakOrchestratorFailedException("salt failed"));

        assertThat(underTest.runOnClusterManagerHost(stack, COMMAND)).isEmpty();
    }

    @Test
    void testEmptyIfTheOrchestratorThrowsRuntimeException() throws CloudbreakOrchestratorFailedException {
        when(hostOrchestrator.runCommandOnHosts(any(), any(), anyString(), eq(RetryType.NO_RETRY))).thenThrow(new IllegalStateException("boom"));

        assertThat(underTest.runOnClusterManagerHost(stack, COMMAND)).isEmpty();
    }
}
