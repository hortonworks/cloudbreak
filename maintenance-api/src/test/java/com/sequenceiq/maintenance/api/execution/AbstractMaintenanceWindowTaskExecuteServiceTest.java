package com.sequenceiq.maintenance.api.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.flow.api.model.FlowType;
import com.sequenceiq.maintenance.api.execution.model.MaintenanceTaskDispatchRequestBase;

class AbstractMaintenanceWindowTaskExecuteServiceTest {

    private static final String TASK_TYPE = "SECRET_ROTATION";

    @Test
    void executeDelegatesToHandlerForKnownTaskType() {
        MaintenanceWindowTaskExecuteHandler<TestDispatchRequest> handler = handler(TASK_TYPE);
        TestDispatchRequest request = request(TASK_TYPE);
        FlowIdentifier flowIdentifier = new FlowIdentifier(FlowType.FLOW_CHAIN, "pollable-1");
        when(handler.execute(request)).thenReturn(flowIdentifier);

        FlowIdentifier result = serviceWith(List.of(handler)).execute(request);

        assertThat(result).isSameAs(flowIdentifier);
        verify(handler).execute(request);
    }

    @Test
    void executeRejectsUnsupportedTaskType() {
        MaintenanceWindowTaskExecuteHandler<TestDispatchRequest> handler = handler(TASK_TYPE);

        assertThatThrownBy(() -> serviceWith(List.of(handler)).execute(request("OTHER")))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("OTHER");
    }

    @Test
    void executeFailsClearlyWhenHandlersNeverInitialized() {
        AbstractMaintenanceWindowTaskExecuteService<TestDispatchRequest> uninitialized =
                new AbstractMaintenanceWindowTaskExecuteService<>() {
                };

        assertThatThrownBy(() -> uninitialized.execute(request(TASK_TYPE)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not initialized");
    }

    @Test
    void constructorRejectsDuplicateTaskTypeHandlers() {
        assertThatThrownBy(() -> serviceWith(List.of(handler(TASK_TYPE), handler(TASK_TYPE))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate key");
    }

    @SuppressWarnings("unchecked")
    private static MaintenanceWindowTaskExecuteHandler<TestDispatchRequest> handler(String taskType) {
        MaintenanceWindowTaskExecuteHandler<TestDispatchRequest> handler = mock(MaintenanceWindowTaskExecuteHandler.class);
        when(handler.taskType()).thenReturn(taskType);
        return handler;
    }

    private static AbstractMaintenanceWindowTaskExecuteService<TestDispatchRequest> serviceWith(
            List<MaintenanceWindowTaskExecuteHandler<TestDispatchRequest>> handlers) {
        return new AbstractMaintenanceWindowTaskExecuteService<>(handlers) {
        };
    }

    private static TestDispatchRequest request(String taskType) {
        TestDispatchRequest request = new TestDispatchRequest();
        request.setTaskType(taskType);
        return request;
    }

    private static final class TestDispatchRequest extends MaintenanceTaskDispatchRequestBase {

        private String resourceCrn;

        @Override
        public String getResourceCrn() {
            return resourceCrn;
        }

        @Override
        public void setResourceCrn(String resourceCrn) {
            this.resourceCrn = resourceCrn;
        }
    }
}
