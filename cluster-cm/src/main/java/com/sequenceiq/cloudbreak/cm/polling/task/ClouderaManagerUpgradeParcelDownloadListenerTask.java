package com.sequenceiq.cloudbreak.cm.polling.task;

import static com.sequenceiq.cloudbreak.auth.PaywallCredentialPopulator.ARCHIVE_URL_PATTERN;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import org.apache.commons.io.FileUtils;

import com.cloudera.api.swagger.model.ApiParcel;
import com.cloudera.api.swagger.model.ApiParcelState;
import com.sequenceiq.cloudbreak.cluster.model.ParcelStatus;
import com.sequenceiq.cloudbreak.cluster.service.ClusterEventService;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerApiPojoFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerRoleLogFetcher;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerRoleLogSanitizer;
import com.sequenceiq.cloudbreak.cm.model.ParcelResource;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerBusyPollingGuard;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerCommandPollerObject;

public class ClouderaManagerUpgradeParcelDownloadListenerTask extends AbstractClouderaManagerParcelListenerTask {

    private static final Set<ParcelStatus> DOWNLOADED_STATUSES = Set.of(
            ParcelStatus.DOWNLOADED,
            ParcelStatus.DISTRIBUTED,
            ParcelStatus.DISTRIBUTING,
            ParcelStatus.ACTIVATED,
            ParcelStatus.ACTIVATING
    );

    private static final String BUILD_CACHE_URL_MARKER = "build-cache";

    private final ParcelResource parcelResource;

    public ClouderaManagerUpgradeParcelDownloadListenerTask(ClouderaManagerApiPojoFactory clouderaManagerApiPojoFactory,
            ClusterEventService clusterEventService, ClouderaManagerBusyPollingGuard clouderaManagerBusyPollingGuard,
            ClouderaManagerRoleLogFetcher clouderaManagerRoleLogFetcher, ParcelResource parcelResource) {
        super(clouderaManagerApiPojoFactory, clusterEventService, clouderaManagerBusyPollingGuard, clouderaManagerRoleLogFetcher);
        this.parcelResource = parcelResource;
    }

    @Override
    protected String getClusterName(ClouderaManagerCommandPollerObject pollerObject) {
        return parcelResource.getClusterName();
    }

    @Override
    protected String getProduct() {
        return parcelResource.getProduct();
    }

    @Override
    protected String getVersion() {
        return parcelResource.getVersion();
    }

    @Override
    protected Set<ParcelStatus> getExpectedParcelStatuses() {
        return DOWNLOADED_STATUSES;
    }

    @Override
    public void handleTimeout(ClouderaManagerCommandPollerObject pollerObject) {
        throwParcelTimeout(pollerObject, "download");
    }

    @Override
    protected String getProgressDescription(ApiParcelState state) {
        // when downloading, progress and totalProgress show the current and the total number of bytes to be downloaded
        return state.getTotalProgress() == null || state.getTotalProgress() == 0 ? ""
                : String.format("%s out of %s downloaded", formatBytes(state.getProgress()), formatBytes(state.getTotalProgress()));
    }

    @Override
    protected String getTimeoutHints(ApiParcel apiParcel, ClouderaManagerCommandPollerObject pollerObject) {
        String repositoryUrl = ClouderaManagerRoleLogSanitizer.maskUrlCredentials(parcelResource.getRepositoryUrl());
        List<String> hints = new ArrayList<>();
        getStateHint(apiParcel, repositoryUrl).ifPresent(hints::add);
        getRepositorySourceHint(repositoryUrl).ifPresent(hints::add);
        return String.join(" ", hints);
    }

    private static String formatBytes(Long bytes) {
        return FileUtils.byteCountToDisplaySize(bytes == null ? 0L : bytes);
    }

    private Optional<String> getStateHint(ApiParcel apiParcel, String repositoryUrl) {
        if (apiParcel == null) {
            return Optional.empty();
        }
        ApiParcelState state = apiParcel.getState();
        long progress = getProgress(state, ApiParcelState::getProgress);
        long totalProgress = getProgress(state, ApiParcelState::getTotalProgress);
        String stage = apiParcel.getStage();
        if (isDownloadedStage(stage)) {
            return Optional.empty();
        } else if (ParcelStatus.AVAILABLE_REMOTELY.name().equals(stage) || state != null && totalProgress == 0) {
            return Optional.of("The download did not start. Check that the Cloudera Manager host can reach the parcel repository"
                    + (repositoryUrl == null ? "" : " " + repositoryUrl) + " (DNS, proxy, firewall / security group rules, outbound internet access) "
                    + "and that the repository credentials are valid.");
        } else if (totalProgress == 0) {
            return Optional.empty();
        } else if (progress < totalProgress) {
            return ParcelStatus.DOWNLOADING.name().equals(stage) ? Optional.of(slowDownloadHint(repositoryUrl)) : Optional.empty();
        } else {
            return Optional.of("All bytes are downloaded but Cloudera Manager has not finished validating the parcel. Check the Cloudera Manager server log "
                    + "and the free disk space of the local parcel repository directory (/opt/cloudera/parcel-repo) on the Cloudera Manager host.");
        }
    }

    private long getProgress(ApiParcelState state, Function<ApiParcelState, Long> getter) {
        return state == null ? 0L : Optional.ofNullable(getter.apply(state)).orElse(0L);
    }

    private String slowDownloadHint(String repositoryUrl) {
        return "The download is slow. Check the network throughput between the Cloudera Manager host and "
                + (repositoryUrl == null ? "the parcel repository" : getHost(repositoryUrl)) + ".";
    }

    private Optional<String> getRepositorySourceHint(String repositoryUrl) {
        if (repositoryUrl == null) {
            return Optional.empty();
        } else if (ARCHIVE_URL_PATTERN.matcher(repositoryUrl).find()) {
            return Optional.of(degradationHint(repositoryUrl, "Support"));
        } else if (repositoryUrl.contains(BUILD_CACHE_URL_MARKER)) {
            return Optional.of(degradationHint(repositoryUrl, "Release Engineering"));
        } else {
            return Optional.empty();
        }
    }

    private String degradationHint(String repositoryUrl, String team) {
        return String.format("The upgrade process might have encountered issues due to the degradation of %s. "
                + "If this issue persists, please contact our %s team for assistance.", getHost(repositoryUrl), team);
    }

    private boolean isDownloadedStage(String stage) {
        return DOWNLOADED_STATUSES.stream().anyMatch(status -> status.name().equals(stage));
    }

    private String getHost(String repositoryUrl) {
        try {
            return Optional.ofNullable(URI.create(repositoryUrl).getHost()).orElse(repositoryUrl);
        } catch (IllegalArgumentException e) {
            return repositoryUrl;
        }
    }

    @Override
    protected String getCommandName() {
        return "Download CDP Runtime parcel for upgrade.";
    }
}
