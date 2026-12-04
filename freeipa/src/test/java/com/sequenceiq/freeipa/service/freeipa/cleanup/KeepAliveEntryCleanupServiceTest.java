package com.sequenceiq.freeipa.service.freeipa.cleanup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorException;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorFailedException;
import com.sequenceiq.cloudbreak.orchestrator.host.HostOrchestrator;
import com.sequenceiq.cloudbreak.orchestrator.host.OrchestratorStateParams;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.instance.InstanceMetadataType;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.instance.InstanceStatus;
import com.sequenceiq.freeipa.entity.InstanceMetaData;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.service.GatewayConfigService;
import com.sequenceiq.freeipa.service.orchestrator.OrchestratorParamsProvider;
import com.sequenceiq.freeipa.service.stack.StackService;

@ExtendWith(MockitoExtension.class)
class KeepAliveEntryCleanupServiceTest {

    private static final Long STACK_ID = 1L;

    private static final String SALT_STATE = "freeipa/remove-keepalive-entries";

    private static final String SALT_STATE_SLS = "freeipa.remove-keepalive-entries";

    private static final String PGW = "ipa-pgw.example.com";

    private static final String SURVIVOR_A = "ipa-a.example.com";

    private static final String SURVIVOR_B = "ipa-b.example.com";

    private static final String REMOVED_1 = "ipa-removed1.example.com";

    private static final String REMOVED_2 = "ipa-removed2.example.com";

    private static final long NOW_MILLIS = 1_700_000_000_500L;

    private static final long TIMEOUT_MILLIS = 90_000L;

    // the script's delete deadline (timeoutSec) plus the 5s kill grace and the 15s clock skew margin
    private static final long WAIT_AFTER_CUTOFF_MILLIS = 20_000L;

    @Mock
    private StackService stackService;

    @Mock
    private OrchestratorParamsProvider orchestratorParamsProvider;

    @Mock
    private HostOrchestrator hostOrchestrator;

    @Mock
    private GatewayConfigService gatewayConfigService;

    @Mock
    private Clock clock;

    @Mock
    private Stack stack;

    @Mock
    private GatewayConfig gatewayConfig;

    @InjectMocks
    private KeepAliveEntryCleanupService underTest;

    private OrchestratorStateParams stateParams;

    @BeforeEach
    void setUp() throws CloudbreakOrchestratorException {
        ReflectionTestUtils.setField(underTest, "enabled", true);
        ReflectionTestUtils.setField(underTest, "timeoutSec", 90L);
        ReflectionTestUtils.setField(underTest, "intervalSec", 1L);
        stateParams = new OrchestratorStateParams();
        lenient().when(stackService.getByIdWithListsInTransaction(STACK_ID)).thenReturn(stack);
        lenient().when(clock.getCurrentTimeMillis()).thenReturn(NOW_MILLIS);
        lenient().when(gatewayConfigService.getPrimaryGatewayConfigForSalt(stack)).thenReturn(gatewayConfig);
        lenient().when(gatewayConfig.getHostname()).thenReturn(PGW);
        lenient().when(hostOrchestrator.doesPhaseSlsExistWithTimeouts(eq(gatewayConfig), eq(SALT_STATE_SLS), anyInt(), anyInt())).thenReturn(true);
        lenient().when(orchestratorParamsProvider.createStateParamsForTargets(eq(stack), anySet(), eq(SALT_STATE))).thenReturn(stateParams);
    }

    // ---- planKeepAliveCleanup ----

    @Test
    void testPlanDisabledThenNothingHappens() {
        ReflectionTestUtils.setField(underTest, "enabled", false);

        Optional<KeepAliveCleanupPlan> result = underTest.planKeepAliveCleanup(stack, Set.of(REMOVED_1));

        assertThat(result).isEmpty();
        verifyNoInteractions(orchestratorParamsProvider, clock);
    }

    @ParameterizedTest
    @MethodSource("noRemovedHosts")
    void testPlanNoRemovedHostsThenNothingHappens(List<String> removedHosts) {
        Optional<KeepAliveCleanupPlan> result = underTest.planKeepAliveCleanup(stack, removedHosts);

        assertThat(result).isEmpty();
        verifyNoInteractions(orchestratorParamsProvider, clock);
    }

    static Stream<Arguments> noRemovedHosts() {
        return Stream.of(
                Arguments.of((Object) null),
                Arguments.of(List.of()),
                Arguments.of(Arrays.asList(null, "", " ")));
    }

    @Test
    void testPlanTargetsAreTheSurvivorsOnlyAndBlankRemovedHostsAreDropped() {
        stubInstances(
                instance(PGW, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY_PRIMARY),
                instance(SURVIVOR_A, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY),
                instance(REMOVED_1, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY),
                instance(REMOVED_2, InstanceStatus.UNREACHABLE, InstanceMetadataType.GATEWAY),
                instance(" ", InstanceStatus.CREATED, InstanceMetadataType.GATEWAY),
                instance(null, InstanceStatus.REQUESTED, InstanceMetadataType.GATEWAY));

        KeepAliveCleanupPlan plan = underTest.planKeepAliveCleanup(stack, Arrays.asList(REMOVED_1, REMOVED_2, " ", null)).orElseThrow();

        assertThat(plan.getTargets()).containsExactlyInAnyOrder(PGW, SURVIVOR_A);
        assertThat(plan.getRemovedHosts()).containsExactlyInAnyOrder(REMOVED_1, REMOVED_2);
        assertThat(plan.getDeleter()).isEqualTo(PGW);
    }

    @Test
    void testPlanDeleterIsThePrimaryGatewayWhenItIsNotRemoved() {
        stubInstances(
                instance(SURVIVOR_A, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY),
                instance(PGW, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY_PRIMARY),
                instance(REMOVED_1, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY));

        KeepAliveCleanupPlan plan = underTest.planKeepAliveCleanup(stack, Set.of(REMOVED_1)).orElseThrow();

        assertThat(plan.getDeleter()).isEqualTo(PGW);
    }

    @Test
    void testPlanDeleterFallsBackToTheFirstAvailableSurvivorByFqdnWhenThePrimaryGatewayIsRemoved() {
        stubInstances(
                instance(SURVIVOR_B, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY),
                instance(SURVIVOR_A, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY),
                instance(REMOVED_1, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY_PRIMARY));

        KeepAliveCleanupPlan plan = underTest.planKeepAliveCleanup(stack, Set.of(REMOVED_1)).orElseThrow();

        assertThat(plan.getDeleter()).isEqualTo(SURVIVOR_A);
    }

    @Test
    void testPlanDeleterSkipsUnavailableSurvivorsButTheyStayTargets() {
        stubInstances(
                instance(SURVIVOR_A, InstanceStatus.UNREACHABLE, InstanceMetadataType.GATEWAY),
                instance(SURVIVOR_B, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY),
                instance(REMOVED_1, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY_PRIMARY));

        KeepAliveCleanupPlan plan = underTest.planKeepAliveCleanup(stack, Set.of(REMOVED_1)).orElseThrow();

        assertThat(plan.getDeleter()).isEqualTo(SURVIVOR_B);
        // an unavailable survivor is still a target: it waits for the delete like every other survivor
        assertThat(plan.getTargets()).containsExactlyInAnyOrder(SURVIVOR_A, SURVIVOR_B);
    }

    @Test
    void testPlanRemovedHostInUpperCaseStillExcludesTheLowerCaseInstance() {
        stubInstances(
                instance(REMOVED_1, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY_PRIMARY),
                instance(SURVIVOR_A, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY));

        KeepAliveCleanupPlan plan = underTest.planKeepAliveCleanup(stack, Set.of(REMOVED_1.toUpperCase(Locale.ROOT))).orElseThrow();

        assertThat(plan.getTargets()).containsExactly(SURVIVOR_A);
        assertThat(plan.getDeleter()).isEqualTo(SURVIVOR_A);
        assertThat(plan.getRemovedHosts()).containsExactly(REMOVED_1.toUpperCase(Locale.ROOT));
    }

    @Test
    void testPlanNoAvailableSurvivorThenEmpty() {
        stubInstances(
                instance(SURVIVOR_A, InstanceStatus.UNREACHABLE, InstanceMetadataType.GATEWAY),
                instance(REMOVED_1, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY_PRIMARY));

        assertThat(underTest.planKeepAliveCleanup(stack, Set.of(REMOVED_1))).isEmpty();

        verifyNoInteractions(orchestratorParamsProvider, clock);
    }

    @Test
    void testPlanNoSurvivorAtAllThenEmpty() {
        stubInstances(instance(REMOVED_1, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY_PRIMARY));

        assertThat(underTest.planKeepAliveCleanup(stack, Set.of(REMOVED_1))).isEmpty();

        verifyNoInteractions(clock);
    }

    @ParameterizedTest
    @MethodSource("el7Images")
    void testPlanSurvivorOnEl7ThenEmpty(String imageJson) {
        stubInstances(
                instance(PGW, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY_PRIMARY),
                instance(SURVIVOR_A, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY, imageJson),
                instance(REMOVED_1, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY));

        assertThat(underTest.planKeepAliveCleanup(stack, Set.of(REMOVED_1))).isEmpty();

        verifyNoInteractions(orchestratorParamsProvider, clock);
    }

    static Stream<Arguments> el7Images() {
        return Stream.of(
                Arguments.of("{\"os\":\"centos7\",\"osType\":\"redhat7\"}"),
                Arguments.of("{\"os\":\"redhat7\",\"osType\":\"redhat7\"}"),
                Arguments.of("{\"os\":\"centos7\"}"),
                Arguments.of((Object) null));
    }

    @ParameterizedTest
    @MethodSource("el8OrNewerImages")
    void testPlanSurvivorsOnEl8OrNewerThenPlanned(String imageJson) {
        stubInstances(
                instance(PGW, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY_PRIMARY, imageJson),
                instance(REMOVED_1, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY));

        assertThat(underTest.planKeepAliveCleanup(stack, Set.of(REMOVED_1))).isPresent();
    }

    static Stream<Arguments> el8OrNewerImages() {
        return Stream.of(
                Arguments.of("{\"os\":\"redhat8\",\"osType\":\"redhat8\"}"),
                Arguments.of("{\"os\":\"redhat9\",\"osType\":\"redhat9\"}"));
    }

    @Test
    void testPlanOnlyTheRemovedHostIsOnEl7ThenPlanned() {
        stubInstances(
                instance(PGW, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY_PRIMARY),
                instance(REMOVED_1, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY, "{\"os\":\"centos7\",\"osType\":\"redhat7\"}"));

        assertThat(underTest.planKeepAliveCleanup(stack, Set.of(REMOVED_1))).isPresent();
    }

    @Test
    void testPlanCutoffIsTheTimeoutAfterTheClock() {
        stubDefaultInstances();

        KeepAliveCleanupPlan plan = underTest.planKeepAliveCleanup(stack, Set.of(REMOVED_1)).orElseThrow();

        assertThat(plan.getDeleteCutoffEpochMillis()).isEqualTo(NOW_MILLIS + TIMEOUT_MILLIS);
        verify(clock, times(1)).getCurrentTimeMillis();
    }

    @Test
    void testPlanDoesNotProbeTheSaltStateOrLookUpTheGateway() {
        stubDefaultInstances();

        assertThat(underTest.planKeepAliveCleanup(stack, Set.of(REMOVED_1))).isPresent();

        verifyNoInteractions(hostOrchestrator, gatewayConfigService, stackService, orchestratorParamsProvider);
    }

    @Test
    void testPlanReadingTheInstancesFailsThenEmptyAndNothingIsThrown() {
        when(stack.getNotDeletedInstanceMetaDataSet()).thenThrow(new IllegalStateException("lazy loading failed"));

        assertThat(underTest.planKeepAliveCleanup(stack, Set.of(REMOVED_1))).isEmpty();

        verifyNoInteractions(clock);
    }

    @Test
    void testPlanTheClockFailsThenEmptyAndNothingIsThrown() {
        stubDefaultInstances();
        when(clock.getCurrentTimeMillis()).thenThrow(new IllegalStateException("no clock"));

        assertThat(underTest.planKeepAliveCleanup(stack, Set.of(REMOVED_1))).isEmpty();
    }

    @Test
    void testPlanCutoffFollowsTheConfiguredTimeout() {
        stubDefaultInstances();
        ReflectionTestUtils.setField(underTest, "timeoutSec", 30L);

        KeepAliveCleanupPlan plan = underTest.planKeepAliveCleanup(stack, Set.of(REMOVED_1)).orElseThrow();

        assertThat(plan.getDeleteCutoffEpochMillis()).isEqualTo(NOW_MILLIS + 30_000L);
    }

    // ---- removeKeepAliveEntries ----

    @Test
    void testRemoveNullPlanThenNothingHappens() {
        underTest.removeKeepAliveEntries(STACK_ID, null);

        verifyNoInteractions(stackService, orchestratorParamsProvider, hostOrchestrator, gatewayConfigService, clock);
    }

    @Test
    void testRemoveDisabledWithAPlanThenNothingIsRunButTheServiceWaitsUntilNoDeleteCanBeSent() {
        ReflectionTestUtils.setField(underTest, "enabled", false);
        long cutoffMillis = NOW_MILLIS + 10_000L;
        // the first wait check (50ms left), then the end of the wait
        when(clock.getCurrentTimeMillis()).thenReturn(cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS - 50, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS);

        assertThatCode(() -> underTest.removeKeepAliveEntries(STACK_ID, plan(cutoffMillis))).doesNotThrowAnyException();

        verifyNoInteractions(stackService, orchestratorParamsProvider, hostOrchestrator, gatewayConfigService);
        verify(clock, times(2)).getCurrentTimeMillis();
    }

    @Test
    void testRemoveDisabledWithAPlanAndTheWaitAlreadyOverThenReturnsImmediately() {
        ReflectionTestUtils.setField(underTest, "enabled", false);
        long cutoffMillis = NOW_MILLIS - WAIT_AFTER_CUTOFF_MILLIS - 1_000L;
        when(clock.getCurrentTimeMillis()).thenReturn(NOW_MILLIS);

        underTest.removeKeepAliveEntries(STACK_ID, plan(cutoffMillis));

        verifyNoInteractions(stackService, orchestratorParamsProvider, hostOrchestrator, gatewayConfigService);
        verify(clock, times(1)).getCurrentTimeMillis();
    }

    @Test
    void testRemoveRunsTheStateOnTheTargetsOfThePlan() throws CloudbreakOrchestratorException {
        KeepAliveCleanupPlan plan = plan(NOW_MILLIS + TIMEOUT_MILLIS);

        underTest.removeKeepAliveEntries(STACK_ID, plan);

        ArgumentCaptor<Set<String>> targets = ArgumentCaptor.forClass(Set.class);
        verify(orchestratorParamsProvider).createStateParamsForTargets(eq(stack), targets.capture(), eq(SALT_STATE));
        assertThat(targets.getValue()).isEqualTo(plan.getTargets());
        verify(hostOrchestrator).runOrchestratorState(stateParams);
        assertThat(stateParams.getPrimaryGatewayConfig()).isSameAs(gatewayConfig);
        verify(gatewayConfigService).getPrimaryGatewayConfigForSalt(stack);
        verify(gatewayConfigService, never()).getPrimaryGatewayConfig(any());
    }

    @Test
    void testRemovePillarContentComesFromThePlan() {
        KeepAliveCleanupPlan plan = new KeepAliveCleanupPlan(Set.of(REMOVED_2, REMOVED_1), SURVIVOR_A, Set.of(SURVIVOR_A, SURVIVOR_B),
                1_700_000_090_999L);
        ReflectionTestUtils.setField(underTest, "timeoutSec", 90L);
        ReflectionTestUtils.setField(underTest, "intervalSec", 2L);

        underTest.removeKeepAliveEntries(STACK_ID, plan);

        assertThat(stateParams.getStateParams()).isEqualTo(Map.of("freeipa", Map.of("keepalive_cleanup", Map.of(
                "removed_hosts", REMOVED_1 + "," + REMOVED_2,
                "deleter", SURVIVOR_A,
                // the plan's cutoff in epoch seconds, the sub-second part is cut off
                "delete_cutoff_epoch", 1_700_000_090L,
                "timeout_sec", 90L,
                "interval_sec", 2L))));
    }

    @Test
    void testRemoveReplayedPlanKeepsItsOlderCutoffInsteadOfRecomputingItFromTheClock() {
        // planned by another pod 80s ago: the clock is 10s before the cutoff, a recomputation would give now + 90s
        KeepAliveCleanupPlan replayedPlan = plan(NOW_MILLIS + 10_000L);

        underTest.removeKeepAliveEntries(STACK_ID, replayedPlan);

        assertThat(keepAlivePillar().get("delete_cutoff_epoch")).isEqualTo((NOW_MILLIS + 10_000L) / 1000);
        assertThat(keepAlivePillar().get("delete_cutoff_epoch")).isNotEqualTo((NOW_MILLIS + TIMEOUT_MILLIS) / 1000);
        assertThat(keepAlivePillar().get("deleter")).isEqualTo(PGW);
    }

    @Test
    void testRemoveDoesNotWaitWhenTheStateSucceeds() throws CloudbreakOrchestratorException {
        underTest.removeKeepAliveEntries(STACK_ID, plan(NOW_MILLIS + TIMEOUT_MILLIS));

        verify(hostOrchestrator).runOrchestratorState(stateParams);
        // only the cutoff check
        verify(clock, times(1)).getCurrentTimeMillis();
    }

    @Test
    void testRemoveCutoffPassedThenNothingIsRunAndTheServiceWaitsUntilNoDeleteCanBeSent() {
        long cutoffMillis = NOW_MILLIS - 1;
        // the cutoff check, the first wait check (50ms left), then the end of the wait
        when(clock.getCurrentTimeMillis()).thenReturn(NOW_MILLIS, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS - 50, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS);

        assertThatCode(() -> underTest.removeKeepAliveEntries(STACK_ID, plan(cutoffMillis))).doesNotThrowAnyException();

        verifyNoInteractions(stackService, orchestratorParamsProvider, hostOrchestrator, gatewayConfigService);
        verify(clock, times(3)).getCurrentTimeMillis();
    }

    @Test
    void testRemoveCutoffExactlyNowCountsAsPassed() {
        long cutoffMillis = NOW_MILLIS;
        when(clock.getCurrentTimeMillis()).thenReturn(NOW_MILLIS, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS);

        underTest.removeKeepAliveEntries(STACK_ID, plan(cutoffMillis));

        verifyNoInteractions(stackService, orchestratorParamsProvider, hostOrchestrator, gatewayConfigService);
    }

    @Test
    void testRemoveCutoffPassedAndTheWaitAlreadyOverThenReturnsImmediately() {
        long cutoffMillis = NOW_MILLIS - WAIT_AFTER_CUTOFF_MILLIS - 1_000L;
        // now is already past cutoff + 20s: only the cutoff check and the wait check read the clock
        when(clock.getCurrentTimeMillis()).thenReturn(NOW_MILLIS);

        assertThatCode(() -> underTest.removeKeepAliveEntries(STACK_ID, plan(cutoffMillis))).doesNotThrowAnyException();

        verifyNoInteractions(stackService, orchestratorParamsProvider, hostOrchestrator, gatewayConfigService);
        verify(clock, times(2)).getCurrentTimeMillis();
    }

    @Test
    void testRemoveRunOrchestratorStateFailsThenNothingIsThrownAndTheServiceWaitsUntilNoDeleteCanBeSent() throws CloudbreakOrchestratorException {
        long cutoffMillis = NOW_MILLIS + 10_000L;
        // the cutoff check, then the first wait check (50ms left), then the end of the wait
        when(clock.getCurrentTimeMillis()).thenReturn(NOW_MILLIS, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS - 50, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS);
        doThrow(new CloudbreakOrchestratorFailedException("script failed")).when(hostOrchestrator).runOrchestratorState(any());

        assertThatCode(() -> underTest.removeKeepAliveEntries(STACK_ID, plan(cutoffMillis))).doesNotThrowAnyException();

        verify(hostOrchestrator).runOrchestratorState(stateParams);
        verify(clock, times(3)).getCurrentTimeMillis();
    }

    @Test
    void testRemoveRunOrchestratorStateThrowsRuntimeExceptionThenNothingIsThrownAndTheServiceWaits() throws CloudbreakOrchestratorException {
        long cutoffMillis = NOW_MILLIS + 10_000L;
        when(clock.getCurrentTimeMillis()).thenReturn(NOW_MILLIS, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS - 50, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS);
        doThrow(new IllegalStateException("salt master is gone")).when(hostOrchestrator).runOrchestratorState(any());

        assertThatCode(() -> underTest.removeKeepAliveEntries(STACK_ID, plan(cutoffMillis))).doesNotThrowAnyException();

        verify(clock, times(3)).getCurrentTimeMillis();
    }

    @Test
    void testRemoveRunOrchestratorStateFailsThenTheWaitKeepsPollingUntilItsEnd() throws CloudbreakOrchestratorException {
        long cutoffMillis = NOW_MILLIS + 10_000L;
        // the cutoff check, the wait check, a first poll still before the end, then a poll at the end
        when(clock.getCurrentTimeMillis()).thenReturn(NOW_MILLIS, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS - 1_500,
                cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS - 500, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS);
        doThrow(new CloudbreakOrchestratorFailedException("script failed")).when(hostOrchestrator).runOrchestratorState(any());

        assertThatCode(() -> underTest.removeKeepAliveEntries(STACK_ID, plan(cutoffMillis))).doesNotThrowAnyException();

        verify(clock, times(4)).getCurrentTimeMillis();
    }

    @Test
    void testRemoveRunOrchestratorStateFailsAfterTheWaitWouldHaveEndedThenTheServiceDoesNotSleep() throws CloudbreakOrchestratorException {
        long cutoffMillis = NOW_MILLIS + 10_000L;
        // the run took longer than cutoff + 20s: nothing left to wait for
        when(clock.getCurrentTimeMillis()).thenReturn(NOW_MILLIS, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS + 1);
        doThrow(new CloudbreakOrchestratorFailedException("script failed")).when(hostOrchestrator).runOrchestratorState(any());

        assertThatCode(() -> underTest.removeKeepAliveEntries(STACK_ID, plan(cutoffMillis))).doesNotThrowAnyException();

        verify(clock, times(2)).getCurrentTimeMillis();
    }

    @Test
    void testRemoveGatewayLookupFailsThenNothingIsThrownAndTheServiceWaitsUntilNoDeleteCanBeSent() {
        long cutoffMillis = NOW_MILLIS + 10_000L;
        // the cutoff check, the first wait check (50ms left), then the end of the wait
        when(clock.getCurrentTimeMillis()).thenReturn(NOW_MILLIS, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS - 50, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS);
        when(gatewayConfigService.getPrimaryGatewayConfigForSalt(stack)).thenThrow(new IllegalStateException("no gateway"));

        assertThatCode(() -> underTest.removeKeepAliveEntries(STACK_ID, plan(cutoffMillis))).doesNotThrowAnyException();

        verifyNoInteractions(hostOrchestrator);
        verify(clock, times(3)).getCurrentTimeMillis();
    }

    @Test
    void testRemoveStackLookupFailsThenNothingIsThrownAndTheServiceWaitsUntilNoDeleteCanBeSent() {
        long cutoffMillis = NOW_MILLIS + 10_000L;
        when(clock.getCurrentTimeMillis()).thenReturn(NOW_MILLIS, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS - 50, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS);
        when(stackService.getByIdWithListsInTransaction(STACK_ID)).thenThrow(new IllegalStateException("db is down"));

        assertThatCode(() -> underTest.removeKeepAliveEntries(STACK_ID, plan(cutoffMillis))).doesNotThrowAnyException();

        verifyNoInteractions(hostOrchestrator);
        verify(clock, times(3)).getCurrentTimeMillis();
    }

    @Test
    void testRemoveStateParamsCreationFailsThenNothingIsThrownAndTheServiceWaitsUntilNoDeleteCanBeSent() throws CloudbreakOrchestratorException {
        long cutoffMillis = NOW_MILLIS + 10_000L;
        when(clock.getCurrentTimeMillis()).thenReturn(NOW_MILLIS, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS - 50, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS);
        when(orchestratorParamsProvider.createStateParamsForTargets(eq(stack), anySet(), eq(SALT_STATE)))
                .thenThrow(new IllegalStateException("no gateway nodes"));

        assertThatCode(() -> underTest.removeKeepAliveEntries(STACK_ID, plan(cutoffMillis))).doesNotThrowAnyException();

        verify(hostOrchestrator, never()).runOrchestratorState(any());
        verify(clock, times(3)).getCurrentTimeMillis();
    }

    @Test
    void testRemoveLookupFailsAfterTheWaitWouldHaveEndedThenTheServiceDoesNotSleep() {
        long cutoffMillis = NOW_MILLIS + 10_000L;
        when(clock.getCurrentTimeMillis()).thenReturn(NOW_MILLIS, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS + 1);
        when(stackService.getByIdWithListsInTransaction(STACK_ID)).thenThrow(new IllegalStateException("db is down"));

        assertThatCode(() -> underTest.removeKeepAliveEntries(STACK_ID, plan(cutoffMillis))).doesNotThrowAnyException();

        verify(clock, times(2)).getCurrentTimeMillis();
    }

    @Test
    void testRemoveProbesTheSaltStateOnTheSaltGatewayBeforeTheRun() throws CloudbreakOrchestratorException {
        underTest.removeKeepAliveEntries(STACK_ID, plan(NOW_MILLIS + TIMEOUT_MILLIS));

        InOrder inOrder = inOrder(hostOrchestrator);
        inOrder.verify(hostOrchestrator).doesPhaseSlsExistWithTimeouts(gatewayConfig, SALT_STATE_SLS, 5_000, 15_000);
        inOrder.verify(hostOrchestrator).runOrchestratorState(stateParams);
    }

    @Test
    void testRemoveSaltStateMissingThenNothingIsRunAndTheServiceDoesNotWait() throws CloudbreakOrchestratorException {
        when(hostOrchestrator.doesPhaseSlsExistWithTimeouts(eq(gatewayConfig), eq(SALT_STATE_SLS), anyInt(), anyInt())).thenReturn(false);

        assertThatCode(() -> underTest.removeKeepAliveEntries(STACK_ID, plan(NOW_MILLIS + TIMEOUT_MILLIS))).doesNotThrowAnyException();

        verify(hostOrchestrator, never()).runOrchestratorState(any());
        verifyNoInteractions(orchestratorParamsProvider);
        // only the cutoff check: no wait for a job that was never started
        verify(clock, times(1)).getCurrentTimeMillis();
    }

    @Test
    void testRemoveSaltStateProbeFailsWithOrchestratorExceptionThenTheStateIsRunAnywayWithoutWaiting() throws CloudbreakOrchestratorException {
        when(hostOrchestrator.doesPhaseSlsExistWithTimeouts(eq(gatewayConfig), eq(SALT_STATE_SLS), anyInt(), anyInt()))
                .thenThrow(new CloudbreakOrchestratorFailedException("cannot reach salt master"));

        underTest.removeKeepAliveEntries(STACK_ID, plan(NOW_MILLIS + TIMEOUT_MILLIS));

        verify(hostOrchestrator).runOrchestratorState(stateParams);
        assertThat(stateParams.getPrimaryGatewayConfig()).isSameAs(gatewayConfig);
        verify(clock, times(1)).getCurrentTimeMillis();
    }

    @Test
    void testRemoveSaltStateProbeThrowsRuntimeExceptionThenNothingIsThrownAndTheServiceWaits() throws CloudbreakOrchestratorException {
        long cutoffMillis = NOW_MILLIS + 10_000L;
        when(clock.getCurrentTimeMillis()).thenReturn(NOW_MILLIS, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS - 50, cutoffMillis + WAIT_AFTER_CUTOFF_MILLIS);
        when(hostOrchestrator.doesPhaseSlsExistWithTimeouts(eq(gatewayConfig), eq(SALT_STATE_SLS), anyInt(), anyInt()))
                .thenThrow(new IllegalStateException("boom"));

        assertThatCode(() -> underTest.removeKeepAliveEntries(STACK_ID, plan(cutoffMillis))).doesNotThrowAnyException();

        verify(hostOrchestrator, never()).runOrchestratorState(any());
        verify(clock, times(3)).getCurrentTimeMillis();
    }

    @Test
    void testRemoveRetryParams() {
        underTest.removeKeepAliveEntries(STACK_ID, plan(NOW_MILLIS + TIMEOUT_MILLIS));

        assertThat(stateParams.getStateRetryParams()).hasValueSatisfying(retryParams -> {
            assertThat(retryParams.getMaxRetryOnError()).isEqualTo(1);
            assertThat(retryParams.getSleepTime()).isEqualTo(5_000);
            // (90s script timeout + 30s overhead) / 5s polls
            assertThat(retryParams.getMaxRetry()).isEqualTo(24);
        });
    }

    private KeepAliveCleanupPlan plan(long cutoffMillis) {
        return new KeepAliveCleanupPlan(Set.of(REMOVED_1), PGW, Set.of(PGW, SURVIVOR_A), cutoffMillis);
    }

    private void stubDefaultInstances() {
        stubInstances(
                instance(PGW, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY_PRIMARY),
                instance(REMOVED_1, InstanceStatus.CREATED, InstanceMetadataType.GATEWAY));
    }

    private void stubInstances(InstanceMetaData... instances) {
        when(stack.getNotDeletedInstanceMetaDataSet()).thenReturn(new HashSet<>(Arrays.asList(instances)));
    }

    private InstanceMetaData instance(String fqdn, InstanceStatus status, InstanceMetadataType type) {
        return instance(fqdn, status, type, "{\"os\":\"redhat8\",\"osType\":\"redhat8\"}");
    }

    private InstanceMetaData instance(String fqdn, InstanceStatus status, InstanceMetadataType type, String imageJson) {
        InstanceMetaData instanceMetaData = new InstanceMetaData();
        instanceMetaData.setDiscoveryFQDN(fqdn);
        instanceMetaData.setInstanceStatus(status);
        instanceMetaData.setInstanceMetadataType(type);
        instanceMetaData.setImage(imageJson == null ? null : new Json(imageJson));
        return instanceMetaData;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> keepAlivePillar() {
        Map<String, Object> freeipa = (Map<String, Object>) stateParams.getStateParams().get("freeipa");
        return (Map<String, Object>) freeipa.get("keepalive_cleanup");
    }
}
