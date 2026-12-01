package com.sequenceiq.freeipa.maintenancewindow;

import java.util.List;

import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;

import org.springframework.stereotype.Service;

import com.sequenceiq.freeipa.api.v1.maintenance.model.MaintenanceTaskDispatchRequest;
import com.sequenceiq.maintenance.api.execution.AbstractMaintenanceWindowTaskExecuteService;
import com.sequenceiq.maintenance.api.execution.MaintenanceWindowTaskExecuteHandler;

@Service
public class MaintenanceWindowTaskExecuteService extends AbstractMaintenanceWindowTaskExecuteService<MaintenanceTaskDispatchRequest> {

    @Inject
    private List<MaintenanceWindowTaskExecuteHandler<MaintenanceTaskDispatchRequest>> handlers;

    @PostConstruct
    void buildHandlerMap() {
        initHandlers(handlers);
    }
}
