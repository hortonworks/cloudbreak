package com.sequenceiq.cloudbreak.cm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.net.SocketTimeoutException;
import java.util.Collections;
import java.util.Optional;

import org.apache.http.HttpStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.cloudera.api.swagger.ClustersResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiCdhUpgradeArgs;
import com.cloudera.api.swagger.model.ApiCommand;
import com.sequenceiq.cloudbreak.cloud.scheduler.CancellationException;
import com.sequenceiq.cloudbreak.cm.commands.SyncApiCommandRetriever;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerPollingServiceProvider;
import com.sequenceiq.cloudbreak.cm.polling.PollingResultErrorHandler;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.polling.ExtendedPollingResult;
import com.sequenceiq.cloudbreak.service.CloudbreakException;

@ExtendWith(MockitoExtension.class)
class ClouderaManagerUpgradeServiceTest {

    private static final String COMMAND_NAME = "UpgradeCluster";

    private static final String POST_UPGRADE_COMMAND_NAME = "PostClouderaRuntimeUpgradeCommand";

    private static final String STACK_PRODUCT_VERSION = "7.2.6";

    private static final String CLUSTER_NAME = "test-cluster";

    private static final Long COMMAND_ID = 10L;

    private static final Long NEW_COMMAND_ID = 20L;

    @InjectMocks
    private ClouderaManagerUpgradeService underTest;

    @Mock
    private ClouderaManagerPollingServiceProvider clouderaManagerPollingServiceProvider;

    @Mock
    private ClustersResourceApi clustersResourceApi;

    @Mock
    private ApiClient apiClient;

    @Mock
    private PollingResultErrorHandler pollingResultErrorHandler;

    @Mock
    private SyncApiCommandRetriever syncApiCommandRetriever;

    @Mock
    private ClouderaManagerCommandsService clouderaManagerCommandsService;

    @Test
    void testCallUpgradeCdhCommandShouldUpgradeCdpRuntimeWhenTheUpgradeCommandIsNotPresent() throws CloudbreakException, ApiException {
        Stack stack = createStack();
        ApiCommand apiCommand = createApiCommand();
        boolean rollingUpgradeEnabled = false;

        ArgumentCaptor<ApiCdhUpgradeArgs> cdhUpgradeArgsArgumentCaptor = ArgumentCaptor.forClass(ApiCdhUpgradeArgs.class);
        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.empty());
        when(clustersResourceApi.upgradeCdhCommand(eq(CLUSTER_NAME), cdhUpgradeArgsArgumentCaptor.capture())).thenReturn(apiCommand);
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled))
                .thenReturn(new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build());

        underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, rollingUpgradeEnabled);

        ApiCdhUpgradeArgs cdhUpgradeArgs = cdhUpgradeArgsArgumentCaptor.getValue();
        assertEquals(STACK_PRODUCT_VERSION, cdhUpgradeArgs.getCdhParcelVersion());
        assertNull(cdhUpgradeArgs.getRollingRestartArgs());
        verify(syncApiCommandRetriever).getCommandId(COMMAND_NAME, clustersResourceApi, stack);
        verify(clouderaManagerCommandsService, times(0)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clustersResourceApi).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verify(clouderaManagerPollingServiceProvider).startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled);
        verify(clouderaManagerCommandsService, times(0)).getApiCommand(apiClient, COMMAND_ID);
    }

    @Test
    void testCallUpgradeCdhCommandShouldUpgradeCdpRuntimeWhenTheUpgradeCommandIsNotPresentAndTheRollingUpgradeIsEnabled()
            throws CloudbreakException, ApiException {
        Stack stack = createStack();
        ApiCommand apiCommand = createApiCommand();
        boolean rollingUpgradeEnabled = true;

        ArgumentCaptor<ApiCdhUpgradeArgs> cdhUpgradeArgsArgumentCaptor = ArgumentCaptor.forClass(ApiCdhUpgradeArgs.class);
        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.empty());
        when(clustersResourceApi.upgradeCdhCommand(eq(CLUSTER_NAME), cdhUpgradeArgsArgumentCaptor.capture())).thenReturn(apiCommand);
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled))
                .thenReturn(new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build());

        underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, rollingUpgradeEnabled);

        ApiCdhUpgradeArgs cdhUpgradeArgs = cdhUpgradeArgsArgumentCaptor.getValue();
        assertEquals(STACK_PRODUCT_VERSION, cdhUpgradeArgs.getCdhParcelVersion());
        assertNotNull(cdhUpgradeArgs.getRollingRestartArgs());
        verify(syncApiCommandRetriever).getCommandId(COMMAND_NAME, clustersResourceApi, stack);
        verify(clouderaManagerCommandsService, times(0)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clustersResourceApi).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verify(clouderaManagerPollingServiceProvider).startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled);
        verify(clouderaManagerCommandsService, times(0)).getApiCommand(apiClient, COMMAND_ID);
    }

    @Test
    void testCallUpgradeCdhCommandShouldNotUpgradeCdpRuntimeWhenTheUpgradeCommandIsAlreadyPresentAndActive() throws CloudbreakException, ApiException {
        Stack stack = createStack();
        ApiCommand apiCommand = createApiCommand();
        apiCommand.setActive(Boolean.TRUE);
        apiCommand.setCanRetry(Boolean.FALSE);
        apiCommand.setSuccess(Boolean.FALSE);
        boolean rollingUpgradeEnabled = false;

        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled))
                .thenReturn(new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build());
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(apiCommand);

        underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, rollingUpgradeEnabled);

        verify(syncApiCommandRetriever).getCommandId(COMMAND_NAME, clustersResourceApi, stack);
        verify(clouderaManagerCommandsService, times(0)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clouderaManagerCommandsService).getApiCommand(apiClient, COMMAND_ID);
        verify(clustersResourceApi, times(0)).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verify(clouderaManagerPollingServiceProvider).startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled);
        verifyNoMoreInteractions(clustersResourceApi);
    }

    @Test
    void testCallUpgradeCdhCommandShouldUpgradeCdpRuntimeWhenTheUpgradeCommandIsAlreadyPresentAndInactiveAndNotRetryable()
            throws CloudbreakException, ApiException {
        Stack stack = createStack();
        boolean rollingUpgradeEnabled = false;
        ApiCommand apiCommand = createApiCommand();
        apiCommand.setActive(Boolean.FALSE);
        apiCommand.setCanRetry(Boolean.FALSE);
        apiCommand.setSuccess(Boolean.TRUE);

        ArgumentCaptor<ApiCdhUpgradeArgs> cdhUpgradeArgsArgumentCaptor = ArgumentCaptor.forClass(ApiCdhUpgradeArgs.class);
        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled))
                .thenReturn(new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build());
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(apiCommand);
        when(clustersResourceApi.upgradeCdhCommand(eq(CLUSTER_NAME), cdhUpgradeArgsArgumentCaptor.capture())).thenReturn(apiCommand);

        underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, rollingUpgradeEnabled);

        ApiCdhUpgradeArgs cdhUpgradeArgs = cdhUpgradeArgsArgumentCaptor.getValue();
        assertEquals(STACK_PRODUCT_VERSION, cdhUpgradeArgs.getCdhParcelVersion());
        assertNull(cdhUpgradeArgs.getRollingRestartArgs());
        verify(syncApiCommandRetriever).getCommandId(COMMAND_NAME, clustersResourceApi, stack);
        verify(clouderaManagerCommandsService, times(0)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clouderaManagerCommandsService).getApiCommand(apiClient, COMMAND_ID);
        verify(clustersResourceApi, times(1)).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verify(clouderaManagerPollingServiceProvider).startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled);
        verifyNoMoreInteractions(clustersResourceApi);
    }

    @Test
    void testCallUpgradeCdhCommandShouldRetryCdpRuntimeWhenTheUpgradeCommandIsAlreadyPresentAndInactiveAndRetryable()
            throws CloudbreakException, ApiException {
        Stack stack = createStack();
        boolean rollingUpgradeEnabled = false;
        ApiCommand apiCommand = createApiCommand();
        apiCommand.setActive(Boolean.FALSE);
        apiCommand.setCanRetry(Boolean.TRUE);
        apiCommand.setSuccess(Boolean.FALSE);

        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled))
                .thenReturn(new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build());
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(apiCommand);
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, COMMAND_ID)).thenReturn(apiCommand);

        underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, rollingUpgradeEnabled);

        verify(syncApiCommandRetriever).getCommandId(COMMAND_NAME, clustersResourceApi, stack);
        verify(clouderaManagerCommandsService).getApiCommand(apiClient, COMMAND_ID);
        verify(clouderaManagerCommandsService).retryApiCommand(apiClient, COMMAND_ID);
        verify(clustersResourceApi, times(0)).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verify(clouderaManagerPollingServiceProvider).startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled);
        verifyNoMoreInteractions(clustersResourceApi);
    }

    @Test
    void testCallUpgradeCdhCommandShouldSubmitNewUpgradeWhenTheRetryIsRejectedBecauseTheUpgradeSessionIsNotFound() throws CloudbreakException, ApiException {
        Stack stack = createStack();
        boolean rollingUpgradeEnabled = false;
        ApiCommand failedCommand = createFailedRetryableApiCommand(COMMAND_ID);
        ApiCommand newCommand = createApiCommand();
        newCommand.setId(NEW_COMMAND_ID);

        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(failedCommand);
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, COMMAND_ID)).thenThrow(createSessionNotFoundException());
        when(clustersResourceApi.upgradeCdhCommand(eq(CLUSTER_NAME), any())).thenReturn(newCommand);
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, NEW_COMMAND_ID, rollingUpgradeEnabled))
                .thenReturn(new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build());

        underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, rollingUpgradeEnabled);

        verify(clouderaManagerCommandsService, times(1)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clustersResourceApi, times(1)).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verify(clouderaManagerPollingServiceProvider).startPollingCdpRuntimeUpgrade(stack, apiClient, NEW_COMMAND_ID, rollingUpgradeEnabled);
        verifyNoMoreInteractions(clustersResourceApi);
    }

    @Test
    void testCallPostRuntimeUpgradeCommandShouldSubmitNewPostUpgradeWhenTheRetryIsRejectedBecauseTheUpgradeSessionIsNotFound()
            throws ApiException, CloudbreakException {
        Stack stack = createStack();
        ApiCommand failedCommand = createFailedRetryableApiCommand(COMMAND_ID);
        ApiCommand newCommand = createApiCommand();
        newCommand.setId(NEW_COMMAND_ID);

        when(syncApiCommandRetriever.getCommandId("PostClouderaRuntimeUpgradeCommand", clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(failedCommand);
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, COMMAND_ID)).thenThrow(createSessionNotFoundException());
        when(clustersResourceApi.postClouderaRuntimeUpgrade(eq(CLUSTER_NAME))).thenReturn(newCommand);
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, NEW_COMMAND_ID, false))
                .thenReturn(new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build());

        underTest.callPostRuntimeUpgradeCommand(clustersResourceApi, stack, apiClient);

        verify(clouderaManagerCommandsService, times(1)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clustersResourceApi, times(1)).postClouderaRuntimeUpgrade(CLUSTER_NAME);
        verify(clustersResourceApi, times(0)).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verify(clouderaManagerPollingServiceProvider).startPollingCdpRuntimeUpgrade(stack, apiClient, NEW_COMMAND_ID, false);
    }

    @Test
    void testCallUpgradeCdhCommandShouldNotSubmitNewUpgradeWhenTheRetryIsRejectedWithBadRequestForAnotherReason() throws ApiException, CloudbreakException {
        Stack stack = createStack();
        ApiCommand failedCommand = createFailedRetryableApiCommand(COMMAND_ID);
        ApiException apiException = new ApiException(HttpStatus.SC_BAD_REQUEST, "Bad Request", Collections.emptyMap(), "{\"message\":\"Something else\"}");

        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(failedCommand);
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, COMMAND_ID)).thenThrow(apiException);

        ApiException exception = assertThrows(ApiException.class,
                () -> underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, false));

        assertSame(apiException, exception);
        verify(clouderaManagerCommandsService, times(1)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clustersResourceApi, times(0)).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verifyNoInteractions(clouderaManagerPollingServiceProvider);
    }

    @Test
    void testCallUpgradeCdhCommandShouldResubmitWithTheTargetVersionAndWithoutRollingRestartArgs() throws ApiException, CloudbreakException {
        Stack stack = createStack();
        boolean rollingUpgradeEnabled = false;
        ApiCommand newCommand = createApiCommand();
        newCommand.setId(NEW_COMMAND_ID);
        ArgumentCaptor<ApiCdhUpgradeArgs> cdhUpgradeArgsArgumentCaptor = ArgumentCaptor.forClass(ApiCdhUpgradeArgs.class);

        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(createFailedRetryableApiCommand(COMMAND_ID));
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, COMMAND_ID)).thenThrow(createSessionNotFoundException());
        when(clustersResourceApi.upgradeCdhCommand(eq(CLUSTER_NAME), cdhUpgradeArgsArgumentCaptor.capture())).thenReturn(newCommand);
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, NEW_COMMAND_ID, rollingUpgradeEnabled))
                .thenReturn(new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build());

        underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, rollingUpgradeEnabled);

        ApiCdhUpgradeArgs cdhUpgradeArgs = cdhUpgradeArgsArgumentCaptor.getValue();
        assertEquals(STACK_PRODUCT_VERSION, cdhUpgradeArgs.getCdhParcelVersion());
        assertNull(cdhUpgradeArgs.getRollingRestartArgs());
        verify(clouderaManagerPollingServiceProvider).startPollingCdpRuntimeUpgrade(stack, apiClient, NEW_COMMAND_ID, rollingUpgradeEnabled);
    }

    @Test
    void testCallUpgradeCdhCommandShouldResubmitWithRollingRestartArgsWhenTheRollingUpgradeIsEnabled() throws ApiException, CloudbreakException {
        Stack stack = createStack();
        boolean rollingUpgradeEnabled = true;
        ApiCommand newCommand = createApiCommand();
        newCommand.setId(NEW_COMMAND_ID);
        ArgumentCaptor<ApiCdhUpgradeArgs> cdhUpgradeArgsArgumentCaptor = ArgumentCaptor.forClass(ApiCdhUpgradeArgs.class);

        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(createFailedRetryableApiCommand(COMMAND_ID));
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, COMMAND_ID)).thenThrow(createSessionNotFoundException());
        when(clustersResourceApi.upgradeCdhCommand(eq(CLUSTER_NAME), cdhUpgradeArgsArgumentCaptor.capture())).thenReturn(newCommand);
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, NEW_COMMAND_ID, rollingUpgradeEnabled))
                .thenReturn(new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build());

        underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, rollingUpgradeEnabled);

        ApiCdhUpgradeArgs cdhUpgradeArgs = cdhUpgradeArgsArgumentCaptor.getValue();
        assertEquals(STACK_PRODUCT_VERSION, cdhUpgradeArgs.getCdhParcelVersion());
        assertNotNull(cdhUpgradeArgs.getRollingRestartArgs());
        verify(clouderaManagerPollingServiceProvider).startPollingCdpRuntimeUpgrade(stack, apiClient, NEW_COMMAND_ID, rollingUpgradeEnabled);
    }

    @Test
    void testCallUpgradeCdhCommandShouldFailWhenTheNewUpgradeIsRejectedBecauseTheVersionIsAlreadyCdh() throws ApiException, CloudbreakException {
        Stack stack = createStack();
        ApiException alreadyUpgraded = new ApiException(HttpStatus.SC_BAD_REQUEST, "Bad Request", Collections.emptyMap(),
                "{\"message\":\"Cannot upgrade because the version is already CDH 7.2.18\"}");

        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(createFailedRetryableApiCommand(COMMAND_ID));
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, COMMAND_ID)).thenThrow(createSessionNotFoundException());
        when(clustersResourceApi.upgradeCdhCommand(eq(CLUSTER_NAME), any())).thenThrow(alreadyUpgraded);

        CloudbreakException exception = assertThrows(CloudbreakException.class,
                () -> underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, false));

        assertActionableMessage(exception, COMMAND_NAME, "Cannot upgrade because the version is already CDH 7.2.18");
        assertSame(alreadyUpgraded, exception.getCause());
        verify(clouderaManagerCommandsService, times(1)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clustersResourceApi, times(1)).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verifyNoInteractions(clouderaManagerPollingServiceProvider);
    }

    @Test
    void testCallUpgradeCdhCommandShouldFailWhenTheNewUpgradeIsRejectedBecauseTheVersionIsAlreadyCdhWithoutBadRequestStatus()
            throws ApiException, CloudbreakException {
        Stack stack = createStack();
        ApiException alreadyUpgraded = new ApiException(0, "error", Collections.emptyMap(), "Cannot upgrade because the version is already CDH 7.2.18");

        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(createFailedRetryableApiCommand(COMMAND_ID));
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, COMMAND_ID)).thenThrow(createSessionNotFoundException());
        when(clustersResourceApi.upgradeCdhCommand(eq(CLUSTER_NAME), any())).thenThrow(alreadyUpgraded);

        CloudbreakException exception = assertThrows(CloudbreakException.class,
                () -> underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, false));

        assertActionableMessage(exception, COMMAND_NAME, "Cannot upgrade because the version is already CDH 7.2.18");
        assertSame(alreadyUpgraded, exception.getCause());
        verify(clouderaManagerCommandsService, times(1)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clustersResourceApi, times(1)).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verifyNoInteractions(clouderaManagerPollingServiceProvider);
    }

    @Test
    void testCallUpgradeCdhCommandShouldFailWithActionableMessageWhenTheNewUpgradeIsRejectedWithAnOpaqueBadRequest()
            throws ApiException, CloudbreakException {
        Stack stack = createStack();
        ApiException rejection = new ApiException(HttpStatus.SC_BAD_REQUEST, "Bad Request", Collections.emptyMap(), "Bad Request");

        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(createFailedRetryableApiCommand(COMMAND_ID));
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, COMMAND_ID)).thenThrow(createSessionNotFoundException());
        when(clustersResourceApi.upgradeCdhCommand(eq(CLUSTER_NAME), any())).thenThrow(rejection);

        CloudbreakException exception = assertThrows(CloudbreakException.class,
                () -> underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, false));

        assertActionableMessage(exception, COMMAND_NAME, "Bad Request");
        assertSame(rejection, exception.getCause());
        verify(clouderaManagerCommandsService, times(1)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clustersResourceApi, times(1)).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verifyNoInteractions(clouderaManagerPollingServiceProvider);
    }

    @Test
    void testCallPostRuntimeUpgradeCommandShouldFailWithActionableMessageWhenTheNewPostUpgradeIsRejectedWithAnOpaqueBadRequest()
            throws ApiException, CloudbreakException {
        Stack stack = createStack();
        ApiException rejection = new ApiException(HttpStatus.SC_BAD_REQUEST, "Bad Request", Collections.emptyMap(), "Bad Request");

        when(syncApiCommandRetriever.getCommandId(POST_UPGRADE_COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(createFailedRetryableApiCommand(COMMAND_ID));
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, COMMAND_ID)).thenThrow(createSessionNotFoundException());
        when(clustersResourceApi.postClouderaRuntimeUpgrade(eq(CLUSTER_NAME))).thenThrow(rejection);

        CloudbreakException exception = assertThrows(CloudbreakException.class,
                () -> underTest.callPostRuntimeUpgradeCommand(clustersResourceApi, stack, apiClient));

        assertActionableMessage(exception, POST_UPGRADE_COMMAND_NAME, "Bad Request");
        assertSame(rejection, exception.getCause());
        verify(clouderaManagerCommandsService, times(1)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clustersResourceApi, times(1)).postClouderaRuntimeUpgrade(CLUSTER_NAME);
        verifyNoInteractions(clouderaManagerPollingServiceProvider);
    }

    @Test
    void testCallUpgradeCdhCommandShouldPropagateApiExceptionWhenTheRetryFailsWithoutAnHttpResponse() throws ApiException, CloudbreakException {
        Stack stack = createStack();
        ApiCommand failedCommand = createFailedRetryableApiCommand(COMMAND_ID);
        ApiException apiException = new ApiException(new SocketTimeoutException("Read timed out"));

        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(failedCommand);
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, COMMAND_ID)).thenThrow(apiException);

        ApiException exception = assertThrows(ApiException.class,
                () -> underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, false));

        assertSame(apiException, exception);
        verify(clustersResourceApi, times(0)).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verifyNoInteractions(clouderaManagerPollingServiceProvider);
    }

    @Test
    void testCallUpgradeCdhCommandShouldPropagateApiExceptionWhenTheRetryFailsWithInternalServerError() throws ApiException, CloudbreakException {
        Stack stack = createStack();
        ApiCommand failedCommand = createFailedRetryableApiCommand(COMMAND_ID);
        ApiException apiException = new ApiException(HttpStatus.SC_INTERNAL_SERVER_ERROR, "Internal Server Error", Collections.emptyMap(),
                "{\"message\":\"Internal error\"}");

        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(failedCommand);
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, COMMAND_ID)).thenThrow(apiException);

        ApiException exception = assertThrows(ApiException.class,
                () -> underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, false));

        assertSame(apiException, exception);
        verify(clouderaManagerCommandsService, times(1)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clustersResourceApi, times(0)).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verify(clustersResourceApi, times(0)).postClouderaRuntimeUpgrade(CLUSTER_NAME);
        verifyNoInteractions(clouderaManagerPollingServiceProvider);
    }

    @Test
    void testCallUpgradeCdhCommandShouldThrowOperationFailedExceptionAfterOneMoreAttemptWhenTheResubmittedUpgradeAlsoFails()
            throws CloudbreakException, ApiException {
        Stack stack = createStack();
        boolean rollingUpgradeEnabled = false;
        Long secondNewCommandId = 30L;
        ApiCommand firstNewCommand = createFailedRetryableApiCommand(NEW_COMMAND_ID);
        ApiCommand secondNewCommand = createFailedRetryableApiCommand(secondNewCommandId);

        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(createFailedRetryableApiCommand(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, NEW_COMMAND_ID)).thenReturn(firstNewCommand);
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, COMMAND_ID)).thenThrow(createSessionNotFoundException());
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, NEW_COMMAND_ID)).thenThrow(createSessionNotFoundException());
        when(clustersResourceApi.upgradeCdhCommand(eq(CLUSTER_NAME), any())).thenReturn(firstNewCommand, secondNewCommand);
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, NEW_COMMAND_ID, rollingUpgradeEnabled))
                .thenThrow(ClouderaManagerOperationFailedException.class);
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, secondNewCommandId, rollingUpgradeEnabled))
                .thenThrow(ClouderaManagerOperationFailedException.class);

        assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, rollingUpgradeEnabled));

        verify(clustersResourceApi, times(2)).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verify(clouderaManagerCommandsService, times(1)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clouderaManagerCommandsService, times(1)).retryApiCommand(apiClient, NEW_COMMAND_ID);
        verify(clouderaManagerPollingServiceProvider, times(2)).startPollingCdpRuntimeUpgrade(eq(stack), eq(apiClient), any(), eq(rollingUpgradeEnabled));
    }

    @Test
    void testCallUpgradeCdhCommandShouldFailWhenTheNewUpgradeInTheSecondAttemptIsRejectedBecauseTheVersionIsAlreadyCdh()
            throws CloudbreakException, ApiException {
        Stack stack = createStack();
        boolean rollingUpgradeEnabled = false;
        ApiCommand firstNewCommand = createFailedRetryableApiCommand(NEW_COMMAND_ID);
        ApiException alreadyUpgraded = new ApiException(HttpStatus.SC_BAD_REQUEST, "Bad Request", Collections.emptyMap(),
                "{\"message\":\"Cannot upgrade because the version is already CDH 7.2.18\"}");

        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(createFailedRetryableApiCommand(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, NEW_COMMAND_ID)).thenReturn(firstNewCommand);
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, COMMAND_ID)).thenThrow(createSessionNotFoundException());
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, NEW_COMMAND_ID)).thenThrow(createSessionNotFoundException());
        when(clustersResourceApi.upgradeCdhCommand(eq(CLUSTER_NAME), any())).thenReturn(firstNewCommand).thenThrow(alreadyUpgraded);
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, NEW_COMMAND_ID, rollingUpgradeEnabled))
                .thenThrow(ClouderaManagerOperationFailedException.class);

        CloudbreakException exception = assertThrows(CloudbreakException.class,
                () -> underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, rollingUpgradeEnabled));

        assertActionableMessage(exception, NEW_COMMAND_ID, COMMAND_NAME, "Cannot upgrade because the version is already CDH 7.2.18");
        assertSame(alreadyUpgraded, exception.getCause());
        verify(clustersResourceApi, times(2)).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verify(clouderaManagerCommandsService, times(1)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clouderaManagerCommandsService, times(1)).retryApiCommand(apiClient, NEW_COMMAND_ID);
        verify(clouderaManagerPollingServiceProvider, times(1)).startPollingCdpRuntimeUpgrade(eq(stack), eq(apiClient), any(), eq(rollingUpgradeEnabled));
        verify(clouderaManagerPollingServiceProvider).startPollingCdpRuntimeUpgrade(stack, apiClient, NEW_COMMAND_ID, rollingUpgradeEnabled);
    }

    @Test
    void testCallUpgradeCdhCommandShouldRetryUpgradeOnceWhenTheCommandFailedInitially() throws CloudbreakException, ApiException {
        Stack stack = createStack();
        boolean rollingUpgradeEnabled = false;
        ApiCommand apiCommand1 = createApiCommand();
        apiCommand1.setActive(Boolean.FALSE);
        apiCommand1.setCanRetry(Boolean.TRUE);
        apiCommand1.setSuccess(Boolean.FALSE);
        ApiCommand apiCommand2 = createApiCommand();
        apiCommand2.setActive(Boolean.FALSE);
        apiCommand2.setCanRetry(Boolean.FALSE);
        apiCommand2.setSuccess(Boolean.TRUE);

        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.empty());
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled))
                .thenThrow(ClouderaManagerOperationFailedException.class)
                .thenReturn(new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build());
        when(clustersResourceApi.upgradeCdhCommand(eq(CLUSTER_NAME), any())).thenReturn(apiCommand1);
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(apiCommand1);
        when(clouderaManagerCommandsService.retryApiCommand(apiClient, COMMAND_ID)).thenReturn(apiCommand2);

        underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, rollingUpgradeEnabled);

        verify(clouderaManagerPollingServiceProvider, times(2)).startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled);
        verify(syncApiCommandRetriever).getCommandId(COMMAND_NAME, clustersResourceApi, stack);
        verify(clouderaManagerCommandsService).retryApiCommand(apiClient, COMMAND_ID);
    }

    @Test
    void testCallUpgradeCdhCommandShouldThrowCancellationExceptionWhenTheCommandIsExited() throws CloudbreakException, ApiException {
        Stack stack = createStack();
        ApiCommand apiCommand = createApiCommand();
        ExtendedPollingResult pollingResult = new ExtendedPollingResult.ExtendedPollingResultBuilder().exit().build();
        boolean rollingUpgradeEnabled = false;

        when(clustersResourceApi.upgradeCdhCommand(eq(CLUSTER_NAME), any())).thenReturn(apiCommand);
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled)).thenReturn(pollingResult);
        doThrow(new CancellationException("Exit")).when(pollingResultErrorHandler).handlePollingResult(eq(pollingResult), any(), any());

        assertThrows(CancellationException.class,
                () -> underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, rollingUpgradeEnabled), "Exit");
    }

    @Test
    void testCallUpgradeCdhCommandShouldThrowCloudbreakExceptionWhenTheCommandFailedWithTimeout() throws CloudbreakException, ApiException {
        Stack stack = createStack();
        ApiCommand apiCommand = createApiCommand();
        ExtendedPollingResult pollingResult = new ExtendedPollingResult.ExtendedPollingResultBuilder().timeout().build();
        boolean rollingUpgradeEnabled = false;

        when(clustersResourceApi.upgradeCdhCommand(eq(CLUSTER_NAME), any())).thenReturn(apiCommand);
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled)).thenReturn(pollingResult);
        doThrow(new CloudbreakException("Timeout")).when(pollingResultErrorHandler).handlePollingResult(eq(pollingResult), any(), any());

        assertThrows(CloudbreakException.class,
                () -> underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, rollingUpgradeEnabled), "Timeout");

        verify(clouderaManagerPollingServiceProvider).startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled);
    }

    @Test
    void testCallUpgradeCdhCommandShouldExitWithoutErrorWhenTheClusterAlreadyUpgraded() throws CloudbreakException, ApiException {
        Stack stack = createStack();
        ApiException apiException = new ApiException(0, "error", Collections.emptyMap(), "Cannot upgrade because the version is already CDH");

        when(clustersResourceApi.upgradeCdhCommand(eq(CLUSTER_NAME), any())).thenThrow(apiException);

        underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, false);

        verify(clustersResourceApi).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verifyNoInteractions(clouderaManagerPollingServiceProvider);
    }

    @Test
    void testCallPostRuntimeUpgradeCommandForNewSubmit() throws ApiException, CloudbreakException {
        Stack stack = createStack();
        ApiCommand apiCommand = createApiCommand();
        when(syncApiCommandRetriever.getCommandId("PostClouderaRuntimeUpgradeCommand", clustersResourceApi, stack)).thenReturn(Optional.empty());
        when(clustersResourceApi.postClouderaRuntimeUpgrade(eq(CLUSTER_NAME))).thenReturn(apiCommand);
        ExtendedPollingResult pollingResult = new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build();
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, false)).thenReturn(pollingResult);

        underTest.callPostRuntimeUpgradeCommand(clustersResourceApi, stack, apiClient);

        verify(syncApiCommandRetriever).getCommandId("PostClouderaRuntimeUpgradeCommand", clustersResourceApi, stack);
        verify(clouderaManagerPollingServiceProvider).startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, false);
        verify(clustersResourceApi, times(1)).postClouderaRuntimeUpgrade(CLUSTER_NAME);
    }

    @Test
    void testCallPostRuntimeUpgradeCommandWhenItsAlreadyRunning() throws ApiException, CloudbreakException {
        Stack stack = createStack();
        ApiCommand apiCommand = createApiCommand();
        apiCommand.setActive(Boolean.TRUE);
        apiCommand.setSuccess(Boolean.FALSE);
        apiCommand.setCanRetry(Boolean.FALSE);
        when(syncApiCommandRetriever.getCommandId("PostClouderaRuntimeUpgradeCommand", clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(apiCommand);
        ExtendedPollingResult pollingResult = new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build();
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, false)).thenReturn(pollingResult);

        underTest.callPostRuntimeUpgradeCommand(clustersResourceApi, stack, apiClient);

        verify(syncApiCommandRetriever).getCommandId("PostClouderaRuntimeUpgradeCommand", clustersResourceApi, stack);
        verify(clouderaManagerPollingServiceProvider).startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, false);
        verify(clouderaManagerCommandsService, times(0)).retryApiCommand(apiClient, COMMAND_ID);
        verifyNoMoreInteractions(clustersResourceApi);
    }

    @Test
    void testCallPostRuntimeUpgradeCommandWhenItsAlreadySucceededAndShouldBeSubmittedAgain() throws ApiException, CloudbreakException {
        Stack stack = createStack();
        ApiCommand apiCommand = createApiCommand();
        apiCommand.setActive(Boolean.FALSE);
        apiCommand.setSuccess(Boolean.TRUE);
        apiCommand.setCanRetry(Boolean.FALSE);
        when(syncApiCommandRetriever.getCommandId("PostClouderaRuntimeUpgradeCommand", clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(apiCommand);
        when(clustersResourceApi.postClouderaRuntimeUpgrade(eq(CLUSTER_NAME))).thenReturn(apiCommand);
        ExtendedPollingResult pollingResult = new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build();
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, false)).thenReturn(pollingResult);

        underTest.callPostRuntimeUpgradeCommand(clustersResourceApi, stack, apiClient);

        verify(syncApiCommandRetriever).getCommandId("PostClouderaRuntimeUpgradeCommand", clustersResourceApi, stack);
        verify(clouderaManagerPollingServiceProvider).startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, false);
        verify(clouderaManagerCommandsService, times(0)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clustersResourceApi, times(1)).postClouderaRuntimeUpgrade(CLUSTER_NAME);
    }

    @Test
    void testCallUpgradeCdhCommandShouldResubmitWithoutNpeWhenTheUpgradeCommandIsPresentAndCmReturnsNullFlags()
            throws CloudbreakException, ApiException {
        Stack stack = createStack();
        boolean rollingUpgradeEnabled = false;
        // Cloudera Manager may omit active/success/canRetry from the command response, leaving them null (see CB-34231).
        ApiCommand apiCommandWithNullFlags = createApiCommand();
        ApiCommand freshCommand = createApiCommand();

        when(syncApiCommandRetriever.getCommandId(COMMAND_NAME, clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(apiCommandWithNullFlags);
        when(clustersResourceApi.upgradeCdhCommand(eq(CLUSTER_NAME), any())).thenReturn(freshCommand);
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled))
                .thenReturn(new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build());

        underTest.callUpgradeCdhCommand(STACK_PRODUCT_VERSION, clustersResourceApi, stack, apiClient, rollingUpgradeEnabled);

        verify(clouderaManagerCommandsService).getApiCommand(apiClient, COMMAND_ID);
        verify(clouderaManagerCommandsService, times(0)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clustersResourceApi).upgradeCdhCommand(eq(CLUSTER_NAME), any());
        verify(clouderaManagerPollingServiceProvider).startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, rollingUpgradeEnabled);
    }

    @Test
    void testCallPostRuntimeUpgradeCommandShouldResubmitWithoutNpeWhenTheCommandIsPresentAndCmReturnsNullFlags()
            throws ApiException, CloudbreakException {
        Stack stack = createStack();
        // Cloudera Manager may omit active/success/canRetry from the command response, leaving them null (see CB-34231).
        ApiCommand apiCommandWithNullFlags = createApiCommand();
        ApiCommand freshCommand = createApiCommand();

        when(syncApiCommandRetriever.getCommandId("PostClouderaRuntimeUpgradeCommand", clustersResourceApi, stack)).thenReturn(Optional.of(COMMAND_ID));
        when(clouderaManagerCommandsService.getApiCommand(apiClient, COMMAND_ID)).thenReturn(apiCommandWithNullFlags);
        when(clustersResourceApi.postClouderaRuntimeUpgrade(eq(CLUSTER_NAME))).thenReturn(freshCommand);
        when(clouderaManagerPollingServiceProvider.startPollingCdpRuntimeUpgrade(stack, apiClient, COMMAND_ID, false))
                .thenReturn(new ExtendedPollingResult.ExtendedPollingResultBuilder().success().build());

        underTest.callPostRuntimeUpgradeCommand(clustersResourceApi, stack, apiClient);

        verify(clouderaManagerCommandsService).getApiCommand(apiClient, COMMAND_ID);
        verify(clouderaManagerCommandsService, times(0)).retryApiCommand(apiClient, COMMAND_ID);
        verify(clustersResourceApi, times(1)).postClouderaRuntimeUpgrade(CLUSTER_NAME);
    }

    private void assertActionableMessage(CloudbreakException exception, String commandName, String cmMessage) {
        assertActionableMessage(exception, COMMAND_ID, commandName, cmMessage);
    }

    private void assertActionableMessage(CloudbreakException exception, Long commandId, String commandName, String cmMessage) {
        String message = exception.getMessage();
        assertTrue(message.contains(String.valueOf(commandId)));
        assertTrue(message.contains(commandName));
        assertTrue(message.contains(cmMessage));
        assertTrue(message.contains("Check the upgrade commands of the cluster in Cloudera Manager"));
        assertFalse(message.contains("Resume or abort"));
    }

    private ApiCommand createApiCommand() {
        ApiCommand apiCommand = new ApiCommand();
        apiCommand.setId(COMMAND_ID);
        apiCommand.setName(COMMAND_NAME);
        return apiCommand;
    }

    private ApiCommand createFailedRetryableApiCommand(Long id) {
        ApiCommand apiCommand = createApiCommand();
        apiCommand.setId(id);
        apiCommand.setActive(Boolean.FALSE);
        apiCommand.setCanRetry(Boolean.TRUE);
        apiCommand.setSuccess(Boolean.FALSE);
        return apiCommand;
    }

    private ApiException createSessionNotFoundException() {
        return new ApiException(HttpStatus.SC_BAD_REQUEST, "Bad Request", Collections.emptyMap(), "{\"message\":\"Session not found\"}");
    }

    private Stack createStack() {
        Stack stack = new Stack();
        stack.setName(CLUSTER_NAME);
        return stack;
    }
}