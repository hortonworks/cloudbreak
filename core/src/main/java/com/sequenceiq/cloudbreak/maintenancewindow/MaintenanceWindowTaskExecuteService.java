package com.sequenceiq.cloudbreak.maintenancewindow;

import java.util.List;

import jakarta.inject.Inject;

import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.api.v1.maintenance.model.MaintenanceTaskDispatchRequest;
import com.sequenceiq.maintenance.api.execution.AbstractMaintenanceWindowTaskExecuteService;
import com.sequenceiq.maintenance.api.execution.MaintenanceWindowTaskExecuteHandler;

@Service
public class MaintenanceWindowTaskExecuteService extends AbstractMaintenanceWindowTaskExecuteService<MaintenanceTaskDispatchRequest> {

    @Inject
    public MaintenanceWindowTaskExecuteService(List<MaintenanceWindowTaskExecuteHandler<MaintenanceTaskDispatchRequest>> handlers) {
        super(handlers);
    }
}
