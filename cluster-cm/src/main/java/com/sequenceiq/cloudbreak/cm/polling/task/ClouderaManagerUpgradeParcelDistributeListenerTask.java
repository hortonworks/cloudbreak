package com.sequenceiq.cloudbreak.cm.polling.task;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.cloudera.api.swagger.HostsResourceApi;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiHost;
import com.cloudera.api.swagger.model.ApiHostList;
import com.cloudera.api.swagger.model.ApiParcel;
import com.cloudera.api.swagger.model.ApiParcelState;
import com.sequenceiq.cloudbreak.cluster.model.ParcelStatus;
import com.sequenceiq.cloudbreak.cluster.service.ClusterEventService;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerApiPojoFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerRoleLogFetcher;
import com.sequenceiq.cloudbreak.cm.model.ParcelResource;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerBusyPollingGuard;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerCommandPollerObject;
import com.sequenceiq.cloudbreak.cm.util.ClouderaManagerHostHealthUtil;

public class ClouderaManagerUpgradeParcelDistributeListenerTask extends AbstractClouderaManagerParcelListenerTask {

    private static final Set<ParcelStatus> DISTRIBUTED_STATUSES = Set.of(
            ParcelStatus.DISTRIBUTED,
            ParcelStatus.ACTIVATED,
            ParcelStatus.ACTIVATING
    );

    private static final Logger LOGGER = LoggerFactory.getLogger(ClouderaManagerUpgradeParcelDistributeListenerTask.class);

    private static final int MAX_LISTED_HOSTS = 10;

    private static final Duration HEARTBEAT_TOLERANCE = Duration.ofMinutes(2);

    private static final String DISTRIBUTION_HINT = "Parcel distribution copies the parcel from the Cloudera Manager server to every host of the cluster. "
            + "It is usually slow because of limited network throughput inside the VPC/VNet (instance network bandwidth, NAT, firewall or proxy rules "
            + "between the hosts), an unresponsive Cloudera Manager agent, or low disk space under /opt/cloudera/parcels.";

    private final ParcelResource parcelResource;

    public ClouderaManagerUpgradeParcelDistributeListenerTask(ClouderaManagerApiPojoFactory clouderaManagerApiPojoFactory,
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
        return DISTRIBUTED_STATUSES;
    }

    @Override
    public void handleTimeout(ClouderaManagerCommandPollerObject pollerObject) {
        throwParcelTimeout(pollerObject, "distribute");
    }

    @Override
    protected String getProgressDescription(ApiParcelState state) {
        // during distribution progress and totalProgress are not byte counts, so only the host counts are reported
        return state.getTotalCount() == null || state.getTotalCount() == 0 ? ""
                : String.format("distributed to %d of %d hosts", defaultZero(state.getCount()), state.getTotalCount());
    }

    @Override
    protected String getTimeoutHints(ApiParcel apiParcel, ClouderaManagerCommandPollerObject pollerObject) {
        List<String> hints = new ArrayList<>();
        hints.add(DISTRIBUTION_HINT);
        getProblemHostsHint(pollerObject).ifPresent(hints::add);
        additionalTimeoutErrorMessage().ifPresent(hints::add);
        return String.join(" ", hints);
    }

    private Optional<String> getProblemHostsHint(ClouderaManagerCommandPollerObject pollerObject) {
        try {
            HostsResourceApi hostsResourceApi = clouderaManagerApiPojoFactory.getHostsResourceApi(pollerObject.getApiClient());
            ApiHostList hostList = hostsResourceApi.readHosts(null, null, ClouderaManagerHostHealthUtil.HOST_VIEW_FULL);
            List<ApiHost> hosts = Optional.ofNullable(hostList.getItems()).orElse(List.of()).stream()
                    .sorted(Comparator.comparing(ApiHost::getHostname, Comparator.nullsLast(Comparator.naturalOrder())))
                    .toList();
            Instant now = Instant.now();
            List<String> problemHosts = hosts.stream()
                    .map(host -> describeProblem(host, now))
                    .flatMap(Optional::stream)
                    .toList();
            return problemHosts.isEmpty() ? Optional.empty()
                    : Optional.of("Hosts with an unresponsive or unhealthy Cloudera Manager agent: " + formatProblemHosts(problemHosts));
        } catch (ApiException | RuntimeException e) {
            LOGGER.info("Unable to fetch the host statuses for the timed out parcel distribution", e);
            return Optional.empty();
        }
    }

    private String formatProblemHosts(List<String> problemHosts) {
        String listed = String.join(", ", problemHosts.stream().limit(MAX_LISTED_HOSTS).toList());
        String more = problemHosts.size() > MAX_LISTED_HOSTS ? String.format(" and %d more", problemHosts.size() - MAX_LISTED_HOSTS) : "";
        return listed + more + ".";
    }

    private Optional<String> describeProblem(ApiHost host, Instant now) {
        OffsetDateTime lastHeartbeat = host.getLastHeartbeat();
        if (lastHeartbeat == null || lastHeartbeat.toInstant().isBefore(now.minus(HEARTBEAT_TOLERANCE))) {
            String age = lastHeartbeat == null ? "never" : Duration.between(lastHeartbeat.toInstant(), now).toMinutes() + " minutes ago";
            return Optional.of(String.format("%s (last heartbeat %s)", host.getHostname(), age));
        } else if (!ClouderaManagerHostHealthUtil.isGoodHealth(host)) {
            return Optional.of(String.format("%s (health: %s)", host.getHostname(), host.getHealthSummary()));
        }
        return Optional.empty();
    }

    private long defaultZero(Long value) {
        return value == null ? 0L : value;
    }

    @Override
    protected String getCommandName() {
        return "Distribute CDP Runtime parcel for upgrade.";
    }

    @Override
    public Optional<String> additionalTimeoutErrorMessage() {
        return Optional.of("Please check the Cloudera Manager UI for more details. " +
                "To resolve this intermittent issue, you can manually delete, re-download, and redistribute the parcel.");
    }
}
