package com.sequenceiq.cloudbreak.cm.polling.task;

import static org.apache.commons.lang3.StringUtils.containsIgnoreCase;

import java.util.Arrays;
import java.util.Optional;

import org.apache.commons.lang3.ArrayUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.cloudera.api.swagger.ToolsResourceApi;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiEcho;
import com.sequenceiq.cloudbreak.cluster.service.ClusterEventService;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerApiPojoFactory;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerBusyPollingGuard;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerPollerObject;

public class ClouderaManagerStartupListenerTask extends AbstractClouderaManagerApiCheckerTask<ClouderaManagerPollerObject> {

    private static final Logger LOGGER = LoggerFactory.getLogger(ClouderaManagerStartupListenerTask.class);

    private static final int[] ERROR_CODES = {502, 503, 504};

    private static final String[] CONNECTION_MESSAGES = {"Connection refused", "connect timed out", "Connection reset"};

    public ClouderaManagerStartupListenerTask(ClouderaManagerApiPojoFactory clouderaManagerApiPojoFactory,
            ClusterEventService clusterEventService, ClouderaManagerBusyPollingGuard clouderaManagerBusyPollingGuard) {
        super(clouderaManagerApiPojoFactory, clusterEventService, clouderaManagerBusyPollingGuard);
    }

    @Override
    protected boolean doStatusCheck(ClouderaManagerPollerObject pollerObject) throws ApiException {
        try {
            ToolsResourceApi toolsResourceApi = clouderaManagerApiPojoFactory.getToolsResourceApi(pollerObject.getApiClient());
            String testMessage = "test";
            ApiEcho testIfRunning = toolsResourceApi.echo(testMessage);
            if (testMessage.equals(testIfRunning.getMessage())) {
                return true;
            } else {
                LOGGER.info("test message is different which is strange, returned message: {}", testIfRunning.getMessage());
                return false;
            }
        } catch (ApiException e) {
            String errorMessage = e.getMessage();
            if (ArrayUtils.contains(ERROR_CODES, e.getCode()) || Arrays.stream(CONNECTION_MESSAGES).anyMatch(msg -> containsIgnoreCase(errorMessage, msg))) {
                return handleClouderaManagerNotAvailable(pollerObject, e);
            } else {
                throw e;
            }
        }
    }

    protected boolean handleClouderaManagerNotAvailable(ClouderaManagerPollerObject pollerObject, ApiException e) {
        LOGGER.debug("Cloudera Manager is not running.");
        return false;
    }

    @Override
    protected String getPollingName() {
        return "API Echo";
    }

    @Override
    public Optional<String> additionalTimeoutErrorMessage() {
        return Optional.of(" Please check Cloudera Manager logs and service status, possibly Cloudera Manager hasn't been started properly.");
    }
}
