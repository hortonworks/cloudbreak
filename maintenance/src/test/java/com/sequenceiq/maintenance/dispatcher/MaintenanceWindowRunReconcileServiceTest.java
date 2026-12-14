package com.sequenceiq.maintenance.dispatcher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.maintenance.dispatcher.scheduled.MaintenanceWindowRunReconcilerConfig;
import com.sequenceiq.maintenance.domain.MaintenanceRunStatus;
import com.sequenceiq.maintenance.exception.ConflictException;
import com.sequenceiq.maintenance.repository.MaintenanceWindowRunRepository;

@ExtendWith(MockitoExtension.class)
class MaintenanceWindowRunReconcileServiceTest {

    private static final long NOW = Instant.parse("2026-01-05T16:00:00Z").toEpochMilli();

    private static final long CONNECT_TIMEOUT_MS = 30_000L;

    private static final long READ_TIMEOUT_MS = 120_000L;

    private static final String NO_OUTCOME_REASON =
            String.format(MaintenanceWindowRunReconcileService.NO_OUTCOME_REASON_FORMAT, 1440);

    @Mock
    private MaintenanceWindowRunRepository runRepository;

    @Mock
    private MaintenanceWindowRunService runService;

    @Mock
    private Clock clock;

    private MaintenanceWindowRunReconcilerConfig config;

    private MaintenanceWindowRunReconcileService underTest;

    @BeforeEach
    void setUp() {
        config = new MaintenanceWindowRunReconcilerConfig();
        underTest = new MaintenanceWindowRunReconcileService(runRepository, runService, config, clock, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        lenient().when(clock.getCurrentTimeMillis()).thenReturn(NOW);
        lenient().when(runRepository.findUnacknowledgedRunIds(any(), anyLong(), any())).thenReturn(List.of());
        lenient().when(runRepository.findAcceptedRunIds(any(), anyLong(), any())).thenReturn(List.of());
    }

    @Test
    void reconcileQueriesRunningRunsWithConfiguredCutoffsAndBatchSize() {
        config.setBatchSize(25);

        underTest.reconcile();

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(runRepository).findUnacknowledgedRunIds(eq(MaintenanceRunStatus.RUNNING),
                eq(NOW - Duration.ofMinutes(10).toMillis()), pageable.capture());
        verify(runRepository).findAcceptedRunIds(eq(MaintenanceRunStatus.RUNNING),
                eq(NOW - Duration.ofMinutes(1440).toMillis()), any(Pageable.class));
        assertThat(pageable.getValue().getPageSize()).isEqualTo(25);
        verify(runService, never()).expireStaleRun(anyLong(), any(), anyString());
    }

    @Test
    void reconcileExpiresUnacknowledgedAndAcceptedRunsWithTheirReasons() {
        when(runRepository.findUnacknowledgedRunIds(any(), anyLong(), any())).thenReturn(List.of(1L));
        when(runRepository.findAcceptedRunIds(any(), anyLong(), any())).thenReturn(List.of(2L));

        underTest.reconcile();

        verify(runService).expireStaleRun(1L, StaleRunCondition.unacknowledgedBefore(NOW - Duration.ofMinutes(10).toMillis()),
                MaintenanceWindowRunReconcileService.UNACKNOWLEDGED_REASON);
        verify(runService).expireStaleRun(2L, StaleRunCondition.acceptedBefore(NOW - Duration.ofMinutes(1440).toMillis()),
                NO_OUTCOME_REASON);
    }

    @Test
    void reconcileContinuesAfterOneRunFails() {
        when(runRepository.findUnacknowledgedRunIds(any(), anyLong(), any())).thenReturn(List.of(1L, 2L));
        when(runService.expireStaleRun(eq(1L), any(), eq(MaintenanceWindowRunReconcileService.UNACKNOWLEDGED_REASON)))
                .thenThrow(new ConflictException("Run was modified concurrently."));

        underTest.reconcile();

        verify(runService).expireStaleRun(eq(2L), any(), eq(MaintenanceWindowRunReconcileService.UNACKNOWLEDGED_REASON));
    }

    @Test
    void unacknowledgedThresholdIsNeverShorterThanTheSubmitterDispatchTimeout() {
        config.setUnacknowledgedThresholdMinutes(1);

        assertThat(underTest.unacknowledgedThresholdMs())
                .isEqualTo(CONNECT_TIMEOUT_MS + READ_TIMEOUT_MS + Duration.ofMinutes(1).toMillis());
    }

    @Test
    void unacknowledgedThresholdUsesConfiguredValueWhenLonger() {
        config.setUnacknowledgedThresholdMinutes(30);

        assertThat(underTest.unacknowledgedThresholdMs()).isEqualTo(Duration.ofMinutes(30).toMillis());
    }
}
