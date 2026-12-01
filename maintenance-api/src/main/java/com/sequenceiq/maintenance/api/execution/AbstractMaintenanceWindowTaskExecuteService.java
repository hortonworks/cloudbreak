package com.sequenceiq.maintenance.api.execution;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.maintenance.api.execution.model.MaintenanceTaskDispatchRequestBase;

/**
 * Shared routing for maintenance window dispatch requests: picks the {@link MaintenanceWindowTaskExecuteHandler}
 * registered for the request's {@code task_type} and delegates to it. Each submitter (Cloudbreak, Data Lake, FreeIPA)
 * provides a thin {@code @Service} subclass bound to its own dispatch request type and injecting that type's handlers;
 * the routing logic lives here so the submitters cannot drift.
 *
 * @param <R> submitter-specific dispatch request type
 */
public abstract class AbstractMaintenanceWindowTaskExecuteService<R extends MaintenanceTaskDispatchRequestBase> {

    private Map<String, MaintenanceWindowTaskExecuteHandler<R>> handlersByTaskType;

    protected AbstractMaintenanceWindowTaskExecuteService() {
    }

    protected AbstractMaintenanceWindowTaskExecuteService(List<MaintenanceWindowTaskExecuteHandler<R>> handlers) {
        initHandlers(handlers);
    }

    /**
     * Builds the task-type routing map. Call from a constructor (constructor injection) or from a {@code @PostConstruct}
     * method after field injection — modules that disable constructor injection use the latter.
     */
    protected final void initHandlers(List<MaintenanceWindowTaskExecuteHandler<R>> handlers) {
        this.handlersByTaskType = handlers.stream()
                .collect(Collectors.toUnmodifiableMap(MaintenanceWindowTaskExecuteHandler::taskType, Function.identity()));
    }

    public FlowIdentifier execute(R request) {
        if (handlersByTaskType == null) {
            throw new IllegalStateException("Handler routing not initialized; a subclass must pass handlers to the "
                    + "constructor or call initHandlers(...) from a @PostConstruct method after field injection.");
        }
        MaintenanceWindowTaskExecuteHandler<R> handler = handlersByTaskType.get(request.getTaskType());
        if (handler == null) {
            throw new BadRequestException("Unsupported task_type: " + request.getTaskType());
        }
        return handler.execute(request);
    }
}
