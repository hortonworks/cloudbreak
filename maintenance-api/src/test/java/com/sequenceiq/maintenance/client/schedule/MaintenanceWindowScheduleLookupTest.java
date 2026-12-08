package com.sequenceiq.maintenance.client.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Objects;
import java.util.function.Supplier;

import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.maintenance.api.internal.schedule.endpoint.MaintenanceWindowScheduleInternalEndpoint;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeType;
import com.sequenceiq.maintenance.api.model.MaintenanceSubmitterService;
import com.sequenceiq.maintenance.api.v1.schedule.model.request.MaintenanceWindowEffectiveScheduleParams;
import com.sequenceiq.maintenance.api.v1.schedule.model.response.MaintenanceWindowScheduleExistenceResponse;

@ExtendWith(MockitoExtension.class)
class MaintenanceWindowScheduleLookupTest {

    private static final String ACCOUNT_ID = "acc-12345";

    private static final String ENV_CRN = "crn:cdp:environments:us-west-1:acc-12345:environment:env-1";

    private static final String DATAHUB_CRN = "crn:cdp:datahub:us-west-1:acc-12345:cluster:dh-1";

    private static final String DATALAKE_CRN = "crn:cdp:datalake:us-west-1:acc-12345:datalake:dl-1";

    private static final String FREEIPA_CRN = "crn:cdp:freeipa:us-west-1:acc-12345:freeipa:ipa-1";

    @Mock
    private MaintenanceWindowScheduleInternalEndpoint scheduleInternalEndpoint;

    private MockedStatic<ThreadBasedUserCrnProvider> userCrnProvider;

    @BeforeEach
    void setUp() {
        userCrnProvider = mockStatic(ThreadBasedUserCrnProvider.class);
        userCrnProvider.when(() -> ThreadBasedUserCrnProvider.doAsInternalActor(any(Supplier.class), eq(ACCOUNT_ID)))
                .thenAnswer(invocation -> invocation.getArgument(0, Supplier.class).get());
    }

    @AfterEach
    void tearDown() {
        userCrnProvider.close();
    }

    private static MaintenanceWindowScheduleExistenceResponse configured(boolean value) {
        return new MaintenanceWindowScheduleExistenceResponse(value);
    }

    private static MaintenanceWindowEffectiveScheduleParams paramsFor(String resourceCrn, String environmentCrn) {
        return argThat(params -> params != null
                && resourceCrn.equals(params.getResourceCrn())
                && Objects.equals(environmentCrn, params.getEnvironmentCrn()));
    }

    private static WebApplicationException serviceUnavailable() {
        return new WebApplicationException(Response.status(503).build());
    }

    private static WebApplicationException notFound() {
        return new WebApplicationException(Response.status(404).build());
    }

    @Nested
    class CloudbreakSubmitter {

        private MaintenanceWindowScheduleLookup underTest;

        @BeforeEach
        void initLookup() {
            underTest = new MaintenanceWindowScheduleLookup(scheduleInternalEndpoint, MaintenanceSubmitterService.CLOUDBREAK);
        }

        @Test
        void resolvesEffectiveScheduleWithResourceScopeInOneCall() {
            when(scheduleInternalEndpoint.hasEffectiveSchedule(eq(ACCOUNT_ID), paramsFor(DATAHUB_CRN, ENV_CRN)))
                    .thenReturn(configured(true));

            assertThat(underTest.hasConfiguredSchedule(ACCOUNT_ID, DATAHUB_CRN, ENV_CRN)).isTrue();

            verify(scheduleInternalEndpoint).hasEffectiveSchedule(eq(ACCOUNT_ID), paramsFor(DATAHUB_CRN, ENV_CRN));
        }

        /**
         * Data Lake resources are registered by the datalake submitter. Rejecting them here keeps a Data Lake CRN from
         * getting SECRET_ROTATION tasks from both services.
         */
        @Test
        void rejectsDatalakeResourceCrn() {
            assertThatThrownBy(() -> underTest.hasConfiguredSchedule(ACCOUNT_ID, DATALAKE_CRN, ENV_CRN))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(MaintenanceScopeType.DATALAKE.name());

            verify(scheduleInternalEndpoint, never()).hasEffectiveSchedule(any(), any());
        }

        @Test
        void rejectsFreeipaResourceCrn() {
            assertThatThrownBy(() -> underTest.hasConfiguredSchedule(ACCOUNT_ID, FREEIPA_CRN, ENV_CRN))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("cloudbreak")
                    .hasMessageContaining(MaintenanceScopeType.FREEIPA.name());

            verify(scheduleInternalEndpoint, never()).hasEffectiveSchedule(any(), any());
        }
    }

    @Nested
    class DatalakeSubmitter {

        private MaintenanceWindowScheduleLookup underTest;

        @BeforeEach
        void initLookup() {
            underTest = new MaintenanceWindowScheduleLookup(scheduleInternalEndpoint, MaintenanceSubmitterService.DATALAKE);
        }

        @Test
        void resolvesEffectiveScheduleWithDatalakeResourceScope() {
            when(scheduleInternalEndpoint.hasEffectiveSchedule(eq(ACCOUNT_ID), paramsFor(DATALAKE_CRN, ENV_CRN)))
                    .thenReturn(configured(true));

            assertThat(underTest.hasConfiguredSchedule(ACCOUNT_ID, DATALAKE_CRN, ENV_CRN)).isTrue();

            verify(scheduleInternalEndpoint).hasEffectiveSchedule(eq(ACCOUNT_ID), paramsFor(DATALAKE_CRN, ENV_CRN));
        }

        @Test
        void rejectsDatahubResourceCrn() {
            assertThatThrownBy(() -> underTest.hasConfiguredSchedule(ACCOUNT_ID, DATAHUB_CRN, ENV_CRN))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("datalake")
                    .hasMessageContaining(MaintenanceScopeType.DATAHUB.name());

            verify(scheduleInternalEndpoint, never()).hasEffectiveSchedule(any(), any());
        }
    }

    @Nested
    class SharedBehavior {

        private MaintenanceWindowScheduleLookup underTest;

        @BeforeEach
        void initLookup() {
            underTest = new MaintenanceWindowScheduleLookup(scheduleInternalEndpoint, MaintenanceSubmitterService.CLOUDBREAK);
        }

        @Test
        void returnsFalseWhenNoEffectiveScheduleExists() {
            when(scheduleInternalEndpoint.hasEffectiveSchedule(eq(ACCOUNT_ID), paramsFor(DATAHUB_CRN, ENV_CRN)))
                    .thenReturn(configured(false));

            assertThat(underTest.hasConfiguredSchedule(ACCOUNT_ID, DATAHUB_CRN, ENV_CRN)).isFalse();
        }

        @Test
        void propagatesError() {
            when(scheduleInternalEndpoint.hasEffectiveSchedule(eq(ACCOUNT_ID), paramsFor(DATAHUB_CRN, ENV_CRN)))
                    .thenThrow(serviceUnavailable());

            assertThatThrownBy(() -> underTest.hasConfiguredSchedule(ACCOUNT_ID, DATAHUB_CRN, ENV_CRN))
                    .isInstanceOf(WebApplicationException.class);
        }

        @Test
        void propagatesNotFoundInsteadOfTreatingItAsNoSchedule() {
            // A 404 now fails loudly rather than being swallowed as "no schedule" (deploy-skew fallback removed).
            when(scheduleInternalEndpoint.hasEffectiveSchedule(eq(ACCOUNT_ID), paramsFor(DATAHUB_CRN, ENV_CRN)))
                    .thenThrow(notFound());

            assertThatThrownBy(() -> underTest.hasConfiguredSchedule(ACCOUNT_ID, DATAHUB_CRN, ENV_CRN))
                    .isInstanceOf(WebApplicationException.class);
        }

        @Test
        void usesInternalActorWithTenantAccountId() {
            when(scheduleInternalEndpoint.hasEffectiveSchedule(eq(ACCOUNT_ID), paramsFor(DATAHUB_CRN, ENV_CRN)))
                    .thenReturn(configured(false));

            underTest.hasConfiguredSchedule(ACCOUNT_ID, DATAHUB_CRN, ENV_CRN);

            userCrnProvider.verify(() -> ThreadBasedUserCrnProvider.doAsInternalActor(any(Supplier.class), eq(ACCOUNT_ID)));
        }

        @Test
        void rejectsResourceCrnThatIsNotACrn() {
            assertThatThrownBy(() -> underTest.hasConfiguredSchedule(ACCOUNT_ID, "not-a-crn", ENV_CRN))
                    .isInstanceOf(BadRequestException.class);

            verify(scheduleInternalEndpoint, never()).hasEffectiveSchedule(any(), any());
        }
    }
}
