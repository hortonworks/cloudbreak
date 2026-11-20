package com.sequenceiq.maintenance.controller;

import static com.sequenceiq.maintenance.authorization.MaintenanceWindowScheduleAccessMode.READ;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Controller;

import com.sequenceiq.authorization.annotation.CustomPermissionCheck;
import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.maintenance.api.v1.task.endpoint.MaintenanceWindowTaskV1Endpoint;
import com.sequenceiq.maintenance.api.v1.task.model.request.MaintenanceWindowTaskListParams;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowTaskDependencyResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowTaskResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowTaskV1ListResponse;
import com.sequenceiq.maintenance.authorization.MaintenanceWindowScheduleAuthorizationService;
import com.sequenceiq.maintenance.authorization.MaintenanceWindowScheduleEntitlementService;
import com.sequenceiq.maintenance.service.MaintenanceWindowListV1Converter;
import com.sequenceiq.maintenance.service.MaintenanceWindowTaskService;

@Controller
public class MaintenanceWindowTaskController implements MaintenanceWindowTaskV1Endpoint {

    private final MaintenanceWindowTaskService taskService;

    private final MaintenanceWindowScheduleAuthorizationService scheduleAuthorization;

    private final MaintenanceWindowScheduleEntitlementService scheduleEntitlementService;

    private final MaintenanceWindowListV1Converter listConverter;

    public MaintenanceWindowTaskController(
            MaintenanceWindowTaskService taskService,
            MaintenanceWindowScheduleAuthorizationService scheduleAuthorization,
            MaintenanceWindowScheduleEntitlementService scheduleEntitlementService,
            MaintenanceWindowListV1Converter listConverter) {
        this.taskService = taskService;
        this.scheduleAuthorization = scheduleAuthorization;
        this.scheduleEntitlementService = scheduleEntitlementService;
        this.listConverter = listConverter;
    }

    @Override
    @CustomPermissionCheck
    public MaintenanceWindowTaskV1ListResponse list(MaintenanceWindowTaskListParams params, Integer page, Integer size) {
        String accountId = ThreadBasedUserCrnProvider.getAccountId();
        scheduleEntitlementService.verifyEntitled(accountId);
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        Page<MaintenanceWindowTaskResponse> result;
        Set<String> readableResourceCrns;
        Set<String> resolvedResourceCrns;
        if (StringUtils.isNotBlank(params.getResourceCrn())) {
            scheduleAuthorization.authorizeResourceCrnOrTenant(accountId, params.getResourceCrn(), READ);
            result = taskService.list(accountId, params, pageable);
            // Only the listed resource's readability was decided (and it is readable).
            readableResourceCrns = Set.of(params.getResourceCrn());
            resolvedResourceCrns = readableResourceCrns;
        } else {
            // Unscoped: constrain the page to resources the caller may read, rather than granting an account-wide read
            // via tenant READ (a filter narrowed only by taskType/workItemId must not expose unreadable resources' tasks).
            List<String> accountResourceCrns = taskService.distinctResourceCrns(accountId);
            readableResourceCrns = scheduleAuthorization.filterReadableResourceCrns(accountResourceCrns);
            // The whole account resource universe was readability-decided, so a dependency not in the readable set is
            // already known unreadable — no second UMS check is needed for it.
            resolvedResourceCrns = Set.copyOf(accountResourceCrns);
            result = taskService.list(accountId, params, readableResourceCrns, pageable);
        }
        // A task's dependsOn may point at a different resource in the same account; authorizing the listed resource does
        // not authorize the nested one, so surface the dependency only when its resource is also readable.
        return listConverter.toTaskListResponse(
                result, readableDependencyResourceCrns(result, readableResourceCrns, resolvedResourceCrns));
    }

    /**
     * Resolves which of the page's {@code dependsOn} resources the caller may read. A dependency whose resource is
     * already decided-readable ({@code readableResourceCrns}) is kept; one whose resource was decided but is not
     * readable ({@code resolvedResourceCrns} minus readable) is dropped; only genuinely undecided CRNs (reachable only
     * from the scoped path, where a cross-resource dependency's readability was never computed) are batch-checked.
     */
    private Set<String> readableDependencyResourceCrns(
            Page<MaintenanceWindowTaskResponse> result, Set<String> readableResourceCrns, Set<String> resolvedResourceCrns) {
        Set<String> readableDependencyResourceCrns = new HashSet<>();
        Set<String> undecidedDependencyResourceCrns = new HashSet<>();
        result.getContent().stream()
                .map(MaintenanceWindowTaskResponse::getDependsOn)
                .filter(Objects::nonNull)
                .map(MaintenanceWindowTaskDependencyResponse::getResourceCrn)
                .filter(StringUtils::isNotBlank)
                .forEach(dependencyResourceCrn -> {
                    if (readableResourceCrns.contains(dependencyResourceCrn)) {
                        readableDependencyResourceCrns.add(dependencyResourceCrn);
                    } else if (!resolvedResourceCrns.contains(dependencyResourceCrn)) {
                        undecidedDependencyResourceCrns.add(dependencyResourceCrn);
                    }
                    // else: resource was decided and is not readable — drop without re-checking.
                });
        if (!undecidedDependencyResourceCrns.isEmpty()) {
            readableDependencyResourceCrns.addAll(scheduleAuthorization.filterReadableResourceCrns(undecidedDependencyResourceCrns));
        }
        return readableDependencyResourceCrns;
    }
}
