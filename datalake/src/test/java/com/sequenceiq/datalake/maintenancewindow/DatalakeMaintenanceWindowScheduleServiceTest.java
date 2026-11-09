package com.sequenceiq.datalake.maintenancewindow;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.datalake.entity.SdxCluster;
import com.sequenceiq.datalake.repository.SdxClusterRepository;
import com.sequenceiq.maintenance.api.internal.schedule.endpoint.MaintenanceWindowScheduleInternalEndpoint;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeType;

@ExtendWith(MockitoExtension.class)
class DatalakeMaintenanceWindowScheduleServiceTest {

    private static final String ACCOUNT_ID = "acc";

    private static final String CRN = "crn:cdp:datalake:us-west-1:" + ACCOUNT_ID + ":datalake:dl-1";

    private static final String USER_CRN = "crn:cdp:iam:us-west-1:" + ACCOUNT_ID + ":user:1";

    @Mock
    private MaintenanceWindowScheduleInternalEndpoint scheduleInternalEndpoint;

    @Mock
    private SdxClusterRepository sdxClusterRepository;

    @InjectMocks
    private DatalakeMaintenanceWindowScheduleService underTest;

    @Test
    void clearScheduleOnDeleteClearsWhenNoOtherLiveSdxOwnsCrn() {
        SdxCluster deleted = cluster(1L, false);
        when(sdxClusterRepository.findAllByAccountIdAndCrnAndDeletedIsNullAndDetachedIsFalse(ACCOUNT_ID, Set.of(CRN)))
                .thenReturn(List.of(deleted));

        ThreadBasedUserCrnProvider.doAs(USER_CRN, () -> underTest.clearScheduleOnDelete(deleted));

        verify(scheduleInternalEndpoint).delete(ACCOUNT_ID, USER_CRN, MaintenanceScopeType.DATALAKE.name(), CRN);
    }

    @Test
    void clearScheduleOnDeleteSkipsWhenCrnStillOwnedByResizedCluster() {
        SdxCluster detachedOld = cluster(1L, true);
        SdxCluster liveResized = cluster(2L, false);
        when(sdxClusterRepository.findAllByAccountIdAndCrnAndDeletedIsNullAndDetachedIsFalse(ACCOUNT_ID, Set.of(CRN)))
                .thenReturn(List.of(liveResized));

        underTest.clearScheduleOnDelete(detachedOld);

        verify(scheduleInternalEndpoint, never()).delete(any(), any(), any(), any());
    }

    @Test
    void clearScheduleOnDeleteSwallowsOwnershipLookupError() {
        SdxCluster deleted = cluster(1L, false);
        when(sdxClusterRepository.findAllByAccountIdAndCrnAndDeletedIsNullAndDetachedIsFalse(ACCOUNT_ID, Set.of(CRN)))
                .thenThrow(new RuntimeException("db down"));

        // The ownership lookup failing must not fail the delete flow's final step.
        assertThatCode(() -> underTest.clearScheduleOnDelete(deleted)).doesNotThrowAnyException();

        verify(scheduleInternalEndpoint, never()).delete(any(), any(), any(), any());
    }

    @Test
    void clearScheduleQuietlyDeletesSchedule() {
        ThreadBasedUserCrnProvider.doAs(USER_CRN, () -> underTest.clearScheduleQuietly(CRN));

        verify(scheduleInternalEndpoint).delete(ACCOUNT_ID, USER_CRN, MaintenanceScopeType.DATALAKE.name(), CRN);
    }

    private static SdxCluster cluster(long id, boolean detached) {
        SdxCluster cluster = new SdxCluster();
        cluster.setId(id);
        cluster.setAccountId(ACCOUNT_ID);
        cluster.setCrn(CRN);
        cluster.setClusterName("dl");
        cluster.setDetached(detached);
        return cluster;
    }
}
