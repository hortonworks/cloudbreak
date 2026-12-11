package com.sequenceiq.cloudbreak.cm.polling.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.cloudera.api.swagger.client.ApiException;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.model.ParcelResource;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerCommandPollerObject;

class ClouderaManagerUpgradeParcelDownloadListenerTaskTest
        extends AbstractClouderaManagerParcelListenerTaskTest<ClouderaManagerUpgradeParcelDownloadListenerTask> {

    private static final String ARCHIVE_URL = "https://archive.cloudera.com/p/cdh7/7.3.1/parcels/";

    private static final String BUILD_CACHE_URL = "https://build-cache.vpc.cloudera.com/parcels/";

    private static final String PREFIX = "Operation timed out. Failed to download parcel product version within 120 minutes. ";

    private static final String NOT_STARTED_HINT = "The download did not start. Check that the Cloudera Manager host can reach the parcel repository %s "
            + "(DNS, proxy, firewall / security group rules, outbound internet access) and that the repository credentials are valid.";

    private static final String ARCHIVE_HINT = "The upgrade process might have encountered issues due to the degradation of archive.cloudera.com. "
            + "If this issue persists, please contact our Support team for assistance.";

    private static final String BUILD_CACHE_HINT = "The upgrade process might have encountered issues due to the degradation of "
            + "build-cache.vpc.cloudera.com. If this issue persists, please contact our Release Engineering team for assistance.";

    @Override
    ClouderaManagerUpgradeParcelDownloadListenerTask setUpUnderTest() {
        lenient().when(pollerObject.getTimeoutInSeconds()).thenReturn(7200L);
        return createTask(ARCHIVE_URL);
    }

    private ClouderaManagerUpgradeParcelDownloadListenerTask createTask(String repositoryUrl) {
        return new ClouderaManagerUpgradeParcelDownloadListenerTask(clouderaManagerApiPojoFactory, clusterEventService, clouderaManagerBusyPollingGuard,
                clouderaManagerRoleLogFetcher, new ParcelResource(CLUSTER_NAME, PRODUCT, VERSION, repositoryUrl));
    }

    private String timeoutMessage(ClouderaManagerUpgradeParcelDownloadListenerTask task) {
        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> task.handleTimeout(pollerObject));
        assertThat(exception.getMessage()).doesNotContain("command id");
        return exception.getMessage();
    }

    private void parcelIs(String stage, Long progress, Long totalProgress) {
        lenient().when(apiParcel.getStage()).thenReturn(stage);
        lenient().when(apiParcelState.getProgress()).thenReturn(progress);
        lenient().when(apiParcelState.getTotalProgress()).thenReturn(totalProgress);
    }

    @Test
    void timeoutBeforeDownloadStarted() {
        parcelIs("AVAILABLE_REMOTELY", 0L, 0L);

        assertThat(timeoutMessage(underTest)).isEqualTo(PREFIX + "Parcel stage: AVAILABLE_REMOTELY. "
                + String.format(NOT_STARTED_HINT, ARCHIVE_URL) + " " + ARCHIVE_HINT);
    }

    @Test
    void timeoutWhileDownloadingWithZeroTotalIsNotStarted() {
        parcelIs("DOWNLOADING", 0L, 0L);

        assertThat(timeoutMessage(underTest)).contains(String.format(NOT_STARTED_HINT, ARCHIVE_URL));
    }

    @Test
    void timeoutWhileDownloadingSlowly() {
        parcelIs("DOWNLOADING", 10L * 1024 * 1024, 100L * 1024 * 1024);

        assertThat(timeoutMessage(underTest)).isEqualTo(PREFIX + "Parcel stage: DOWNLOADING, 10 MB out of 100 MB downloaded. "
                + "The download is slow. Check the network throughput between the Cloudera Manager host and archive.cloudera.com. " + ARCHIVE_HINT);
    }

    @Test
    void timeoutWhenAllBytesDownloadedButNotValidated() {
        parcelIs("DOWNLOADING", 100L, 100L);

        assertThat(timeoutMessage(underTest)).isEqualTo(PREFIX + "Parcel stage: DOWNLOADING, 100 bytes out of 100 bytes downloaded. "
                + "All bytes are downloaded but Cloudera Manager has not finished validating the parcel. Check the Cloudera Manager server log "
                + "and the free disk space of the local parcel repository directory (/opt/cloudera/parcel-repo) on the Cloudera Manager host. "
                + ARCHIVE_HINT);
    }

    @Test
    void timeoutInDownloadedStageHasNoStateHint() {
        parcelIs("DOWNLOADED", 100L, 100L);

        assertThat(timeoutMessage(underTest)).isEqualTo(PREFIX + "Parcel stage: DOWNLOADED, 100 bytes out of 100 bytes downloaded. " + ARCHIVE_HINT);
    }

    @Test
    void timeoutInDownloadedStageWithoutProgressHasNoNotStartedHint() {
        parcelIs("DOWNLOADED", 0L, 0L);

        assertThat(timeoutMessage(underTest)).doesNotContain("did not start").isEqualTo(PREFIX + "Parcel stage: DOWNLOADED. " + ARCHIVE_HINT);
    }

    @Test
    void buildCacheRepositoryGetsReleaseEngineeringHint() {
        parcelIs("DOWNLOADING", 1L, 100L);

        assertThat(timeoutMessage(createTask(BUILD_CACHE_URL))).endsWith("build-cache.vpc.cloudera.com. " + BUILD_CACHE_HINT);
    }

    @Test
    void azureBuildCacheRepositoryNamesActualHost() {
        parcelIs("DOWNLOADING", 1L, 100L);

        assertThat(timeoutMessage(createTask("http://build-cache-azure.kc.cloudera.com/parcels/"))).endsWith(
                "The upgrade process might have encountered issues due to the degradation of build-cache-azure.kc.cloudera.com. "
                        + "If this issue persists, please contact our Release Engineering team for assistance.");
    }

    @Test
    void customMirrorGetsNoRepositorySourceHint() {
        parcelIs("DOWNLOADING", 1L, 100L);

        assertThat(timeoutMessage(createTask("https://mirror.example.com/parcels/")))
                .isEqualTo(PREFIX + "Parcel stage: DOWNLOADING, 1 bytes out of 100 bytes downloaded. "
                        + "The download is slow. Check the network throughput between the Cloudera Manager host and mirror.example.com.");
    }

    @ParameterizedTest
    @CsvSource({
            "https://user:p/ss@archive.cloudera.com/p/, https://user:****@archive.cloudera.com/p/",
            "https://user:p@ss@archive.cloudera.com/p/, https://user:****@archive.cloudera.com/p/"
    })
    void passwordsWithSpecialCharactersAreMasked(String repositoryUrl, String expectedUrl) {
        parcelIs("AVAILABLE_REMOTELY", 0L, 0L);

        assertThat(timeoutMessage(createTask(repositoryUrl))).contains(expectedUrl).doesNotContain("p/ss").doesNotContain("p@ss");
    }

    @ParameterizedTest
    @CsvSource({
            "https://user:secret@archive.cloudera.com/p/cdh7/7.3.1/parcels/, https://user:****@archive.cloudera.com/p/cdh7/7.3.1/parcels/",
            "https://user:token@build-cache.vpc.cloudera.com/parcels/, https://user:****@build-cache.vpc.cloudera.com/parcels/"
    })
    void credentialsAreMaskedInRepositoryUrl(String repositoryUrl, String expectedUrl) {
        parcelIs("AVAILABLE_REMOTELY", 0L, 0L);

        String message = timeoutMessage(createTask(repositoryUrl));

        assertThat(message).contains(expectedUrl).doesNotContain("secret").doesNotContain(":token@");
    }

    @Test
    void timeoutWithoutRepositoryUrlAndWithoutTimeoutLimit() {
        when(pollerObject.getTimeoutInSeconds()).thenReturn(ClouderaManagerCommandPollerObject.TIMEOUT_UNKNOWN);
        parcelIs("AVAILABLE_REMOTELY", null, null);

        assertThat(timeoutMessage(createTask(null))).isEqualTo("Operation timed out. Failed to download parcel product version. "
                + "Parcel stage: AVAILABLE_REMOTELY. The download did not start. Check that the Cloudera Manager host "
                + "can reach the parcel repository (DNS, proxy, firewall / security group rules, outbound internet access) "
                + "and that the repository credentials are valid.");
    }

    @Test
    void timeoutWhenParcelCannotBeRead() throws ApiException {
        when(parcelResourceApi.readParcel(CLUSTER_NAME, PRODUCT, VERSION)).thenThrow(new ApiException());

        assertThatThrownBy(() -> underTest.handleTimeout(pollerObject))
                .isInstanceOf(ClouderaManagerOperationFailedException.class)
                .hasMessage(PREFIX + ARCHIVE_HINT);
    }

    @Test
    void timeoutWithNullState() {
        when(apiParcel.getState()).thenReturn(null);
        when(apiParcel.getStage()).thenReturn(null);

        assertThat(timeoutMessage(underTest)).isEqualTo(PREFIX + "Parcel stage: unknown. " + ARCHIVE_HINT);
    }
}
