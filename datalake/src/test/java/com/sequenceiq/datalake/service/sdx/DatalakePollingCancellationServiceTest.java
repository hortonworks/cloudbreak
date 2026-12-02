package com.sequenceiq.datalake.service.sdx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.cloud.scheduler.PollGroup;
import com.sequenceiq.datalake.entity.DatalakeStatusEnum;
import com.sequenceiq.datalake.entity.SdxCluster;
import com.sequenceiq.datalake.entity.SdxStatusEntity;
import com.sequenceiq.datalake.flow.statestore.DatalakeInMemoryStateStore;
import com.sequenceiq.datalake.repository.SdxClusterRepository;
import com.sequenceiq.datalake.service.sdx.status.SdxStatusService;

@ExtendWith(MockitoExtension.class)
class DatalakePollingCancellationServiceTest {

    private static final Long SDX_ID = 7L;

    private static final String PROCESS = "VM replace";

    private static final String CLUSTER_NAME = "cl";

    private static final String CHAIN_ID = "chain-1";

    private static final String FLOW_ID = "flow-1";

    private static final String CHAIN_SENTENCE = " Data Lake's last Cloudbreak flow chain id: chain-1.";

    private static final String FLOW_SENTENCE = " Data Lake's last Cloudbreak flow id: flow-1.";

    private static final String COULD_NOT_READ_MESSAGE = "VM replace polling cancelled on 'cl' cluster. The Data Lake status could not be read, "
            + "so the cause is unknown.";

    private static final String NO_STATUS_MESSAGE = "VM replace polling cancelled on 'cl' cluster. No Data Lake status was found, "
            + "so the cause is unknown.";

    @Mock
    private SdxStatusService sdxStatusService;

    @Mock
    private SdxClusterRepository sdxClusterRepository;

    @InjectMocks
    private DatalakePollingCancellationService underTest;

    @AfterEach
    void tearDown() {
        DatalakeInMemoryStateStore.delete(SDX_ID);
    }

    @Test
    void isCancelledReturnsTrueWhenStateIsCancelled() {
        DatalakeInMemoryStateStore.put(SDX_ID, PollGroup.CANCELLED);

        assertThat(underTest.isCancelled(SDX_ID)).isTrue();
    }

    @Test
    void isCancelledReturnsFalseWhenStateIsPollable() {
        DatalakeInMemoryStateStore.put(SDX_ID, PollGroup.POLLABLE);

        assertThat(underTest.isCancelled(SDX_ID)).isFalse();
    }

    @Test
    void isCancelledReturnsFalseWhenStateIsAbsent() {
        assertThat(underTest.isCancelled(SDX_ID)).isFalse();
    }

    @ParameterizedTest(name = "status={0}")
    @EnumSource(value = DatalakeStatusEnum.class, names = {"EXTERNAL_DATABASE_DELETION_IN_PROGRESS", "STACK_DELETED", "STACK_DELETION_IN_PROGRESS",
            "DELETE_REQUESTED", "DELETED", "DELETE_FAILED"})
    void cancelledMessageForDeleteStatuses(DatalakeStatusEnum status) {
        mockStatus(status);

        String message = underTest.cancelledMessage(PROCESS, cluster(CHAIN_ID));

        assertThat(message).isEqualTo("VM replace polling cancelled on 'cl' cluster because Data Lake deletion is in " + status.name() + " status."
                + CHAIN_SENTENCE);
    }

    @Test
    void cancelledMessageForDeletedOnProviderSideDoesNotClaimDeletion() {
        mockStatus(DatalakeStatusEnum.DELETED_ON_PROVIDER_SIDE);

        String message = underTest.cancelledMessage(PROCESS, cluster(CHAIN_ID));

        assertThat(message).isEqualTo("VM replace polling cancelled on 'cl' cluster because the Data Lake is in DELETED_ON_PROVIDER_SIDE status: "
                + "its instances were reported deleted on the cloud provider, and no Data Lake deletion was requested." + CHAIN_SENTENCE);
    }

    @ParameterizedTest(name = "status={0}")
    @EnumSource(value = DatalakeStatusEnum.class, names = {"RUNNING", "DATALAKE_UPGRADE_IN_PROGRESS"})
    void cancelledMessageForNonDeleteStatuses(DatalakeStatusEnum status) {
        mockStatus(status);

        String message = underTest.cancelledMessage(PROCESS, cluster(CHAIN_ID));

        assertThat(message).isEqualTo("VM replace polling cancelled on 'cl' cluster by a flow-cancel request or a lost node heartbeat; "
                + "no Data Lake deletion is in progress (status: " + status.name() + ")." + CHAIN_SENTENCE);
    }

    @Test
    void cancelledMessageWhenStatusEntityIsNull() {
        when(sdxStatusService.getActualStatusForSdx(SDX_ID)).thenReturn(null);

        String message = underTest.cancelledMessage(PROCESS, cluster(CHAIN_ID));

        assertThat(message).isEqualTo(NO_STATUS_MESSAGE + CHAIN_SENTENCE);
    }

    @Test
    void cancelledMessageWhenStatusEntityHasNullStatus() {
        when(sdxStatusService.getActualStatusForSdx(SDX_ID)).thenReturn(new SdxStatusEntity());

        String message = underTest.cancelledMessage(PROCESS, cluster(CHAIN_ID));

        assertThat(message).isEqualTo(NO_STATUS_MESSAGE + CHAIN_SENTENCE);
    }

    @Test
    void cancelledMessageWhenStatusReadThrows() {
        when(sdxStatusService.getActualStatusForSdx(SDX_ID)).thenThrow(new RuntimeException("db down"));

        String message = underTest.cancelledMessage(PROCESS, cluster(CHAIN_ID));

        assertThat(message).isEqualTo(COULD_NOT_READ_MESSAGE + CHAIN_SENTENCE);
    }

    @ParameterizedTest(name = "lastCbFlowChainId={0}")
    @NullAndEmptySource
    void cancelledMessageFallsBackToFlowIdWhenChainIdMissing(String lastCbFlowChainId) {
        mockStatus(DatalakeStatusEnum.DELETE_REQUESTED);
        SdxCluster sdxCluster = cluster(lastCbFlowChainId);
        sdxCluster.setLastCbFlowId(FLOW_ID);

        String message = underTest.cancelledMessage(PROCESS, sdxCluster);

        assertThat(message).isEqualTo("VM replace polling cancelled on 'cl' cluster because Data Lake deletion is in DELETE_REQUESTED status."
                + FLOW_SENTENCE);
    }

    @Test
    void cancelledMessagePrefersChainIdOverFlowId() {
        mockStatus(DatalakeStatusEnum.DELETE_REQUESTED);
        SdxCluster sdxCluster = cluster(CHAIN_ID);
        sdxCluster.setLastCbFlowId(FLOW_ID);

        String message = underTest.cancelledMessage(PROCESS, sdxCluster);

        assertThat(message).isEqualTo("VM replace polling cancelled on 'cl' cluster because Data Lake deletion is in DELETE_REQUESTED status."
                + CHAIN_SENTENCE);
    }

    @ParameterizedTest(name = "lastCbFlowChainId={0}, lastCbFlowId={1}")
    @CsvSource(value = {"null,null", "'',null", "null,''", "'',''"}, nullValues = "null")
    void cancelledMessageOmitsFlowSentenceWhenBothMissing(String lastCbFlowChainId, String lastCbFlowId) {
        mockStatus(DatalakeStatusEnum.DELETE_REQUESTED);
        SdxCluster sdxCluster = cluster(lastCbFlowChainId);
        sdxCluster.setLastCbFlowId(lastCbFlowId);

        String message = underTest.cancelledMessage(PROCESS, sdxCluster);

        assertThat(message).isEqualTo("VM replace polling cancelled on 'cl' cluster because Data Lake deletion is in DELETE_REQUESTED status.");
    }

    @ParameterizedTest(name = "lastCbFlowChainId={0}")
    @NullAndEmptySource
    void cancelledMessageOmitsFlowChainIdWhenMissingAndStatusNotFound(String lastCbFlowChainId) {
        when(sdxStatusService.getActualStatusForSdx(SDX_ID)).thenReturn(null);

        String message = underTest.cancelledMessage(PROCESS, cluster(lastCbFlowChainId));

        assertThat(message).isEqualTo(NO_STATUS_MESSAGE);
    }

    @Test
    void cancelledMessageByIdUsesClusterNameAndChainIdWhenClusterFound() {
        when(sdxClusterRepository.findById(SDX_ID)).thenReturn(Optional.of(cluster(CHAIN_ID)));
        mockStatus(DatalakeStatusEnum.DELETED);

        String message = underTest.cancelledMessage(PROCESS, SDX_ID);

        assertThat(message).isEqualTo("VM replace polling cancelled on 'cl' cluster because Data Lake deletion is in DELETED status." + CHAIN_SENTENCE);
    }

    @Test
    void cancelledMessageByIdUsesFlowIdWhenClusterFoundWithoutChainId() {
        SdxCluster sdxCluster = cluster(null);
        sdxCluster.setLastCbFlowId(FLOW_ID);
        when(sdxClusterRepository.findById(SDX_ID)).thenReturn(Optional.of(sdxCluster));
        mockStatus(DatalakeStatusEnum.DELETED);

        String message = underTest.cancelledMessage(PROCESS, SDX_ID);

        assertThat(message).isEqualTo("VM replace polling cancelled on 'cl' cluster because Data Lake deletion is in DELETED status." + FLOW_SENTENCE);
    }

    @Test
    void cancelledMessageByIdUsesIdWhenClusterNotFound() {
        when(sdxClusterRepository.findById(SDX_ID)).thenReturn(Optional.empty());
        mockStatus(DatalakeStatusEnum.RUNNING);

        String message = underTest.cancelledMessage(PROCESS, SDX_ID);

        assertThat(message).isEqualTo("VM replace polling cancelled on Data Lake with id 7 by a flow-cancel request or a lost node heartbeat; "
                + "no Data Lake deletion is in progress (status: RUNNING).");
    }

    @Test
    void cancelledMessageByIdUsesIdWhenRepositoryThrows() {
        when(sdxClusterRepository.findById(SDX_ID)).thenThrow(new RuntimeException("db down"));
        mockStatus(DatalakeStatusEnum.STACK_DELETION_IN_PROGRESS);

        String message = underTest.cancelledMessage(PROCESS, SDX_ID);

        assertThat(message).isEqualTo("VM replace polling cancelled on Data Lake with id 7 because Data Lake deletion is in "
                + "STACK_DELETION_IN_PROGRESS status.");
    }

    @Test
    void cancelledMessageByIdWhenNothingCanBeRead() {
        when(sdxClusterRepository.findById(SDX_ID)).thenThrow(new RuntimeException("db down"));
        when(sdxStatusService.getActualStatusForSdx(SDX_ID)).thenThrow(new RuntimeException("db down"));

        String message = underTest.cancelledMessage(PROCESS, SDX_ID);

        assertThat(message).isEqualTo("VM replace polling cancelled on Data Lake with id 7. The Data Lake status could not be read, "
                + "so the cause is unknown.");
    }

    @Test
    void cancelledMessageByClusterUsesIdWhenClusterNameMissing() {
        SdxCluster sdxCluster = cluster(CHAIN_ID);
        sdxCluster.setClusterName(null);
        mockStatus(DatalakeStatusEnum.RUNNING);

        String message = underTest.cancelledMessage(PROCESS, sdxCluster);

        assertThat(message).isEqualTo("VM replace polling cancelled on Data Lake with id 7 by a flow-cancel request or a lost node heartbeat; "
                + "no Data Lake deletion is in progress (status: RUNNING)." + CHAIN_SENTENCE);
    }

    private void mockStatus(DatalakeStatusEnum status) {
        SdxStatusEntity statusEntity = new SdxStatusEntity();
        statusEntity.setStatus(status);
        when(sdxStatusService.getActualStatusForSdx(SDX_ID)).thenReturn(statusEntity);
    }

    private SdxCluster cluster(String lastCbFlowChainId) {
        SdxCluster sdxCluster = new SdxCluster();
        sdxCluster.setId(SDX_ID);
        sdxCluster.setClusterName(CLUSTER_NAME);
        sdxCluster.setLastCbFlowChainId(lastCbFlowChainId);
        return sdxCluster;
    }
}
