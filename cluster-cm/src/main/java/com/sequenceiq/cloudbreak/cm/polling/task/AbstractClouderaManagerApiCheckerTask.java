package com.sequenceiq.cloudbreak.cm.polling.task;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

import com.cloudera.api.swagger.client.ApiException;
import com.sequenceiq.cloudbreak.cluster.service.ClusterBasedStatusCheckerTask;
import com.sequenceiq.cloudbreak.cluster.service.ClusterEventService;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerApiPojoFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerBusyPollingGuard;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerPollerObject;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerServerProcessState;
import com.sequenceiq.cloudbreak.dto.StackDtoDelegate;
import com.sequenceiq.cloudbreak.event.ResourceEvent;

public abstract class AbstractClouderaManagerApiCheckerTask<T extends ClouderaManagerPollerObject> extends ClusterBasedStatusCheckerTask<T> {

    private static final Logger LOGGER = LoggerFactory.getLogger(AbstractClouderaManagerApiCheckerTask.class);

    private static final int TOLERATED_ERROR_LIMIT = 5;

    private static final int EXPONENTIAL_BASE = 2;

    private static final long SECONDS_IN_MINUTE = 60;

    //CHECKSTYLE:OFF
    protected final ClouderaManagerApiPojoFactory clouderaManagerApiPojoFactory;

    private final ClusterEventService clusterEventService;

    private final ClouderaManagerBusyPollingGuard clouderaManagerBusyPollingGuard;

    protected int toleratedErrorCounter = 0;

    private boolean connectExceptionOccurred = false;

    private boolean busyClusterManagerEventSent = false;

    private Instant busyClusterManagerSince;

    private ClouderaManagerServerProcessState busyClusterManagerProcessState;

    private ClouderaManagerServerProcessState lastClusterManagerProcessState;

    private boolean clusterManagerProcessProbeUnavailable = false;
    //CHECKSTYLE:ON

    protected AbstractClouderaManagerApiCheckerTask(ClouderaManagerApiPojoFactory clouderaManagerApiPojoFactory,
            ClusterEventService clusterEventService, ClouderaManagerBusyPollingGuard clouderaManagerBusyPollingGuard) {
        this.clouderaManagerApiPojoFactory = clouderaManagerApiPojoFactory;
        this.clusterEventService = clusterEventService;
        this.clouderaManagerBusyPollingGuard = clouderaManagerBusyPollingGuard;
    }

    @Override
    public final boolean checkStatus(T pollerObject) {
        try {
            boolean result = doStatusCheck(pollerObject);
            endBusyClusterManagerPeriod();
            return result;
        } catch (ApiException e) {
            return handleApiException(pollerObject, e);
        }
    }

    private boolean handleApiException(T pollerObject, ApiException e) {
        if (e.getCode() == HttpStatus.BAD_GATEWAY.value()) {
            LOGGER.debug("Cloudera Manager is not (yet) available.", e);
            return false;
        } else if (e.getCode() == HttpStatus.GATEWAY_TIMEOUT.value()) {
            return handleGatewayTimeout(pollerObject, e);
        } else if (e.getCause() instanceof ConnectException) {
            return handleConnectException(pollerObject, e);
        } else if (e.getCause() instanceof InterruptedIOException && e.getMessage() != null && e.getMessage().contains("interrupted")) {
            throw new ClouderaManagerOperationFailedException(String.format("Cloudera Manager [%s] operation failed. Reason: %s",
                    getPollingName(), e.getMessage()), e);
        } else if (isToleratedError(e)) {
            return handleToleratedError(pollerObject, e);
        } else {
            throw new ClouderaManagerOperationFailedException(String.format("Cloudera Manager [%s] operation failed. Reason: %s",
                    getPollingName(), e.getMessage()), e);
        }
    }

    private boolean handleGatewayTimeout(T pollerObject, ApiException e) {
        Optional<ClouderaManagerServerProcessState> processState = probeClouderaManagerServerProcess(pollerObject);
        if (processState.isEmpty()) {
            throw gatewayTimeoutFailure(e, "The state of the Cloudera Manager server process could not be checked on its host either, "
                    + "the host might be unresponsive or overloaded.");
        } else {
            return handleGatewayTimeoutWithProcessState(pollerObject, e, processState.get());
        }
    }

    private boolean handleGatewayTimeoutWithProcessState(T pollerObject, ApiException e, ClouderaManagerServerProcessState processState) {
        Optional<String> reasonToFail = getReasonToFailOnGatewayTimeout(processState);
        if (reasonToFail.isPresent()) {
            throw gatewayTimeoutFailure(e, reasonToFail.get());
        } else {
            if (busyClusterManagerSince == null) {
                busyClusterManagerSince = Instant.now();
                busyClusterManagerProcessState = processState;
                LOGGER.warn("API checking [{}] failed with a gateway timeout, but the Cloudera Manager server process is running ({}). Cloudera Manager is "
                                + "probably overloaded. Polling continues until the polling timeout{}.", getPollingName(), processState,
                        clouderaManagerBusyPollingGuard.getMaxBusyDuration()
                                .map(maxBusyDuration -> String.format(", gateway timeouts count as polling failures after %d minute(s)",
                                        maxBusyDuration.toMinutes())).orElse(""), e);
            } else {
                LOGGER.warn("API checking [{}] failed with a gateway timeout again ('{}'), the Cloudera Manager server process is still running ({}). "
                        + "Cloudera Manager has not responded since {}.", getPollingName(), e.getMessage(), processState, busyClusterManagerSince);
            }
            if (!busyClusterManagerEventSent) {
                busyClusterManagerEventSent = true;
                clusterEventService.fireCloudbreakEvent(pollerObject.getStack(), ResourceEvent.CLUSTER_CM_BUSY, List.of(getPollingName()));
            }
            return false;
        }
    }

    private ClouderaManagerOperationFailedException gatewayTimeoutFailure(ApiException e, String reasonToFail) {
        LOGGER.warn("API checking [{}] failed with a gateway timeout and polling is not extended: {}", getPollingName(), reasonToFail, e);
        String reason = StringUtils.defaultIfBlank(Strings.CS.removeEnd(e.getMessage(), "."), HttpStatus.GATEWAY_TIMEOUT.getReasonPhrase());
        return new ClouderaManagerOperationFailedException(String.format("Cloudera Manager [%s] operation failed. Reason: %s. %s",
                getPollingName(), reason, reasonToFail), e);
    }

    /**
     * An unreachable host is not probed again until Cloudera Manager responds, so the polling fails about as fast as without the probe.
     */
    private Optional<ClouderaManagerServerProcessState> probeClouderaManagerServerProcess(T pollerObject) {
        if (clusterManagerProcessProbeUnavailable) {
            LOGGER.debug("The Cloudera Manager server process could not be checked previously, skipping the check.");
            return Optional.empty();
        } else {
            Optional<ClouderaManagerServerProcessState> processState = clouderaManagerBusyPollingGuard.probe(pollerObject.getStack());
            clusterManagerProcessProbeUnavailable = processState.isEmpty();
            lastClusterManagerProcessState = processState.orElse(null);
            return processState;
        }
    }

    private Optional<String> getReasonToFailOnGatewayTimeout(ClouderaManagerServerProcessState processState) {
        if (!processState.isRunning()) {
            return Optional.of(String.format("The Cloudera Manager server process is not running on its host (state: %s, PID: %s).",
                    processState.activeState(), processState.mainPid()));
        } else if (busyClusterManagerProcessState != null && !Objects.equals(busyClusterManagerProcessState.mainPid(), processState.mainPid())) {
            return Optional.of(String.format("The Cloudera Manager server process was restarted while waiting for its response (PID %s -> %s).",
                    busyClusterManagerProcessState.mainPid(), processState.mainPid()));
        } else {
            return getReasonToFailOnBusyLimit();
        }
    }

    /**
     * Some pollers have no or a very long timeout. Beyond the limit the gateway timeouts count as polling failures, so the polling fails when the
     * consecutive failure limit of the polling service is reached.
     */
    private Optional<String> getReasonToFailOnBusyLimit() {
        Optional<Duration> maxBusyDuration = clouderaManagerBusyPollingGuard.getMaxBusyDuration();
        if (busyClusterManagerSince != null && maxBusyDuration.isPresent()
                && Duration.between(busyClusterManagerSince, Instant.now()).compareTo(maxBusyDuration.get()) > 0) {
            return Optional.of(String.format("The Cloudera Manager server process is running, but Cloudera Manager did not respond to the polling "
                    + "requests for more than %d minute(s). The Cloudera Manager host might be overloaded.", maxBusyDuration.get().toMinutes()));
        } else {
            return Optional.empty();
        }
    }

    private void endBusyClusterManagerPeriod() {
        clusterManagerProcessProbeUnavailable = false;
        if (busyClusterManagerSince != null) {
            LOGGER.info("Cloudera Manager responded to [{}] polling again after being unresponsive since {}.", getPollingName(), busyClusterManagerSince);
            busyClusterManagerSince = null;
            busyClusterManagerProcessState = null;
            lastClusterManagerProcessState = null;
        }
    }

    protected Optional<String> getBusyClusterManagerTimeoutDetails() {
        if (!isClusterManagerStillBusy()) {
            return Optional.empty();
        } else {
            long busySeconds = Duration.between(busyClusterManagerSince, Instant.now()).toSeconds();
            long busyMinutesRoundedUp = Math.max(1, (busySeconds + SECONDS_IN_MINUTE - 1) / SECONDS_IN_MINUTE);
            return Optional.of(String.format(" The Cloudera Manager server process was running, but Cloudera Manager did not respond to the polling requests "
                    + "for the last %d minute(s) (Gateway Timeout). The Cloudera Manager host might be overloaded.", busyMinutesRoundedUp));
        }
    }

    private boolean isClusterManagerStillBusy() {
        return busyClusterManagerSince != null && lastClusterManagerProcessState != null && lastClusterManagerProcessState.isRunning()
                && Objects.equals(busyClusterManagerProcessState.mainPid(), lastClusterManagerProcessState.mainPid());
    }

    private boolean handleConnectException(T pollerObject, ApiException e) {
        LOGGER.warn("{}.({}) Notification is sent to the UI.", getErrorMessage(pollerObject, e), e.getMessage());
        if (!connectExceptionOccurred) {
            connectExceptionOccurred = true;
            StackDtoDelegate stack = pollerObject.getStack();
            clusterEventService.fireCloudbreakEvent(stack, ResourceEvent.CLUSTER_CM_SECURITY_GROUP_TOO_STRICT, List.of(e.getMessage()));
        }
        return false;
    }

    private boolean handleToleratedError(T pollerObject, ApiException e) {
        if (toleratedErrorCounter < TOLERATED_ERROR_LIMIT) {
            toleratedErrorCounter++;
            LOGGER.warn("{} Tolerating till {} occasions.", getToleratedErrorMessage(pollerObject, e), TOLERATED_ERROR_LIMIT, e);
            return false;
        } else {
            throw new ClouderaManagerOperationFailedException(
                    String.format("%s Operation is considered failed.", getToleratedErrorMessage(pollerObject, e)), e);
        }
    }

    private boolean isToleratedError(ApiException e) {
        // Retry for BAD_REQUEST is not ideal, but sometimes CM sends back BAD_REQUESTS even for INTERNAL_SERVER_ERROR
        return e.getCode() == HttpStatus.INTERNAL_SERVER_ERROR.value()
                || e.getCode() == HttpStatus.BAD_REQUEST.value()
                || e.getCause() instanceof SocketException
                || e.getCause() instanceof IOException
                || e.getCause() instanceof SocketTimeoutException;
    }

    public ClusterEventService getClusterEventService() {
        return clusterEventService;
    }

    protected ClouderaManagerBusyPollingGuard getClouderaManagerBusyPollingGuard() {
        return clouderaManagerBusyPollingGuard;
    }

    protected abstract boolean doStatusCheck(T pollerObject) throws ApiException;

    protected abstract String getPollingName();

    protected String getToleratedErrorMessage(T pollerObject, ApiException e) {
        return String.format("API checking [%s] failed with a tolerated error '%s' for the %s. time(s).",
                getPollingName(), e.getMessage(), toleratedErrorCounter);
    }

    protected String getErrorMessage(T pollerObject, ApiException e) {
        return String.format("API checking [%s] failed with a %s.",
                getPollingName(), e.getClass().getSimpleName());
    }

    @Override
    public void handleTimeout(T t) {
        String timeoutErrorMessage = String.format("Polling of [%s] timed out.", getPollingName());
        if (additionalTimeoutErrorMessage().isPresent()) {
            timeoutErrorMessage = Strings.CS.appendIfMissing(timeoutErrorMessage, additionalTimeoutErrorMessage().get());
        }
        timeoutErrorMessage += getBusyClusterManagerTimeoutDetails().orElse("");
        throw new ClouderaManagerOperationFailedException(timeoutErrorMessage);
    }

    @Override
    public String successMessage(T t) {
        return String.format("Cloudera Manager API checking [%s] was a success", getPollingName());
    }

    @Override
    public long increasePollingBackoff(long defaultInterval, long consecutiveFailures) {
        double newPollingBackoff = defaultInterval * Math.pow(EXPONENTIAL_BASE, consecutiveFailures);
        LOGGER.trace("New backoff value for [{}] polling is {} ms.", getPollingName(), newPollingBackoff);
        return (long) newPollingBackoff;
    }
}
