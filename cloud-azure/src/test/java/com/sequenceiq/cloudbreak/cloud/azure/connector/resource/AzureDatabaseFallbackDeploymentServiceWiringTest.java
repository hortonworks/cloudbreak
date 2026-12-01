package com.sequenceiq.cloudbreak.cloud.azure.connector.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.azure.core.management.exception.ManagementError;
import com.azure.core.management.exception.ManagementException;
import com.azure.resourcemanager.AzureResourceManager;
import com.azure.resourcemanager.resources.models.Deployment;
import com.azure.resourcemanager.resources.models.DeploymentMode;
import com.azure.resourcemanager.resources.models.Deployments;
import com.sequenceiq.cloudbreak.cloud.azure.AzureDatabaseTemplateBuilder;
import com.sequenceiq.cloudbreak.cloud.azure.AzureTestUtils;
import com.sequenceiq.cloudbreak.cloud.azure.client.AzureClient;
import com.sequenceiq.cloudbreak.cloud.azure.client.AzureClientFactory;
import com.sequenceiq.cloudbreak.cloud.azure.client.AzureListResultFactory;
import com.sequenceiq.cloudbreak.cloud.azure.util.AzureExceptionHandler;
import com.sequenceiq.cloudbreak.cloud.context.CloudContext;
import com.sequenceiq.cloudbreak.cloud.exception.InsufficientCapacityException;
import com.sequenceiq.cloudbreak.cloud.model.DatabaseServer;
import com.sequenceiq.cloudbreak.cloud.model.DatabaseStack;
import com.sequenceiq.cloudbreak.service.retry.Retry;
import com.sequenceiq.common.model.AzureDatabaseType;

// Runs the fallback through the real AzureClient and AzureExceptionHandler, so the test sees the exceptions Azure capacity errors really produce
@ExtendWith(MockitoExtension.class)
class AzureDatabaseFallbackDeploymentServiceWiringTest {

    private static final String STACK_NAME = "test-stack";

    private static final String RESOURCE_GROUP = "test-rg";

    private static final String PRIMARY_SKU = "Standard_E4s_v5";

    private static final String FALLBACK_SKU = "Standard_E4ds_v5";

    private static final String PARAMETERS = "{}";

    @Mock
    private AzureDatabaseTemplateBuilder azureDatabaseTemplateBuilder;

    @Mock
    private Retry retryService;

    @Mock
    private AzureResourceManager azureResourceManager;

    @Mock
    private Deployments deployments;

    @Mock
    private Deployment.DefinitionStages.Blank blankStage;

    @Mock
    private Deployment.DefinitionStages.WithTemplate withTemplateStage;

    @Mock
    private AzureClientFactory azureClientFactory;

    @Mock
    private AzureListResultFactory azureListResultFactory;

    @Mock
    private CloudContext cloudContext;

    private final AzureExceptionHandler azureExceptionHandler = new AzureExceptionHandler();

    private AzureClient client;

    private AzureDatabaseFallbackDeploymentService underTest;

    @BeforeEach
    void setUp() {
        when(azureClientFactory.getAzureResourceManager()).thenReturn(azureResourceManager);
        when(azureResourceManager.deployments()).thenReturn(deployments);
        when(deployments.define(STACK_NAME)).thenReturn(blankStage);
        when(blankStage.withExistingResourceGroup(RESOURCE_GROUP)).thenReturn(withTemplateStage);
        client = new AzureClient(azureClientFactory, azureExceptionHandler, azureListResultFactory);
        underTest = new AzureDatabaseFallbackDeploymentService();
        ReflectionTestUtils.setField(underTest, "azureDatabaseTemplateBuilder", azureDatabaseTemplateBuilder);
        ReflectionTestUtils.setField(underTest, "azureExceptionHandler", azureExceptionHandler);
        ReflectionTestUtils.setField(underTest, "retryService", retryService);

        when(azureDatabaseTemplateBuilder.build(eq(cloudContext), any(DatabaseStack.class)))
                .thenAnswer(invocation -> template(invocation.<DatabaseStack>getArgument(1).getDatabaseServer().getFlavor()));
        doAnswer(invocation -> {
            Runnable action = invocation.getArgument(0);
            action.run();
            return null;
        }).when(retryService).testWith2SecDelayMax5Times(any(Runnable.class));
    }

    @Test
    void capacityErrorFromAzureDeploysFallbackSku() throws IOException {
        DatabaseStack databaseStack = createDatabaseStack(PRIMARY_SKU, List.of(FALLBACK_SKU));
        when(createDeployment(PRIMARY_SKU)).thenThrow(
                deploymentFailed("SkuNotAvailable", "Specified SKU is not supported in this region. Please choose a different SKU."));
        when(createDeployment(FALLBACK_SKU)).thenReturn(mock(Deployment.class));

        String result = underTest.deployWithFallback(STACK_NAME, RESOURCE_GROUP, client, cloudContext, databaseStack);

        assertEquals(FALLBACK_SKU, result);
        ArgumentCaptor<DatabaseStack> stackCaptor = ArgumentCaptor.forClass(DatabaseStack.class);
        verify(azureDatabaseTemplateBuilder, times(2)).build(eq(cloudContext), stackCaptor.capture());
        assertThat(stackCaptor.getAllValues()).extracting(stack -> stack.getDatabaseServer().getFlavor())
                .containsExactly(PRIMARY_SKU, FALLBACK_SKU);
    }

    @Test
    void capacityErrorFromAzureOnAllSkusThrowsExhausted() throws IOException {
        DatabaseStack databaseStack = createDatabaseStack(PRIMARY_SKU, List.of(FALLBACK_SKU));
        ManagementException capacityException =
                deploymentFailed("SkuNotAvailable", "Specified SKU is not supported in this region. Please choose a different SKU.");
        when(createDeployment(PRIMARY_SKU)).thenThrow(capacityException);
        when(createDeployment(FALLBACK_SKU)).thenThrow(capacityException);

        InsufficientCapacityException thrown = assertThrows(InsufficientCapacityException.class,
                () -> underTest.deployWithFallback(STACK_NAME, RESOURCE_GROUP, client, cloudContext, databaseStack));

        assertTrue(thrown.getMessage().contains(String.format("all instance types [%s, %s] exhausted due to capacity shortage",
                PRIMARY_SKU, FALLBACK_SKU)), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("Specified SKU is not supported in this region"), thrown.getMessage());
        InsufficientCapacityException lastAttempt = assertInstanceOf(InsufficientCapacityException.class, thrown.getCause());
        assertInstanceOf(ManagementException.class, lastAttempt.getCause());
    }

    @Test
    void nonCapacityErrorFromAzureIsNotRetriedWithFallbackSku() throws IOException {
        DatabaseStack databaseStack = createDatabaseStack(PRIMARY_SKU, List.of(FALLBACK_SKU));
        when(createDeployment(PRIMARY_SKU)).thenThrow(
                deploymentFailed("InvalidParameterValue", "Invalid value given for parameter version."));

        assertThrows(ManagementException.class,
                () -> underTest.deployWithFallback(STACK_NAME, RESOURCE_GROUP, client, cloudContext, databaseStack));

        verify(azureDatabaseTemplateBuilder, times(1)).build(eq(cloudContext), any(DatabaseStack.class));
    }

    // stubs the SDK definition chain AzureClient.createTemplateDeployment walks for the template of this SKU, returns its create() call
    private Deployment createDeployment(String sku) throws IOException {
        Deployment.DefinitionStages.WithParameters withParametersStage = mock(Deployment.DefinitionStages.WithParameters.class);
        Deployment.DefinitionStages.WithMode withModeStage = mock(Deployment.DefinitionStages.WithMode.class);
        Deployment.DefinitionStages.WithCreate withCreateStage = mock(Deployment.DefinitionStages.WithCreate.class);
        when(withTemplateStage.withTemplate(template(sku))).thenReturn(withParametersStage);
        when(withParametersStage.withParameters(PARAMETERS)).thenReturn(withModeStage);
        when(withModeStage.withMode(DeploymentMode.INCREMENTAL)).thenReturn(withCreateStage);
        return withCreateStage.create();
    }

    private static String template(String sku) {
        return "template-" + sku;
    }

    private DatabaseStack createDatabaseStack(String flavor, List<String> fallbackTypes) {
        DatabaseServer databaseServer = DatabaseServer.builder()
                .withFlavor(flavor)
                .withFallbackInstanceTypes(fallbackTypes)
                .withParams(Map.of(AzureDatabaseType.AZURE_DATABASE_TYPE_KEY, AzureDatabaseType.FLEXIBLE_SERVER.name()))
                .build();
        return new DatabaseStack(null, databaseServer, Map.of(), null);
    }

    // mirrors the shape of the DeploymentFailed error that Azure returns for a failed template deployment
    private ManagementException deploymentFailed(String innermostCode, String innermostMessage) {
        ManagementError innermost = AzureTestUtils.managementError(innermostCode, innermostMessage);
        ManagementError resourceFailure = AzureTestUtils.managementError("ResourceDeploymentFailure",
                "The resource write operation failed to complete successfully, because it reached terminal provisioning state 'Failed'.");
        AzureTestUtils.setDetails(resourceFailure, List.of(innermost));
        ManagementError deploymentFailed = AzureTestUtils.managementError("DeploymentFailed", "At least one resource deployment operation failed.");
        AzureTestUtils.setDetails(deploymentFailed, List.of(resourceFailure));
        return new ManagementException("Long running operation is Failed or Cancelled.", null, deploymentFailed);
    }
}
