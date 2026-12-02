package com.sequenceiq.maintenance.client.schedule;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.maintenance.api.internal.schedule.endpoint.MaintenanceWindowScheduleInternalEndpoint;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeTypes;
import com.sequenceiq.maintenance.api.model.MaintenanceSubmitterService;
import com.sequenceiq.maintenance.api.util.MaintenanceNotFoundExceptions;
import com.sequenceiq.maintenance.api.v1.schedule.model.request.MaintenanceWindowEffectiveScheduleParams;

/**
 * Resolves whether a maintenance window schedule exists for a resource (resource → environment → tenant).
 * Shared by submitter services; {@link MaintenanceSubmitterService} defines which resource scopes each service owns.
 */
public class MaintenanceWindowScheduleLookup {

    private static final Logger LOGGER = LoggerFactory.getLogger(MaintenanceWindowScheduleLookup.class);

    private final MaintenanceWindowScheduleInternalEndpoint scheduleInternalEndpoint;

    private final MaintenanceSubmitterService submitter;

    public MaintenanceWindowScheduleLookup(
            MaintenanceWindowScheduleInternalEndpoint scheduleInternalEndpoint,
            MaintenanceSubmitterService submitter) {
        this.scheduleInternalEndpoint = scheduleInternalEndpoint;
        this.submitter = submitter;
    }

    /**
     * Returns true when a schedule exists at resource, environment, or tenant scope (most specific wins at dispatch time).
     *
     * @param tenantAccountId account id used for TENANT scope lookup and internal actor context (not inferred from the caller CRN)
     * @param resourceCrn CRN of the resource registering maintenance tasks; scope is derived from the CRN
     * @throws IllegalArgumentException if {@code resourceCrn} resolves to a scope this submitter does not own
     */
    public boolean hasConfiguredSchedule(String tenantAccountId, String resourceCrn, String environmentCrn) {
        return ThreadBasedUserCrnProvider.doAsInternalActor(
                () -> hasConfiguredScheduleInternal(tenantAccountId, resourceCrn, environmentCrn),
                tenantAccountId);
    }

    private boolean hasConfiguredScheduleInternal(String tenantAccountId, String resourceCrn, String environmentCrn) {
        submitter.validateResourceScope(resourceCrn, MaintenanceScopeTypes.fromResourceCrn(resourceCrn));
        MaintenanceWindowEffectiveScheduleParams params = new MaintenanceWindowEffectiveScheduleParams();
        params.setResourceCrn(resourceCrn);
        params.setEnvironmentCrn(environmentCrn);
        try {
            return scheduleInternalEndpoint.hasEffectiveSchedule(tenantAccountId, params).isConfigured();
        } catch (RuntimeException e) {
            if (MaintenanceNotFoundExceptions.isNotFound(e)) {
                // TODO CB-36049 remove once maintenance exposes /effective/exists everywhere
                LOGGER.warn("Effective maintenance schedule endpoint returned not-found for accountId={} resourceCrn={}; "
                        + "treating as no schedule and skipping registration this tick", tenantAccountId, resourceCrn);
                return false;
            }
            LOGGER.warn("Failed to resolve effective maintenance schedule for accountId={} resourceCrn={}",
                    tenantAccountId, resourceCrn, e);
            throw e;
        }
    }
}
