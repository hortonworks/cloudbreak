package com.sequenceiq.cloudbreak.cm.polling.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.mockito.Mock;

import com.cloudera.api.swagger.HostsResourceApi;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiHealthCheck;
import com.cloudera.api.swagger.model.ApiHealthSummary;
import com.cloudera.api.swagger.model.ApiHost;
import com.cloudera.api.swagger.model.ApiHostList;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.model.ParcelResource;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerCommandPollerObject;

class ClouderaManagerUpgradeParcelDistributeListenerTaskTest
        extends AbstractClouderaManagerParcelListenerTaskTest<ClouderaManagerUpgradeParcelDistributeListenerTask> {

    private static final String PREFIX = "Operation timed out. Failed to distribute parcel product version within 120 minutes. ";

    private static final String DISTRIBUTION_HINT = "Parcel distribution copies the parcel from the Cloudera Manager server to every host of the cluster. "
            + "It is usually slow because of limited network throughput inside the VPC/VNet (instance network bandwidth, NAT, firewall or proxy rules "
            + "between the hosts), an unresponsive Cloudera Manager agent, or low disk space under /opt/cloudera/parcels.";

    private static final String CM_HINT = "Please check the Cloudera Manager UI for more details. "
            + "To resolve this intermittent issue, you can manually delete, re-download, and redistribute the parcel.";

    @Mock
    private HostsResourceApi hostsResourceApi;

    @Override
    ClouderaManagerUpgradeParcelDistributeListenerTask setUpUnderTest() {
        lenient().when(pollerObject.getTimeoutInSeconds()).thenReturn(7200L);
        return new ClouderaManagerUpgradeParcelDistributeListenerTask(clouderaManagerApiPojoFactory, clusterEventService, clouderaManagerBusyPollingGuard,
                clouderaManagerRoleLogFetcher, new ParcelResource(CLUSTER_NAME, PRODUCT, VERSION, null));
    }

    private String timeoutMessage() {
        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.handleTimeout(pollerObject));
        assertThat(exception.getMessage()).doesNotContain("command id");
        return exception.getMessage();
    }

    private void hostsAre(ApiHost... hosts) throws ApiException {
        when(clouderaManagerApiPojoFactory.getHostsResourceApi(apiClient)).thenReturn(hostsResourceApi);
        when(hostsResourceApi.readHosts(null, null, "FULL")).thenReturn(new ApiHostList().items(List.of(hosts)));
    }

    private ApiHost host(String name, OffsetDateTime heartbeat, ApiHealthSummary health, String concerningCheck) {
        ApiHost apiHost = new ApiHost().hostname(name).lastHeartbeat(heartbeat).healthSummary(health);
        if (concerningCheck != null) {
            apiHost.addHealthChecksItem(new ApiHealthCheck().name(concerningCheck).summary(ApiHealthSummary.CONCERNING));
        }
        return apiHost;
    }

    private OffsetDateTime minutesAgo(long minutes) {
        return Instant.now().minus(minutes, ChronoUnit.MINUTES).atOffset(ZoneOffset.UTC);
    }

    private void distributionProgress(Long count, Long totalCount, Long progress, Long totalProgress) {
        lenient().when(apiParcel.getStage()).thenReturn("DISTRIBUTING");
        lenient().when(apiParcelState.getCount()).thenReturn(count);
        lenient().when(apiParcelState.getTotalCount()).thenReturn(totalCount);
        lenient().when(apiParcelState.getProgress()).thenReturn(progress);
        lenient().when(apiParcelState.getTotalProgress()).thenReturn(totalProgress);
    }

    @Test
    void timeoutWithHostCountsAndBytesWithoutProblemHosts() throws ApiException {
        distributionProgress(2L, 5L, 1024L, 2048L);
        hostsAre(host("h1", minutesAgo(0), ApiHealthSummary.GOOD, null));

        assertThat(timeoutMessage()).isEqualTo(PREFIX + "Parcel stage: DISTRIBUTING, distributed to 2 of 5 hosts. "
                + DISTRIBUTION_HINT + " " + CM_HINT);
    }

    @Test
    void timeoutListsStaleAndUnhealthyHostsButNotCertificateExpiryOnly() throws ApiException {
        distributionProgress(1L, 4L, null, null);
        hostsAre(
                host("stale", minutesAgo(35), ApiHealthSummary.GOOD, null),
                host("never", null, ApiHealthSummary.GOOD, null),
                host("bad", minutesAgo(0), ApiHealthSummary.BAD, null),
                host("cert", minutesAgo(0), ApiHealthSummary.CONCERNING, "HOST_AGENT_CERTIFICATE_EXPIRY"),
                host("fine", minutesAgo(0), ApiHealthSummary.GOOD, null));

        assertThat(timeoutMessage()).isEqualTo(PREFIX + "Parcel stage: DISTRIBUTING, distributed to 1 of 4 hosts. " + DISTRIBUTION_HINT
                + " Hosts with an unresponsive or unhealthy Cloudera Manager agent: bad (health: BAD), never (last heartbeat never), "
                + "stale (last heartbeat 35 minutes ago). " + CM_HINT);
    }

    @Test
    void timeoutListsConcerningHostWithOtherCheck() throws ApiException {
        distributionProgress(null, null, null, null);
        hostsAre(host("disk", minutesAgo(0), ApiHealthSummary.CONCERNING, "HOST_AGENT_LOG_DIRECTORY_FREE_SPACE"));

        assertThat(timeoutMessage()).contains("Parcel stage: DISTRIBUTING. ").contains("disk (health: CONCERNING).");
    }

    @Test
    void timeoutListsAtMostTenProblemHostsSortedByName() throws ApiException {
        distributionProgress(1L, 20L, null, null);
        ApiHost[] hosts = IntStream.rangeClosed(1, 12).boxed().sorted(Comparator.reverseOrder())
                .map(i -> host(String.format("host%02d", i), minutesAgo(0), ApiHealthSummary.BAD, null)).toArray(ApiHost[]::new);
        hostsAre(hosts);

        assertThat(timeoutMessage()).contains("agent: host01 (health: BAD), host02 (health: BAD), ").contains("host10 (health: BAD) and 2 more.")
                .doesNotContain("host11");
    }

    @Test
    void timeoutWhenHostsCannotBeRead() throws ApiException {
        distributionProgress(1L, 2L, null, null);
        when(clouderaManagerApiPojoFactory.getHostsResourceApi(apiClient)).thenReturn(hostsResourceApi);
        when(hostsResourceApi.readHosts(null, null, "FULL")).thenThrow(new ApiException());

        assertThat(timeoutMessage()).isEqualTo(PREFIX + "Parcel stage: DISTRIBUTING, distributed to 1 of 2 hosts. " + DISTRIBUTION_HINT + " " + CM_HINT);
    }

    @Test
    void timeoutWhenParcelCannotBeReadAndTimeoutUnknown() throws ApiException {
        when(pollerObject.getTimeoutInSeconds()).thenReturn(ClouderaManagerCommandPollerObject.TIMEOUT_UNKNOWN);
        when(parcelResourceApi.readParcel(CLUSTER_NAME, PRODUCT, VERSION)).thenThrow(new ApiException());
        hostsAre();

        assertThat(timeoutMessage()).isEqualTo("Operation timed out. Failed to distribute parcel product version. " + DISTRIBUTION_HINT + " " + CM_HINT);
    }
}
