package com.sequenceiq.maintenance.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.maintenance.domain.MaintenanceTaskStatus;
import com.sequenceiq.maintenance.domain.MaintenanceWindowTask;

@ExtendWith(MockitoExtension.class)
class MaintenanceWindowTaskRunStatusResolverTest {

    @Mock
    private MaintenanceWindowTaskRunStatusTxResolver txResolver;

    @InjectMocks
    private MaintenanceWindowTaskRunStatusResolver underTest;

    @Test
    void returnsDerivedStatusName() {
        when(txResolver.derive(any())).thenReturn(MaintenanceTaskRunStatus.IN_PROGRESS);

        assertThat(underTest.resolve(task(1L, MaintenanceTaskStatus.ACTIVE))).isEqualTo("IN_PROGRESS");
    }

    @Test
    void degradesToNotStartedWhenDerivationThrows() {
        // The nested derivation transaction has already rolled back; the catch here keeps the caller's response alive.
        when(txResolver.derive(any())).thenThrow(new IllegalStateException("boom"));

        assertThat(underTest.resolve(task(1L, MaintenanceTaskStatus.ACTIVE))).isEqualTo("NOT_STARTED");
    }

    @Test
    void resolveReturnsNullAndSkipsDerivationForNonDerivableLifecycleStatus() {
        assertThat(underTest.resolve(task(1L, MaintenanceTaskStatus.DISABLED))).isNull();
        assertThat(underTest.resolve(task(2L, MaintenanceTaskStatus.DELETED))).isNull();
        verifyNoInteractions(txResolver);
    }

    @Test
    void resolveDerivesForCompletedTask() {
        when(txResolver.derive(any())).thenReturn(MaintenanceTaskRunStatus.COMPLETED);

        assertThat(underTest.resolve(task(1L, MaintenanceTaskStatus.COMPLETED))).isEqualTo("COMPLETED");
    }

    @Test
    void resolveAllReturnsDerivedStatusNames() {
        when(txResolver.deriveAll(anyList())).thenReturn(Map.of(
                1L, MaintenanceTaskRunStatus.IN_PROGRESS, 2L, MaintenanceTaskRunStatus.COMPLETED));

        assertThat(underTest.resolveAll(List.of(task(1L, MaintenanceTaskStatus.ACTIVE), task(2L, MaintenanceTaskStatus.COMPLETED))))
                .containsEntry(1L, "IN_PROGRESS").containsEntry(2L, "COMPLETED");
    }

    @Test
    void resolveAllExcludesNonDerivableTasksFromDerivationAndResult() {
        when(txResolver.deriveAll(anyList())).thenReturn(Map.of(1L, MaintenanceTaskRunStatus.IN_PROGRESS));

        Map<Long, String> result = underTest.resolveAll(List.of(
                task(1L, MaintenanceTaskStatus.ACTIVE), task(2L, MaintenanceTaskStatus.DISABLED), task(3L, MaintenanceTaskStatus.DELETED)));

        assertThat(result).containsOnlyKeys(1L);
        verify(txResolver).deriveAll(argThat(derived -> derived.size() == 1 && derived.get(0).getId() == 1L));
    }

    @Test
    void resolveAllSkipsDerivationEntirelyWhenNoTaskIsDerivable() {
        assertThat(underTest.resolveAll(List.of(task(1L, MaintenanceTaskStatus.DISABLED)))).isEmpty();
        verify(txResolver, never()).deriveAll(anyList());
    }

    @Test
    void resolveAllDegradesEveryDerivableTaskWhenBatchThrows() {
        when(txResolver.deriveAll(anyList())).thenThrow(new IllegalStateException("boom"));

        Map<Long, String> result = underTest.resolveAll(List.of(
                task(1L, MaintenanceTaskStatus.ACTIVE), task(2L, MaintenanceTaskStatus.COMPLETED), task(3L, MaintenanceTaskStatus.DISABLED)));

        assertThat(result).containsEntry(1L, "NOT_STARTED").containsEntry(2L, "NOT_STARTED").doesNotContainKey(3L);
    }

    private MaintenanceWindowTask task(long id, MaintenanceTaskStatus status) {
        MaintenanceWindowTask task = new MaintenanceWindowTask();
        task.setId(id);
        task.setStatus(status);
        return task;
    }
}
