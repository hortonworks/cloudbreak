package com.sequenceiq.cloudbreak.maintenancewindow;

import static com.sequenceiq.cloudbreak.maintenancewindow.MaintenanceTaskDispatchRequestTestBuilder.aDispatchRequest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.api.v1.maintenance.model.MaintenanceTaskDispatchRequest;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowSecretRotationSupport;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.flow.api.model.FlowType;
import com.sequenceiq.maintenance.api.execution.MaintenanceWindowTaskExecuteHandler;

/**
 * This submitter's thin shim over {@code AbstractMaintenanceWindowTaskExecuteService}: exercises the real handler
 * map built via constructor injection (shared routing is covered in maintenance-api) so this submitter stays wired in.
 */
@ExtendWith(MockitoExtension.class)
class MaintenanceWindowTaskExecuteServiceTest {

    @Mock
    private MaintenanceWindowTaskExecuteHandler<MaintenanceTaskDispatchRequest> secretRotationHandler;

    private MaintenanceWindowTaskExecuteService underTest;

    @BeforeEach
    void setUp() {
        when(secretRotationHandler.taskType()).thenReturn(MaintenanceWindowSecretRotationSupport.TASK_TYPE);
        underTest = new MaintenanceWindowTaskExecuteService(List.of(secretRotationHandler));
    }

    @Test
    void executeDelegatesToHandlerForKnownTaskType() {
        MaintenanceTaskDispatchRequest request = aDispatchRequest().build();
        FlowIdentifier flowIdentifier = new FlowIdentifier(FlowType.FLOW_CHAIN, "pollable-1");
        when(secretRotationHandler.execute(request)).thenReturn(flowIdentifier);

        assertThat(underTest.execute(request)).isSameAs(flowIdentifier);
        verify(secretRotationHandler).execute(request);
    }

    @Test
    void executeRejectsUnsupportedTaskType() {
        MaintenanceTaskDispatchRequest request = aDispatchRequest().withTaskType("OTHER").build();

        assertThatThrownBy(() -> underTest.execute(request)).isInstanceOf(BadRequestException.class);
    }
}
