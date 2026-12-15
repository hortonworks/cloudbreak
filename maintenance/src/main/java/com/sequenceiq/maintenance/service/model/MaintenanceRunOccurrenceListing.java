package com.sequenceiq.maintenance.service.model;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import com.sequenceiq.maintenance.repository.model.MaintenanceRunOccurrenceSummary;
import com.sequenceiq.maintenance.repository.model.MaintenanceRunStatusTotals;

/**
 * A page of aggregated occurrences together with the status totals across every occurrence matching the same filter.
 */
public record MaintenanceRunOccurrenceListing(Page<MaintenanceRunOccurrenceSummary> page, MaintenanceRunStatusTotals totals) {

    public static MaintenanceRunOccurrenceListing empty(Pageable pageable) {
        return new MaintenanceRunOccurrenceListing(Page.empty(pageable), MaintenanceRunStatusTotals.empty());
    }
}
