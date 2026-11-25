package com.sequenceiq.environment.environment.flow.deletion.handler;

import static com.sequenceiq.environment.environment.flow.deletion.event.EnvDeleteHandlerSelectors.DELETE_MAINTENANCE_WINDOW_SCHEDULE_EVENT;
import static com.sequenceiq.environment.environment.flow.deletion.event.EnvDeleteStateSelectors.FINISH_ENV_DELETE_EVENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import com.sequenceiq.cloudbreak.common.event.Selectable;
import com.sequenceiq.cloudbreak.eventbus.Event;
import com.sequenceiq.environment.environment.dto.EnvironmentDeletionDto;
import com.sequenceiq.environment.environment.dto.EnvironmentDto;
import com.sequenceiq.environment.environment.flow.deletion.event.EnvDeleteEvent;
import com.sequenceiq.environment.maintenancewindow.EnvironmentMaintenanceWindowScheduleService;
import com.sequenceiq.flow.reactor.api.handler.HandlerEvent;

@ExtendWith(MockitoExtension.class)
class MaintenanceWindowScheduleDeleteHandlerTest {

    private static final Long ENV_ID = 123L;

    private static final String ENV_NAME = "test-env";

    private static final String ENV_CRN = "crn:cdp:environments:us-west-1:acc:environment:env-1";

    @Mock
    private ObjectProvider<EnvironmentMaintenanceWindowScheduleService> maintenanceWindowScheduleService;

    @InjectMocks
    private MaintenanceWindowScheduleDeleteHandler underTest;

    private EnvironmentDto environmentDto;

    @BeforeEach
    void setUp() {
        environmentDto = EnvironmentDto.builder()
                .withId(ENV_ID)
                .withName(ENV_NAME)
                .withResourceCrn(ENV_CRN)
                .build();
    }

    @Test
    void selectorReturnsDeleteMaintenanceWindowScheduleEvent() {
        assertThat(underTest.selector()).isEqualTo(DELETE_MAINTENANCE_WINDOW_SCHEDULE_EVENT.selector());
    }

    @Test
    void doAcceptClearsScheduleThenAdvancesToFinish() {
        EnvironmentMaintenanceWindowScheduleService scheduleService = mock(EnvironmentMaintenanceWindowScheduleService.class);
        doAnswer(invocation -> {
            invocation.<Consumer<EnvironmentMaintenanceWindowScheduleService>>getArgument(0).accept(scheduleService);
            return null;
        }).when(maintenanceWindowScheduleService).ifAvailable(any());

        Selectable result = underTest.doAccept(handlerEvent(false));

        verify(scheduleService).deleteEnvironmentScheduleQuietly(ENV_CRN);
        assertFinishEvent(result, false);
    }

    @Test
    void doAcceptAdvancesToFinishWhenScheduleServiceUnavailable() {
        // ifAvailable is a no-op by default (maintenance service not configured)
        Selectable result = underTest.doAccept(handlerEvent(false));

        assertFinishEvent(result, false);
    }

    @Test
    void doAcceptPropagatesForceDelete() {
        Selectable result = underTest.doAccept(handlerEvent(true));

        assertFinishEvent(result, true);
    }

    @Test
    void defaultFailureEventAdvancesToFinishWithoutTouchingTheScheduleService() {
        Selectable result = underTest.defaultFailureEvent(ENV_ID, new RuntimeException("boom"), new Event<>(deletionDto(false)));

        assertFinishEvent(result, false);
        verifyNoInteractions(maintenanceWindowScheduleService);
    }

    private HandlerEvent<EnvironmentDeletionDto> handlerEvent(boolean forceDelete) {
        return new HandlerEvent<>(new Event<>(deletionDto(forceDelete)));
    }

    private EnvironmentDeletionDto deletionDto(boolean forceDelete) {
        return EnvironmentDeletionDto.builder()
                .withEnvironmentDto(environmentDto)
                .withForceDelete(forceDelete)
                .build();
    }

    private static void assertFinishEvent(Selectable result, boolean forceDelete) {
        assertThat(result.getSelector()).isEqualTo(FINISH_ENV_DELETE_EVENT.selector());
        EnvDeleteEvent envDeleteEvent = (EnvDeleteEvent) result;
        assertThat(envDeleteEvent.getResourceId()).isEqualTo(ENV_ID);
        assertThat(envDeleteEvent.getResourceCrn()).isEqualTo(ENV_CRN);
        assertThat(envDeleteEvent.getResourceName()).isEqualTo(ENV_NAME);
        assertThat(envDeleteEvent.isForceDelete()).isEqualTo(forceDelete);
    }
}
