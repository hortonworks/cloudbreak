package com.sequenceiq.maintenance.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

/**
 * Guards the implicit coupling between the API-facing {@code api.model} task enums (validated by {@code @OneOfEnum} on
 * the task-list {@code status}/{@code taskKind} filters) and these domain enums (persisted and used by the repository
 * query). {@link MaintenanceEnumValues#toTaskStatus(String)} / {@link MaintenanceEnumValues#toTaskKind(String)} bridge
 * them by name, so if a pair diverges a value that passes {@code @OneOfEnum} would reach {@code valueOf(...)} and throw,
 * surfacing as a 500 instead of a clean 400. Mirrors {@code MaintenanceRunStatusParityTest} for the run-status enum.
 */
class MaintenanceTaskEnumParityTest {

    @Test
    void apiAndDomainTaskStatusConstantsMatch() {
        Set<String> domainNames = Arrays.stream(MaintenanceTaskStatus.values())
                .map(Enum::name)
                .collect(Collectors.toSet());
        Set<String> apiNames = Arrays.stream(com.sequenceiq.maintenance.api.model.MaintenanceTaskStatus.values())
                .map(Enum::name)
                .collect(Collectors.toSet());

        assertThat(domainNames).isEqualTo(apiNames);
    }

    @Test
    void apiAndDomainTaskKindConstantsMatch() {
        Set<String> domainNames = Arrays.stream(MaintenanceTaskKind.values())
                .map(Enum::name)
                .collect(Collectors.toSet());
        Set<String> apiNames = Arrays.stream(com.sequenceiq.maintenance.api.model.MaintenanceTaskKind.values())
                .map(Enum::name)
                .collect(Collectors.toSet());

        assertThat(domainNames).isEqualTo(apiNames);
    }
}
