package com.sequenceiq.freeipa.maintenancewindow;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.create.FreeIpaMaintenanceWindowScheduleRequest;
import com.sequenceiq.maintenance.api.internal.schedule.endpoint.MaintenanceWindowScheduleInternalEndpoint;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeType;

@ExtendWith(MockitoExtension.class)
class FreeIpaMaintenanceWindowScheduleServiceTest {

    private static final String ACCOUNT_ID = "acc";

    private static final String CRN = "crn:cdp:freeipa:us-west-1:" + ACCOUNT_ID + ":freeipa:fi-1";

    private static final String USER_CRN = "crn:cdp:iam:us-west-1:" + ACCOUNT_ID + ":user:1";

    @Mock
    private MaintenanceWindowScheduleInternalEndpoint scheduleInternalEndpoint;

    @InjectMocks
    private FreeIpaMaintenanceWindowScheduleService underTest;

    @Test
    void createScheduleIfPresentCreatesSchedule() {
        ThreadBasedUserCrnProvider.doAs(USER_CRN, () -> underTest.createScheduleIfPresent(CRN, new FreeIpaMaintenanceWindowScheduleRequest()));

        verify(scheduleInternalEndpoint).create(eq(ACCOUNT_ID), eq(USER_CRN), any());
    }

    @Test
    void createScheduleIfPresentIsNoOpWhenRequestNull() {
        underTest.createScheduleIfPresent(CRN, null);

        verify(scheduleInternalEndpoint, never()).create(any(), any(), any());
    }

    @Test
    void clearScheduleQuietlyDeletesSchedule() {
        ThreadBasedUserCrnProvider.doAs(USER_CRN, () -> underTest.clearScheduleQuietly(CRN));

        verify(scheduleInternalEndpoint).delete(ACCOUNT_ID, USER_CRN, MaintenanceScopeType.FREEIPA.name(), CRN);
    }
}
