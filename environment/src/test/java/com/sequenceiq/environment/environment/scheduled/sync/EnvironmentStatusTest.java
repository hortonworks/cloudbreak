package com.sequenceiq.environment.environment.scheduled.sync;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.quartz.JobExecutionContext;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.PropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import com.sequenceiq.cloudbreak.event.ResourceEvent;
import com.sequenceiq.environment.environment.EnvironmentStatus;
import com.sequenceiq.environment.environment.domain.Environment;
import com.sequenceiq.environment.environment.service.EnvironmentService;
import com.sequenceiq.environment.environment.service.EnvironmentStatusUpdateService;
import com.sequenceiq.environment.environment.service.freeipa.FreeIpaService;
import com.sequenceiq.flow.core.FlowLogService;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.Status;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.describe.DescribeFreeIpaResponse;

@ExtendWith({SpringExtension.class, MockitoExtension.class})
@SpringBootTest(classes = EnvironmentStatusTest.TestAppContext.class)
class EnvironmentStatusTest {

    private static final Long ENVIRONMENT_ID = 123L;

    @Inject
    private EnvironmentStatusCheckerJob underTest;

    @MockitoBean
    private FlowLogService flowLogService;

    @MockitoBean
    private EnvironmentService environmentService;

    @MockitoBean
    private FreeIpaService freeIpaService;

    @MockitoBean
    private EnvironmentStatusUpdateService environmentStatusUpdateService;

    @MockitoBean
    private EnvironmentJobService environmentJobService;

    @Mock
    private JobExecutionContext jobExecutionContext;

    private Environment environment;

    @BeforeEach
    void setUp() {
        underTest.setLocalId(ENVIRONMENT_ID.toString());

        environment = new Environment();
        environment.setId(ENVIRONMENT_ID);
        environment.setCreator("creator");
        environment.setResourceCrn("crn:env");
        environment.setAccountId("cloudera");

        when(environmentService.findEnvironmentById(ENVIRONMENT_ID)).thenReturn(Optional.of(environment));
        when(flowLogService.isOtherFlowRunning(ENVIRONMENT_ID)).thenReturn(false);
    }

    @Test
    @DisplayName(
            "GIVEN an available environment " +
            "WHEN FreeIpa is available " +
            "THEN environment status should not be updated"
    )
    void available() {
        environment.setStatus(EnvironmentStatus.AVAILABLE);
        setFreeIpaStatus(Status.AVAILABLE);
        underTest.executeJob(jobExecutionContext);

        verify(environmentStatusUpdateService, never()).updateEnvironmentStatusAndNotify(eq(environment), any(), any());
    }

    @Test
    @DisplayName(
            "GIVEN an available environment " +
            "WHEN FreeIpa is deleted on provider side " +
            "THEN environment status should be updated"
    )
    void deleted() {
        environment.setStatus(EnvironmentStatus.AVAILABLE);
        setFreeIpaStatus(Status.DELETED_ON_PROVIDER_SIDE);
        underTest.executeJob(jobExecutionContext);

        verify(environmentStatusUpdateService).updateEnvironmentStatusAndNotify(
                environment,
                EnvironmentStatus.FREEIPA_DELETED_ON_PROVIDER_SIDE,
                ResourceEvent.ENVIRONMENT_SYNC_FINISHED);
    }

    @Test
    @DisplayName(
            "GIVEN an environment with FreeIpa deleted on provider side " +
                    "WHEN FreeIpa is available again (e.g. after rebuild) " +
                    "THEN environment status should be updated to available"
    )
    void recoveredAfterFreeIpaRebuild() {
        environment.setStatus(EnvironmentStatus.FREEIPA_DELETED_ON_PROVIDER_SIDE);
        setFreeIpaStatus(Status.AVAILABLE);
        underTest.executeJob(jobExecutionContext);

        verify(environmentStatusUpdateService).updateEnvironmentStatusAndNotify(
                environment,
                EnvironmentStatus.AVAILABLE,
                ResourceEvent.ENVIRONMENT_SYNC_FINISHED);
    }

    @Test
    void freeIpaDeletedOnProviderSideIsNotSkippedFromStatusChecker() {
        assertFalse(EnvironmentStatus.skipFromStatusChecker().contains(EnvironmentStatus.FREEIPA_DELETED_ON_PROVIDER_SIDE));
    }

    private void setFreeIpaStatus(Status freeIpaStatus) {
        DescribeFreeIpaResponse freeIpaResponse = new DescribeFreeIpaResponse();
        freeIpaResponse.setStatus(freeIpaStatus);
        when(freeIpaService.internalDescribe(environment.getResourceCrn(), environment.getAccountId())).thenReturn(Optional.of(freeIpaResponse));
    }

    @Configuration
    @Import({
            EnvironmentStatusCheckerJob.class,
            EnvironmentSyncService.class,
            AutoSyncConfig.class
    })
    @PropertySource("classpath:application.yml")
    static class TestAppContext {

    }
}
