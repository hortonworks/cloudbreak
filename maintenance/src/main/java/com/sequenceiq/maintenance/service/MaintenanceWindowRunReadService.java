package com.sequenceiq.maintenance.service;

import java.util.Collection;
import java.util.List;

import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import com.sequenceiq.maintenance.api.v1.task.model.request.MaintenanceWindowRunListParams;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowRunResponse;
import com.sequenceiq.maintenance.domain.MaintenanceEnumValues;
import com.sequenceiq.maintenance.domain.MaintenanceWindowRun;
import com.sequenceiq.maintenance.repository.MaintenanceWindowRunRepository;

@Service
public class MaintenanceWindowRunReadService {

    private final MaintenanceWindowRunRepository runRepository;

    private final MaintenanceWindowRunConverter runConverter;

    @Inject
    public MaintenanceWindowRunReadService(MaintenanceWindowRunRepository runRepository, MaintenanceWindowRunConverter runConverter) {
        this.runRepository = runRepository;
        this.runConverter = runConverter;
    }

    /**
     * Transactional so the per-run {@code maintenanceWindowTask.id} can be read off the lazy proxy (FK only, no extra query)
     * while mapping to the response.
     */
    @Transactional(TxType.REQUIRED)
    public Page<MaintenanceWindowRunResponse> list(String accountId, MaintenanceWindowRunListParams params, Pageable pageable) {
        Page<MaintenanceWindowRun> page = runRepository.findByAccountIdAndFilters(
                accountId,
                params.getTaskId(),
                params.getScheduleId(),
                StringUtils.trimToNull(params.getResourceCrn()),
                MaintenanceEnumValues.toRunStatus(StringUtils.trimToNull(params.getStatus())),
                params.getWindowStartFrom(),
                params.getWindowStartTo(),
                pageable);
        return toResponsePage(page);
    }

    /**
     * Unscoped variant: restricts the page (and its count) to {@code readableResourceCrns} so an account-wide list only
     * returns runs for resources the caller may read. Returns an empty page when the set is empty rather than issuing an
     * {@code IN ()} query.
     */
    @Transactional(TxType.REQUIRED)
    public Page<MaintenanceWindowRunResponse> list(
            String accountId, MaintenanceWindowRunListParams params, Collection<String> readableResourceCrns, Pageable pageable) {
        if (readableResourceCrns.isEmpty()) {
            return Page.empty(pageable);
        }
        Page<MaintenanceWindowRun> page = runRepository.findByAccountIdAndResourceCrnInAndFilters(
                accountId,
                readableResourceCrns,
                params.getTaskId(),
                params.getScheduleId(),
                MaintenanceEnumValues.toRunStatus(StringUtils.trimToNull(params.getStatus())),
                params.getWindowStartFrom(),
                params.getWindowStartTo(),
                pageable);
        return toResponsePage(page);
    }

    public List<String> distinctResourceCrns(String accountId) {
        return runRepository.findDistinctResourceCrnsByAccountId(accountId);
    }

    private Page<MaintenanceWindowRunResponse> toResponsePage(Page<MaintenanceWindowRun> page) {
        return page.map(run -> runConverter.toResponse(run, run.getMaintenanceWindowTask().getId()));
    }
}
