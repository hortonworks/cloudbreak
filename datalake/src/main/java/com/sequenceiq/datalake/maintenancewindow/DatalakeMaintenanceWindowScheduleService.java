package com.sequenceiq.datalake.maintenancewindow;

import java.util.Objects;
import java.util.Set;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Service;

import com.sequenceiq.datalake.entity.SdxCluster;
import com.sequenceiq.datalake.repository.SdxClusterRepository;
import com.sequenceiq.maintenance.api.internal.schedule.endpoint.MaintenanceWindowScheduleInternalEndpoint;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeType;
import com.sequenceiq.maintenance.client.schedule.AbstractMaintenanceWindowScheduleService;

@Service
@ConditionalOnExpression(MaintenanceServiceConditions.URL_CONFIGURED)
public class DatalakeMaintenanceWindowScheduleService extends AbstractMaintenanceWindowScheduleService {

    private static final Logger LOGGER = LoggerFactory.getLogger(DatalakeMaintenanceWindowScheduleService.class);

    @Inject
    private MaintenanceWindowScheduleInternalEndpoint maintenanceWindowScheduleInternalEndpoint;

    @Inject
    private SdxClusterRepository sdxClusterRepository;

    @Override
    protected MaintenanceWindowScheduleInternalEndpoint scheduleInternalEndpoint() {
        return maintenanceWindowScheduleInternalEndpoint;
    }

    @Override
    protected MaintenanceScopeType scopeType() {
        return MaintenanceScopeType.DATALAKE;
    }

    /**
     * Clears the schedule for a Data Lake being deleted, unless the CRN is still owned by another live Data Lake. Resize
     * keeps the CRN on the new cluster and deletes the detached old cluster (and resize recovery deletes a cluster with
     * the same shared CRN too), so clearing unconditionally would wipe the schedule of the live, resized Data Lake.
     * Best-effort: the whole body (including the ownership lookup) is swallowed so a failure cannot fail the delete flow
     * at its final step, after the stack and RDS are already gone.
     */
    public void clearScheduleOnDelete(SdxCluster deletedCluster) {
        try {
            if (isCrnStillOwnedByAnotherLiveSdx(deletedCluster)) {
                LOGGER.info("Skipping maintenance window schedule clear for Data Lake {} because CRN {} is still owned by another "
                        + "live Data Lake (e.g. resize).", deletedCluster.getClusterName(), deletedCluster.getCrn());
                return;
            }
            clearScheduleQuietly(deletedCluster.getCrn());
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to clear maintenance window schedule for Data Lake {} (CRN {}) on delete; continuing",
                    deletedCluster.getClusterName(), deletedCluster.getCrn(), e);
        }
    }

    private boolean isCrnStillOwnedByAnotherLiveSdx(SdxCluster deletedCluster) {
        return sdxClusterRepository
                .findAllByAccountIdAndCrnAndDeletedIsNullAndDetachedIsFalse(deletedCluster.getAccountId(), Set.of(deletedCluster.getCrn()))
                .stream()
                .anyMatch(sdx -> !Objects.equals(sdx.getId(), deletedCluster.getId()));
    }
}
