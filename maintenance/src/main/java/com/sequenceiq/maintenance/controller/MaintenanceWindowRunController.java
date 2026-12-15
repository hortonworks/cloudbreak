package com.sequenceiq.maintenance.controller;

import static com.sequenceiq.maintenance.authorization.MaintenanceWindowScheduleAccessMode.READ;

import java.util.List;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Controller;

import com.sequenceiq.authorization.annotation.CustomPermissionCheck;
import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeType;
import com.sequenceiq.maintenance.api.v1.task.endpoint.MaintenanceWindowRunV1Endpoint;
import com.sequenceiq.maintenance.api.v1.task.model.request.MaintenanceWindowRunListParams;
import com.sequenceiq.maintenance.api.v1.task.model.request.MaintenanceWindowRunOccurrenceListParams;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowRunOccurrenceV1ListResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowRunV1ListResponse;
import com.sequenceiq.maintenance.authorization.MaintenanceWindowScheduleAuthorizationService;
import com.sequenceiq.maintenance.authorization.MaintenanceWindowScheduleEntitlementService;
import com.sequenceiq.maintenance.service.MaintenanceWindowListV1Converter;
import com.sequenceiq.maintenance.service.MaintenanceWindowRunReadService;

@Controller
public class MaintenanceWindowRunController implements MaintenanceWindowRunV1Endpoint {

    private final MaintenanceWindowRunReadService runReadService;

    private final MaintenanceWindowScheduleAuthorizationService scheduleAuthorization;

    private final MaintenanceWindowScheduleEntitlementService scheduleEntitlementService;

    private final MaintenanceWindowListV1Converter listConverter;

    public MaintenanceWindowRunController(
            MaintenanceWindowRunReadService runReadService,
            MaintenanceWindowScheduleAuthorizationService scheduleAuthorization,
            MaintenanceWindowScheduleEntitlementService scheduleEntitlementService,
            MaintenanceWindowListV1Converter listConverter) {
        this.runReadService = runReadService;
        this.scheduleAuthorization = scheduleAuthorization;
        this.scheduleEntitlementService = scheduleEntitlementService;
        this.listConverter = listConverter;
    }

    @Override
    @CustomPermissionCheck
    public MaintenanceWindowRunV1ListResponse list(MaintenanceWindowRunListParams params, Integer page, Integer size) {
        String accountId = ThreadBasedUserCrnProvider.getAccountId();
        scheduleEntitlementService.verifyEntitled(accountId);
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "windowStart", "id"));
        if (StringUtils.isNotBlank(params.getResourceCrn())) {
            scheduleAuthorization.authorizeResourceCrnOrTenant(accountId, params.getResourceCrn(), READ);
            return listConverter.toRunListResponse(runReadService.list(accountId, params, pageable));
        }
        // Unscoped: constrain the page to resources the caller may read, rather than granting an account-wide read via
        // tenant READ (a request narrowed only by taskId/scheduleId must not expose unreadable resources' run history).
        Set<String> readableResourceCrns = scheduleAuthorization.filterReadableResourceCrns(runReadService.distinctResourceCrns(accountId));
        return listConverter.toRunListResponse(runReadService.list(accountId, params, readableResourceCrns, pageable));
    }

    @Override
    @CustomPermissionCheck
    public MaintenanceWindowRunOccurrenceV1ListResponse listOccurrences(MaintenanceWindowRunOccurrenceListParams params, Integer page,
            Integer size) {
        String accountId = ThreadBasedUserCrnProvider.getAccountId();
        scheduleEntitlementService.verifyEntitled(accountId);
        String environmentCrn = StringUtils.trimToNull(params.getEnvironmentCrn());
        List<String> candidateResourceCrns;
        if (environmentCrn != null) {
            // Validates the CRN (account, resource type) and requires READ on the environment before listing its resources.
            scheduleAuthorization.authorizeScopeOrTenant(accountId, MaintenanceScopeType.ENVIRONMENT, environmentCrn, READ);
            candidateResourceCrns = runReadService.distinctResourceCrns(accountId, environmentCrn);
        } else {
            candidateResourceCrns = runReadService.distinctResourceCrns(accountId);
        }
        // Occurrence counts only include runs of resources the caller may read, so an aggregate never reveals activity on
        // unreadable resources (environment READ does not imply READ on every resource in it).
        Set<String> readableResourceCrns = scheduleAuthorization.filterReadableResourceCrns(candidateResourceCrns);
        return listConverter.toRunOccurrenceListResponse(
                runReadService.listOccurrences(accountId, params, readableResourceCrns, PageRequest.of(page, size)));
    }
}
