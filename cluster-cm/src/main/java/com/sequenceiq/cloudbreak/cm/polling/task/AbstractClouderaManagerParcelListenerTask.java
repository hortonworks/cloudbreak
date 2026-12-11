package com.sequenceiq.cloudbreak.cm.polling.task;

import static com.sequenceiq.cloudbreak.util.NullUtil.getIfNotNull;

import java.util.List;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.CollectionUtils;

import com.cloudera.api.swagger.ParcelResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiParcel;
import com.cloudera.api.swagger.model.ApiParcelState;
import com.sequenceiq.cloudbreak.cluster.model.ParcelStatus;
import com.sequenceiq.cloudbreak.cluster.service.ClusterEventService;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerApiPojoFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerRoleLogFetcher;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerBusyPollingGuard;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerCommandPollerObject;

public abstract class AbstractClouderaManagerParcelListenerTask extends AbstractClouderaManagerCommandCheckerTask<ClouderaManagerCommandPollerObject> {

    private static final Logger LOGGER = LoggerFactory.getLogger(AbstractClouderaManagerParcelListenerTask.class);

    protected AbstractClouderaManagerParcelListenerTask(ClouderaManagerApiPojoFactory clouderaManagerApiPojoFactory, ClusterEventService clusterEventService,
            ClouderaManagerBusyPollingGuard clouderaManagerBusyPollingGuard, ClouderaManagerRoleLogFetcher clouderaManagerRoleLogFetcher) {
        super(clouderaManagerApiPojoFactory, clusterEventService, clouderaManagerBusyPollingGuard, clouderaManagerRoleLogFetcher);
    }

    protected abstract String getClusterName(ClouderaManagerCommandPollerObject pollerObject);

    protected abstract String getProduct();

    protected abstract String getVersion();

    protected abstract Set<ParcelStatus> getExpectedParcelStatuses();

    @Override
    protected boolean doStatusCheck(ClouderaManagerCommandPollerObject pollerObject) throws ApiException {
        ApiParcel apiParcel = getApiParcel(pollerObject, getClusterName(pollerObject), getProduct(), getVersion());
        checkErrors(apiParcel);
        if (apiParcel.getStage() == null || !getExpectedParcelStatuses().contains(ParcelStatus.valueOf(apiParcel.getStage()))) {
            LOGGER.warn("Expected parcel status to be in {}, received status is: {}", getExpectedParcelStatuses(), apiParcel.getStage());
            return false;
        } else {
            return true;
        }
    }

    protected ApiParcel getApiParcel(ClouderaManagerCommandPollerObject pollerObject, String clusterName, String product, String version) throws ApiException {
        ApiClient apiClient = pollerObject.getApiClient();
        ParcelResourceApi parcelResourceApi = clouderaManagerApiPojoFactory.getParcelResourceApi(apiClient);
        return parcelResourceApi.readParcel(clusterName, product, version);
    }

    /**
     * Parcel commands return a synthetic command id, so the timeout message describes the parcel instead of the command.
     * Subclasses opt in by calling it from handleTimeout.
     */
    protected void throwParcelTimeout(ClouderaManagerCommandPollerObject pollerObject, String operation) {
        ApiParcel apiParcel = null;
        try {
            apiParcel = getApiParcel(pollerObject, getClusterName(pollerObject), getProduct(), getVersion());
        } catch (ApiException | RuntimeException e) {
            LOGGER.info("Unable to fetch parcel {} {} details for the timed out {}", getProduct(), getVersion(), getCommandName(), e);
        }
        StringBuilder message = new StringBuilder(String.format("Operation timed out. Failed to %s parcel %s %s", operation, getProduct(), getVersion()));
        getTimeoutMinutes(pollerObject).ifPresent(minutes -> message.append(String.format(" within %d minutes", minutes)));
        message.append('.');
        if (apiParcel != null) {
            ApiParcelState state = apiParcel.getState();
            String progress = state == null ? "" : getProgressDescription(state);
            message.append(" Parcel stage: ").append(apiParcel.getStage() == null ? "unknown" : apiParcel.getStage());
            message.append(StringUtils.isBlank(progress) ? "." : ", " + progress + ".");
        }
        String hints = getTimeoutHints(apiParcel, pollerObject);
        if (StringUtils.isNotBlank(hints)) {
            message.append(' ').append(hints);
        }
        message.append(getBusyClusterManagerTimeoutDetails().orElse(""));
        throw new ClouderaManagerOperationFailedException(message.toString());
    }

    /**
     * @return the progress of the operation, or blank when it is not known
     */
    protected String getProgressDescription(ApiParcelState state) {
        return "";
    }

    /**
     * @param apiParcel the current parcel, null when it could not be fetched
     */
    protected String getTimeoutHints(ApiParcel apiParcel, ClouderaManagerCommandPollerObject pollerObject) {
        return "";
    }

    private void checkErrors(ApiParcel apiParcel) {
        List<String> errors = getIfNotNull(apiParcel.getState(), ApiParcelState::getErrors);
        if (!CollectionUtils.isEmpty(errors)) {
            throw new ClouderaManagerOperationFailedException(String.format("Command [%s] failed: %s", getPollingName(), String.join("; ", errors)));
        }
    }
}
