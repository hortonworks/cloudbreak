package com.sequenceiq.cloudbreak.orchestrator.salt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.context.annotation.Import;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.retry.annotation.EnableRetry;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorFailedException;
import com.sequenceiq.cloudbreak.orchestrator.exception.OrchestratorDiagnosticsReportException;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.orchestrator.model.OrchestratorDiagnosticsResult;
import com.sequenceiq.cloudbreak.orchestrator.salt.client.SaltConnector;
import com.sequenceiq.cloudbreak.orchestrator.salt.grain.GrainUploader;
import com.sequenceiq.cloudbreak.orchestrator.salt.poller.SaltBootstrapFactory;
import com.sequenceiq.cloudbreak.orchestrator.salt.runner.SaltCommandRunner;
import com.sequenceiq.cloudbreak.orchestrator.salt.runner.SaltRunner;
import com.sequenceiq.cloudbreak.orchestrator.salt.states.SaltStateService;
import com.sequenceiq.cloudbreak.orchestrator.state.ExitCriteria;
import com.sequenceiq.cloudbreak.service.retry.Retry;
import com.sequenceiq.cloudbreak.util.CompressUtil;

/**
 * Proves with the real Spring Retry advisor that the diagnostics aspect wraps the retries: a failing {@link org.springframework.retry.annotation.Retryable}
 * method of the real {@link SaltOrchestrator} is retried as many times as configured, but diagnosed only once, after the last attempt, and the caller
 * gets the failure with the results. Methods without {@link SaltDiagnostics} are never diagnosed.
 */
@SpringJUnitConfig
@TestPropertySource(properties = {
        "cb.max.salt.new.service.retry=1",
        "cb.max.salt.new.service.leave.retry=1",
        "cb.max.salt.recipe.execution.retry=1"
})
class SaltOrchestratorDiagnosticsAspectRetryTest {

    private static final int MAX_ATTEMPTS = 5;

    private static final List<OrchestratorDiagnosticsResult> RESULTS = List.of(OrchestratorDiagnosticsResult.error("id", "message"));

    @Inject
    private SaltOrchestrator saltOrchestrator;

    @MockitoBean
    private SaltDiagnosticsService saltDiagnosticsService;

    @MockitoBean
    private SaltService saltService;

    @MockitoBean
    private SaltConnector saltConnector;

    @MockitoBean
    private SaltRunner saltRunner;

    @MockitoBean
    private SaltCommandRunner saltCommandRunner;

    @MockitoBean
    private GrainUploader grainUploader;

    @MockitoBean
    private Retry retry;

    @MockitoBean
    private ExitCriteria exitCriteria;

    @MockitoBean
    private CompressUtil compressUtil;

    @MockitoBean
    private SaltStateService saltStateService;

    @MockitoBean
    private SaltBootstrapFactory saltBootstrapFactory;

    @MockitoBean
    private SaltStateUploadFilter saltStateUploadFilter;

    @Test
    void failingAnnotatedRetryableMethodIsDiagnosedOnceAfterAllAttemptsAndTheCallerGetsTheResults() throws Exception {
        GatewayConfig gatewayConfig = mock(GatewayConfig.class);
        IllegalStateException failure = new IllegalStateException("status failed");
        when(saltService.createSaltConnector(gatewayConfig)).thenReturn(saltConnector);
        when(saltStateService.collectNodeStatus(saltConnector)).thenThrow(failure);
        when(saltDiagnosticsService.diagnose(eq("SaltOrchestrator.removeDeadSaltMinions"), anyList(), anyCollection(), any()))
                .thenReturn(RESULTS);

        CloudbreakOrchestratorFailedException thrown = assertThrows(CloudbreakOrchestratorFailedException.class,
                () -> saltOrchestrator.removeDeadSaltMinions(gatewayConfig, Set.of("fqdn")));

        verify(saltStateService, times(MAX_ATTEMPTS)).collectNodeStatus(saltConnector);
        verify(saltDiagnosticsService, times(1)).diagnose(eq("SaltOrchestrator.removeDeadSaltMinions"), eq(List.of(gatewayConfig)), eq(List.of()),
                any(CloudbreakOrchestratorFailedException.class));
        assertEquals(1, thrown.getSuppressed().length);
        assertInstanceOf(OrchestratorDiagnosticsReportException.class, thrown.getSuppressed()[0]);
        assertEquals("status failed", thrown.getMessage());
        assertSame(failure, thrown.getCause());
    }

    @Test
    void failingAnnotatedRetryableMethodWithoutResultsIsRethrownUnchanged() throws Exception {
        GatewayConfig gatewayConfig = mock(GatewayConfig.class);
        when(saltService.createSaltConnector(gatewayConfig)).thenReturn(saltConnector);
        when(saltStateService.collectNodeStatus(saltConnector)).thenThrow(new IllegalStateException("status failed"));
        when(saltDiagnosticsService.diagnose(anyString(), anyList(), anyCollection(), any())).thenReturn(List.of());

        CloudbreakOrchestratorFailedException thrown = assertThrows(CloudbreakOrchestratorFailedException.class,
                () -> saltOrchestrator.removeDeadSaltMinions(gatewayConfig, Set.of("fqdn")));

        verify(saltStateService, times(MAX_ATTEMPTS)).collectNodeStatus(saltConnector);
        verify(saltDiagnosticsService, times(1)).diagnose(anyString(), anyList(), anyCollection(), any());
        assertEquals(0, thrown.getSuppressed().length);
    }

    @Test
    void failingNonAnnotatedMethodOfTheRealSaltOrchestratorIsNotDiagnosed() throws Exception {
        GatewayConfig gatewayConfig = mock(GatewayConfig.class);
        when(saltService.getPrimaryGatewayConfig(List.of(gatewayConfig))).thenReturn(gatewayConfig);
        when(saltService.createSaltConnector(gatewayConfig)).thenReturn(saltConnector);
        when(saltStateService.runCommandOnHosts(any(), any(), anyString(), any())).thenThrow(new IllegalStateException("query failed"));

        assertThrows(CloudbreakOrchestratorFailedException.class, () -> saltOrchestrator.getPasswordExpiryDate(List.of(gatewayConfig), "user"));

        verifyNoInteractions(saltDiagnosticsService);
        verify(saltConnector, never()).collectDiagnosticsResults(any());
    }

    @Test
    void diagnosticsOptInIsLimitedToTheFlowCriticalMethods() {
        assertEquals(Set.of("bootstrap", "bootstrapNewNodes", "reBootstrapExistingNodes", "initServiceRun", "runService", "installFreeIpa",
                        "runOrchestratorState", "applyOrchestratorState", "executeSaltState",
                        "initSaltConfig", "uploadGatewayPillar", "uploadStates", "uploadKeytabs", "upgradeClusterManager",
                        "changePassword", "updateMountDiskPillar", "formatAndMountDisksOnNodes", "tearDown", "removeDeadSaltMinions",
                        "resizeDisksOnNodes", "unmountBlockStorageDisks", "formatAndMountDisksAfterModifyingVolumesOnNodes",
                        "createCronForUserHomeCreation", "startClusterManagerWithItsAgents", "stopClusterManagerWithItsAgents",
                        "restartClusterManagerAgents", "removeSecurityConfigFromCMAgentsConfig", "runOrchestratorGrainRunner",
                        "validateCloudStorageBackup", "restartClusterManagerOnMaster", "updateAgentCertDirectoryPermission",
                        "stopClusterManagerAgent", "leaveDomain", "backupDatabase", "restoreDatabase", "backupDryRunValidation",
                        "restoreDryRunValidation", "uploadFile", "enableSeLinuxOnNodes", "runCommandOnAllHosts", "runCommandOnHosts",
                        "runShellCommandOnNodes", "replacePatternInFileOnAllHosts", "getPackageVersionsFromAllHosts",
                        "getFullPackageVersionsFromAllHosts"),
                annotatedMethods(SaltOrchestrator.class));
        assertEquals(Set.of("updateTelemetryComponent", "updatePartialSaltDefinition"), annotatedMethods(SaltTelemetryOrchestrator.class));
    }

    @Test
    void theResultCheckForUnresponsiveMinionsIsLimitedToTheMethodsReturningPerHostOutput() {
        assertEquals(Set.of("runCommandOnAllHosts", "runCommandOnHosts", "runShellCommandOnNodes", "replacePatternInFileOnAllHosts"),
                methodsCheckingTheResult(SaltOrchestrator.class));
        assertEquals(Set.of(), methodsCheckingTheResult(SaltTelemetryOrchestrator.class));
    }

    private Set<String> methodsCheckingTheResult(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(SaltDiagnostics.class))
                .filter(method -> method.getAnnotation(SaltDiagnostics.class).checkResultForUnresponsiveMinions())
                .map(Method::getName)
                .collect(Collectors.toSet());
    }

    private Set<String> annotatedMethods(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(SaltDiagnostics.class))
                .map(Method::getName)
                .collect(Collectors.toSet());
    }

    @Configuration
    @EnableRetry(proxyTargetClass = true)
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    @Import(SaltOrchestratorDiagnosticsAspect.class)
    static class TestConfig {

        @Bean
        static PropertySourcesPlaceholderConfigurer propertySourcesPlaceholderConfigurer() {
            return new PropertySourcesPlaceholderConfigurer();
        }

        @Bean
        SaltOrchestrator saltOrchestrator() {
            return new SaltOrchestrator();
        }
    }
}
