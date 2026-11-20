package com.sequenceiq.maintenance.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

/**
 * Guards the implicit coupling between the API-facing {@code api.model.MaintenanceRunStatus} (validated by
 * {@code @OneOfEnum} on the run-list status filter) and this domain enum (persisted and used by the repository query).
 * {@link MaintenanceEnumValues#toRunStatus(String)} bridges them by name, so if the two diverge a value that passes
 * {@code @OneOfEnum} would reach {@code MaintenanceRunStatus.valueOf(...)} and throw, surfacing as a 500 instead of a
 * clean 400. Keeping the constant sets identical keeps that bridge total.
 */
class MaintenanceRunStatusParityTest {

    @Test
    void apiAndDomainRunStatusConstantsMatch() {
        Set<String> domainNames = Arrays.stream(MaintenanceRunStatus.values())
                .map(Enum::name)
                .collect(Collectors.toSet());
        Set<String> apiNames = Arrays.stream(com.sequenceiq.maintenance.api.model.MaintenanceRunStatus.values())
                .map(Enum::name)
                .collect(Collectors.toSet());

        assertThat(domainNames).isEqualTo(apiNames);
    }
}
