package com.sequenceiq.cloudbreak.cloud.azure;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.azure.resourcemanager.compute.models.InstanceViewStatus;
import com.azure.resourcemanager.compute.models.VirtualMachine;
import com.azure.resourcemanager.compute.models.VirtualMachineAgentInstanceView;
import com.azure.resourcemanager.compute.models.VirtualMachineInstanceView;
import com.sequenceiq.cloudbreak.cloud.InstanceConnector;
import com.sequenceiq.cloudbreak.cloud.azure.client.AzureClient;
import com.sequenceiq.cloudbreak.cloud.azure.util.AzureCapacityErrorMessageProvider;
import com.sequenceiq.cloudbreak.cloud.azure.util.ReactiveUtils;
import com.sequenceiq.cloudbreak.cloud.azure.util.SchedulerProvider;
import com.sequenceiq.cloudbreak.cloud.azure.util.VmStatusErrorMessageUtils;
import com.sequenceiq.cloudbreak.cloud.context.AuthenticatedContext;
import com.sequenceiq.cloudbreak.cloud.exception.CloudOperationNotSupportedException;
import com.sequenceiq.cloudbreak.cloud.exception.InsufficientCapacityException;
import com.sequenceiq.cloudbreak.cloud.model.CloudInstance;
import com.sequenceiq.cloudbreak.cloud.model.CloudResource;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceProviderHealth;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceProviderHealth.ProviderHealthStatus;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceStatus;
import com.sequenceiq.cloudbreak.cloud.model.InstanceStatus;
import com.sequenceiq.cloudbreak.common.exception.CloudbreakServiceException;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class AzureInstanceConnector implements InstanceConnector {

    private static final Logger LOGGER = LoggerFactory.getLogger(AzureInstanceConnector.class);

    private static final String VM_AGENT_READY = "Ready";

    private static final String VM_AGENT_NOT_READY = "Not Ready";

    @Inject
    private AzureUtils azureUtils;

    @Inject
    private AzureResourceGroupMetadataProvider azureResourceGroupMetadataProvider;

    @Inject
    private AzureVirtualMachineService azureVirtualMachineService;

    @Inject
    private SchedulerProvider schedulerProvider;

    @Inject
    private AzureCapacityErrorMessageProvider azureCapacityErrorMessageProvider;

    @Override
    public String getConsoleOutput(AuthenticatedContext authenticatedContext, CloudInstance vm) {
        throw new CloudOperationNotSupportedException("Azure ARM doesn't provide access to the VM console output yet.");
    }

    @Override
    public List<CloudVmInstanceStatus> start(AuthenticatedContext ac, List<CloudResource> resources, List<CloudInstance> vms) {
        return startWithLimitedRetry(ac, resources, vms, null);
    }

    @Override
    public List<CloudVmInstanceStatus> startWithLimitedRetry(AuthenticatedContext ac, List<CloudResource> resources,
            List<CloudInstance> vms, Long timeboundInMs) {
        if (timeboundInMs == null) {
            LOGGER.info("Starting vms on Azure: {}", vms.stream().map(CloudInstance::getInstanceId).collect(Collectors.toList()));
        } else {
            LOGGER.info("Starting vms on Azure: {} in {}", vms.stream().map(CloudInstance::getInstanceId).collect(Collectors.toList()), timeboundInMs);
        }
        if (vms.isEmpty()) {
            return List.of();
        }
        AzureClient azureClient = ac.getParameter(AzureClient.class);
        List<Mono<CloudVmInstanceStatus>> startMonos = new ArrayList<>();
        for (CloudInstance vm : vms) {
            startMonos.add(startOne(ac, azureClient, vm, timeboundInMs));
        }
        // Each mono in startMonos has an onErrorResume that maps errors to a CloudVmInstanceStatus, so the merged
        // Flux is guaranteed to only emit values (never errors) - plain Flux.merge is enough.
        List<CloudVmInstanceStatus> result = Flux.merge(startMonos).collectList().block();
        return result == null ? List.of() : result;
    }

    private Mono<CloudVmInstanceStatus> startOne(AuthenticatedContext ac, AzureClient azureClient, CloudInstance vm, Long timeboundInMs) {
        String resourceGroupName = azureResourceGroupMetadataProvider.getResourceGroupName(ac.getCloudContext(), vm);
        return azureClient.startVirtualMachineAsync(resourceGroupName, vm.getInstanceId(), timeboundInMs)
                .thenReturn(new CloudVmInstanceStatus(vm, InstanceStatus.STARTED))
                .onErrorResume(throwable -> Mono.just(toStartFailureStatus(vm, throwable, timeboundInMs)))
                .subscribeOn(schedulerProvider.io());
    }

    private CloudVmInstanceStatus toStartFailureStatus(CloudInstance vm, Throwable throwable, Long timeboundInMs) {
        if (timeboundInMs != null && throwable instanceof TimeoutException) {
            LOGGER.error("Timeout Error happened on azure instance start: {}", vm, throwable);
            return new CloudVmInstanceStatus(vm, InstanceStatus.UNKNOWN, throwable.getMessage());
        }
        if (throwable instanceof InsufficientCapacityException) {
            LOGGER.error("Capacity error on azure instance start: {}", vm, throwable);
            String statusReason = azureCapacityErrorMessageProvider.getInstanceCapacityErrorMessage(vm.getTemplate().getFlavor());
            return new CloudVmInstanceStatus(vm, InstanceStatus.FAILED, statusReason);
        }
        LOGGER.error("Error happened on azure instance start: {}", vm, throwable);
        return new CloudVmInstanceStatus(vm, InstanceStatus.FAILED, throwable.getMessage());
    }

    @Override
    public List<CloudVmInstanceStatus> stop(AuthenticatedContext ac, List<CloudResource> resources, List<CloudInstance> vms) {
        LOGGER.info("Stopping vms on Azure: {}", vms.stream().map(CloudInstance::getInstanceId).collect(Collectors.toList()));
        return azureUtils.deallocateInstances(ac, vms);
    }

    @Override
    public List<CloudVmInstanceStatus> stopWithLimitedRetry(AuthenticatedContext ac, List<CloudResource> resources,
            List<CloudInstance> vms, Long timeboundInMs) {
        LOGGER.info("Stopping vms on Azure: {} in {}", vms.stream().map(CloudInstance::getInstanceId).collect(Collectors.toList()), timeboundInMs);
        return azureUtils.deallocateInstancesWithLimitedRetry(ac, vms, timeboundInMs);
    }

    @Override
    public List<CloudVmInstanceStatus> reboot(AuthenticatedContext ac, List<CloudResource> resources, List<CloudInstance> vms) {
        LOGGER.info("Rebooting vms on Azure: {}", vms.stream().map(CloudInstance::getInstanceId).collect(Collectors.toList()));
        List<CloudVmInstanceStatus> statuses = new CopyOnWriteArrayList<>();
        List<Mono<Void>> completables = new ArrayList<>();
        List<CloudVmInstanceStatus> currentStatuses = check(ac, vms);
        for (CloudVmInstanceStatus vm : currentStatuses) {
            AzureClient azureClient = ac.getParameter(AzureClient.class);
            String resourceGroupName = azureResourceGroupMetadataProvider.getResourceGroupName(ac.getCloudContext(), vm.getCloudInstance());
            if (vm.getStatus() == InstanceStatus.STARTED) {
                completables.add(doReboot(vm, statuses, azureClient.stopVirtualMachineAsync(resourceGroupName, vm.getCloudInstance().getInstanceId())
                        .then(azureClient.startVirtualMachineAsync(resourceGroupName, vm.getCloudInstance().getInstanceId(), null))));
            } else if (vm.getStatus() == InstanceStatus.STOPPED) {
                completables.add(doReboot(vm, statuses, azureClient.startVirtualMachineAsync(resourceGroupName, vm.getCloudInstance().getInstanceId(), null)));
            } else {
                LOGGER.error("Unable to reboot instance {} because of invalid status {}.", vm.getCloudInstance().getInstanceId(), vm.getStatus().toString());
            }
        }
        waitForReboot(completables, statuses, "reboot");
        return statuses;
    }

    @Override
    public List<CloudVmInstanceStatus> restartWithLimitedRetry(AuthenticatedContext ac, List<CloudResource> resources, List<CloudInstance> vms,
            Long timeboundInMs, List<InstanceStatus> excludedStatuses) {
        LOGGER.info("Restarting vms on Azure: {}", vms.stream().map(CloudInstance::getInstanceId).collect(Collectors.toList()));
        List<CloudVmInstanceStatus> statuses = new CopyOnWriteArrayList<>();
        List<Mono<Void>> completables = new ArrayList<>();
        List<CloudVmInstanceStatus> currentStatuses = check(ac, vms);
        AzureClient azureClient = ac.getParameter(AzureClient.class);
        for (CloudVmInstanceStatus vm : currentStatuses) {
            String resourceGroupName = azureResourceGroupMetadataProvider.getResourceGroupName(ac.getCloudContext(), vm.getCloudInstance());
            if (!excludedStatuses.contains(vm.getStatus())) {
                completables.add(doReboot(vm, statuses, azureClient.stopVirtualMachineAsync(resourceGroupName, vm.getCloudInstance().getInstanceId())
                        .then(azureClient.startVirtualMachineAsync(resourceGroupName, vm.getCloudInstance().getInstanceId(), timeboundInMs))));
            } else if (vm.getStatus() == InstanceStatus.STOPPED) {
                completables.add(doReboot(vm, statuses, azureClient.startVirtualMachineAsync(resourceGroupName, vm.getCloudInstance().getInstanceId(),
                        timeboundInMs)));
            } else {
                LOGGER.error("Unable to restart instance {} because of invalid status {}.", vm.getCloudInstance().getInstanceId(), vm.getStatus().toString());
            }
        }
        waitForReboot(completables, statuses, "restart");
        return statuses;
    }

    private void waitForReboot(List<Mono<Void>> completables, List<CloudVmInstanceStatus> statuses, String operation) {
        try {
            ReactiveUtils.waitAll(completables);
        } catch (Exception e) {
            String errorMessage = VmStatusErrorMessageUtils.createErrorMessage("Error(s) occurred while waiting for vm " + operation + ": ", e, statuses);
            LOGGER.error(errorMessage);
            throw new CloudbreakServiceException(errorMessage, e);
        }
    }

    private Mono<Void> doReboot(CloudVmInstanceStatus vm, List<CloudVmInstanceStatus> statuses, Mono<Void> asyncCall) {
        return asyncCall.doOnError(throwable -> {
                    LOGGER.error("Error happened on azure instance reboot: {}", vm, throwable);
                    statuses.add(new CloudVmInstanceStatus(vm.getCloudInstance(), InstanceStatus.FAILED, throwable.getMessage()));
                })
                .doOnSuccess((i) -> statuses.add(new CloudVmInstanceStatus(vm.getCloudInstance(), InstanceStatus.STARTED)))
                .subscribeOn(schedulerProvider.io());
    }

    @Override
    public List<CloudVmInstanceStatus> check(AuthenticatedContext ac, List<CloudInstance> cloudInstances) {
        LOGGER.info("Check instances on Azure: {}", cloudInstances.stream().map(CloudInstance::getInstanceId).collect(Collectors.toList()));
        return azureVirtualMachineService.getVmsAndVmStatusesFromAzure(ac, cloudInstances).getStatuses();
    }

    @Override
    public List<CloudVmInstanceStatus> checkWithoutRetry(AuthenticatedContext ac, List<CloudInstance> cloudInstances) {
        LOGGER.info("Check instances on Azure: {}", cloudInstances.stream().map(CloudInstance::getInstanceId).collect(Collectors.toList()));
        return azureVirtualMachineService.getVmsAndVmStatusesFromAzureWithoutRetry(ac, cloudInstances).getStatuses();
    }

    @Override
    public List<CloudVmInstanceProviderHealth> checkProviderHealth(AuthenticatedContext ac, List<CloudInstance> vms) {
        List<CloudInstance> instances = vms == null ? List.of() : vms.stream().filter(vm -> vm.getInstanceId() != null).toList();
        if (instances.isEmpty()) {
            return List.of();
        }
        try {
            Map<String, VirtualMachine> virtualMachines = azureVirtualMachineService.getVmsAndVmStatusesFromAzureWithoutRetry(ac, instances)
                    .getVirtualMachines();
            List<CloudVmInstanceProviderHealth> result = instances.stream()
                    .filter(vm -> virtualMachines.containsKey(vm.getInstanceId()))
                    .map(vm -> toProviderHealth(vm, virtualMachines.get(vm.getInstanceId())))
                    .toList();
            LOGGER.info("Provider health of the instances on Azure: {}", result);
            return result;
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to query the VM agent status of the instances on Azure", e);
            return List.of();
        }
    }

    private CloudVmInstanceProviderHealth toProviderHealth(CloudInstance cloudInstance, VirtualMachine virtualMachine) {
        VirtualMachineInstanceView instanceView = virtualMachine.instanceView();
        VirtualMachineAgentInstanceView vmAgent = instanceView == null ? null : instanceView.vmAgent();
        List<InstanceViewStatus> statuses = vmAgent == null || vmAgent.statuses() == null ? List.of() : vmAgent.statuses();
        InstanceViewStatus ready = statuses.stream().filter(s -> VM_AGENT_READY.equalsIgnoreCase(s.displayStatus())).findFirst().orElse(null);
        InstanceViewStatus notReady = statuses.stream().filter(s -> VM_AGENT_NOT_READY.equalsIgnoreCase(s.displayStatus())).findFirst().orElse(null);
        if (ready != null) {
            return new CloudVmInstanceProviderHealth(cloudInstance, ProviderHealthStatus.OK, details(ready, vmAgent));
        }
        if (notReady != null) {
            // The VM agent runs inside the guest, an overloaded VM reports Not Ready as well, so it does not prove a provider side problem
            return new CloudVmInstanceProviderHealth(cloudInstance, ProviderHealthStatus.UNKNOWN, details(notReady, vmAgent));
        }
        InstanceViewStatus first = statuses.stream().findFirst().orElse(null);
        String details = first == null ? "Azure VM agent status: unknown" : details(first, vmAgent);
        return new CloudVmInstanceProviderHealth(cloudInstance, ProviderHealthStatus.UNKNOWN, details);
    }

    private String details(InstanceViewStatus status, VirtualMachineAgentInstanceView vmAgent) {
        StringBuilder details = new StringBuilder("Azure VM agent status: ").append(status.displayStatus());
        if (status.message() != null && !status.message().isBlank()) {
            details.append(" (").append(status.message()).append(')');
        }
        if (vmAgent.vmAgentVersion() != null && !vmAgent.vmAgentVersion().isBlank()) {
            details.append(", agent version ").append(vmAgent.vmAgentVersion());
        }
        return details.toString();
    }
}
