package com.sequenceiq.cloudbreak.cloud.azure.connector.resource;

import java.util.ArrayList;
import java.util.List;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;

import com.azure.core.management.exception.ManagementException;
import com.sequenceiq.cloudbreak.cloud.azure.AzureDatabaseTemplateBuilder;
import com.sequenceiq.cloudbreak.cloud.azure.client.AzureClient;
import com.sequenceiq.cloudbreak.cloud.azure.util.AzureExceptionHandler;
import com.sequenceiq.cloudbreak.cloud.azure.view.AzureDatabaseServerView;
import com.sequenceiq.cloudbreak.cloud.context.CloudContext;
import com.sequenceiq.cloudbreak.cloud.exception.InsufficientCapacityException;
import com.sequenceiq.cloudbreak.cloud.model.DatabaseServer;
import com.sequenceiq.cloudbreak.cloud.model.DatabaseStack;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.service.retry.Retry;
import com.sequenceiq.common.model.AzureDatabaseType;

@Service
public class AzureDatabaseFallbackDeploymentService {

    private static final Logger LOGGER = LoggerFactory.getLogger(AzureDatabaseFallbackDeploymentService.class);

    @Inject
    private AzureDatabaseTemplateBuilder azureDatabaseTemplateBuilder;

    @Inject
    private AzureExceptionHandler azureExceptionHandler;

    @Inject
    @Qualifier("DefaultRetryService")
    private Retry retryService;

    public String deployWithFallback(String stackName, String resourceGroupName, AzureClient client,
            CloudContext cloudContext, DatabaseStack databaseStack) {
        DatabaseServer databaseServer = databaseStack.getDatabaseServer();
        List<String> fallbackTypes = databaseServer.getFallbackInstanceTypes();
        AzureDatabaseServerView view = new AzureDatabaseServerView(databaseServer);

        boolean fallbackEnabled = !CollectionUtils.isEmpty(fallbackTypes)
                && AzureDatabaseType.FLEXIBLE_SERVER.equals(view.getAzureDatabaseType());

        if (!fallbackEnabled) {
            deployWithoutFallback(stackName, resourceGroupName, client, cloudContext, databaseStack, databaseServer.getSimulatedCapacityFailures());
            return null;
        }

        List<String> skus = new ArrayList<>();
        skus.add(databaseServer.getFlavor());
        skus.addAll(fallbackTypes);
        RuntimeException lastException = null;
        String lastReason = null;
        int simulatedCapacityFailures = databaseServer.getSimulatedCapacityFailures();

        for (int attempt = 0; attempt < skus.size(); attempt++) {
            String skuForAttempt = skus.get(attempt);
            if (attempt < simulatedCapacityFailures) {
                lastReason = simulatedCapacityFailureReason(skuForAttempt);
                LOGGER.warn("DB ARM deployment {}/{} attempt {} for SKU {} failed with capacity error; will try next fallback. Reason: {}",
                        resourceGroupName, stackName, attempt, skuForAttempt, lastReason);
                continue;
            }
            DatabaseStack stackForAttempt = attempt == 0 ? databaseStack : buildDatabaseStackWithFlavor(databaseStack, skuForAttempt);
            String template = azureDatabaseTemplateBuilder.build(cloudContext, stackForAttempt);

            try {
                submitDeploymentWithTransientFailureRetry(stackName, resourceGroupName, template, client);
                if (attempt > 0) {
                    LOGGER.info("DB ARM deployment {}/{} succeeded on fallback attempt {} with SKU {}.",
                            resourceGroupName, stackName, attempt, skuForAttempt);
                    return skuForAttempt;
                }
                return null;
            } catch (ManagementException e) {
                lastException = e;
                lastReason = e.getMessage();
                if (!azureExceptionHandler.isCapacityError(e)) {
                    LOGGER.debug("DB ARM deployment {}/{} failed with non-capacity error on attempt {} for SKU {}; not retrying.",
                            resourceGroupName, stackName, attempt, skuForAttempt);
                    throw e;
                }
                LOGGER.info("DB ARM deployment {}/{} failed with capacity error on attempt {} for SKU {}; will try next fallback.",
                        resourceGroupName, stackName, attempt, skuForAttempt);
            } catch (InsufficientCapacityException e) {
                // AzureClient.createTemplateDeployment rethrows capacity errors as InsufficientCapacityException, see AzureExceptionHandler
                lastException = e;
                lastReason = e.getMessage();
                LOGGER.info("DB ARM deployment {}/{} failed with capacity error on attempt {} for SKU {}; will try next fallback.",
                        resourceGroupName, stackName, attempt, skuForAttempt);
            }
        }

        throw InsufficientCapacityException.allInstanceTypesExhausted(deploymentDescription(resourceGroupName, stackName), skus, lastReason,
                lastException);
    }

    private void deployWithoutFallback(String stackName, String resourceGroupName, AzureClient client, CloudContext cloudContext,
            DatabaseStack databaseStack, int simulatedCapacityFailures) {
        String sku = databaseStack.getDatabaseServer().getFlavor();
        if (simulatedCapacityFailures > 0) {
            throw InsufficientCapacityException.allInstanceTypesExhausted(deploymentDescription(resourceGroupName, stackName), List.of(sku),
                    simulatedCapacityFailureReason(sku), null);
        }
        String template = azureDatabaseTemplateBuilder.build(cloudContext, databaseStack);
        submitDeploymentWithTransientFailureRetry(stackName, resourceGroupName, template, client);
    }

    private String deploymentDescription(String resourceGroupName, String stackName) {
        return String.format("DB ARM deployment %s/%s failed", resourceGroupName, stackName);
    }

    private String simulatedCapacityFailureReason(String sku) {
        return String.format("Simulated capacity failure for SKU '%s', the deployment was not submitted", sku);
    }

    private DatabaseStack buildDatabaseStackWithFlavor(DatabaseStack original, String flavor) {
        DatabaseServer dbServer = DatabaseServer.builder(original.getDatabaseServer())
                .withFlavor(flavor)
                .build();
        return new DatabaseStack(original.getNetwork(), dbServer, original.getTags(), original.getTemplate());
    }

    private void submitDeploymentWithTransientFailureRetry(String stackName, String resourceGroupName, String template, AzureClient client) {
        try {
            submitDeploymentWithConflictRetry(stackName, resourceGroupName, template, client);
        } catch (ManagementException e) {
            if (!azureExceptionHandler.isTransientProvisioningFailure(e)) {
                throw e;
            }
            LOGGER.warn("DB ARM deployment {}/{} failed with a transient Azure provisioning error, redeploying once.", resourceGroupName, stackName, e);
            try {
                submitDeploymentWithConflictRetry(stackName, resourceGroupName, template, client);
            } catch (ManagementException | InsufficientCapacityException redeployFailure) {
                if (redeployFailure != e) {
                    redeployFailure.addSuppressed(e);
                }
                throw redeployFailure;
            }
            LOGGER.info("DB ARM deployment {}/{} succeeded on redeploy after a transient Azure provisioning error.", resourceGroupName, stackName);
        }
    }

    private void submitDeploymentWithConflictRetry(String stackName, String resourceGroupName, String template, AzureClient client) {
        String parameters = new Json(java.util.Map.of()).getValue();
        try {
            retryService.testWith2SecDelayMax5Times(() -> {
                try {
                    client.createTemplateDeployment(resourceGroupName, stackName, template, parameters);
                } catch (ManagementException e) {
                    if (azureExceptionHandler.isExceptionCodeConflict(e)) {
                        LOGGER.info("DB deployment {}/{} conflict (409), retrying.", resourceGroupName, stackName);
                        throw Retry.ActionFailedException.ofCause(e);
                    }
                    throw e;
                }
            });
        } catch (Retry.ActionFailedException e) {
            throw (ManagementException) e.getCause();
        }
    }

}
