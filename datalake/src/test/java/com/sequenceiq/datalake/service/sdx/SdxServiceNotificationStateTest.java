package com.sequenceiq.datalake.service.sdx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.StackV4Request;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.notification.NotificationState;
import com.sequenceiq.datalake.entity.SdxCluster;
import com.sequenceiq.datalake.repository.SdxClusterRepository;
import com.sequenceiq.sdx.api.model.SdxClusterRequest;

@ExtendWith(MockitoExtension.class)
public class SdxServiceNotificationStateTest {

    private static final Long SDX_ID = 1L;

    private static final String SDX_CRN = "crn:cdp:datalake:us-west-1:acc:datalake:dl";

    @Mock
    private StackService stackService;

    @Mock
    private SdxClusterRepository sdxClusterRepository;

    @InjectMocks
    private SdxService underTest;

    private SdxClusterRequest clusterRequest;

    private SdxCluster sdxCluster;

    @BeforeEach
    void setUp() {
        clusterRequest = new SdxClusterRequest();
        sdxCluster = new SdxCluster();
        sdxCluster.setId(SDX_ID);
        sdxCluster.setCrn(SDX_CRN);
    }

    @Test
    void notificationIsDisabledWhenTheRequestDoesNotAskForIt() {
        assertThat(underTest.getNotificationState(clusterRequest)).isEqualTo(NotificationState.DISABLED);
    }

    @Test
    void explicitlyRequestedNotificationStateIsKept() {
        clusterRequest.setNotificationState(NotificationState.ENABLED);

        assertThat(underTest.getNotificationState(clusterRequest)).isEqualTo(NotificationState.ENABLED);
    }

    @Test
    void notificationStateIsPropagatedToTheInternalStackRequestWhenItHasNone() {
        StackV4Request internalStackV4Request = new StackV4Request();

        underTest.setNotificationState(internalStackV4Request, sdxCluster, NotificationState.DISABLED);

        assertThat(sdxCluster.getNotificationState()).isEqualTo(NotificationState.DISABLED);
        assertThat(internalStackV4Request.getNotificationState()).isEqualTo(NotificationState.DISABLED);
    }

    @Test
    void matchingNotificationStatesAreAccepted() {
        StackV4Request internalStackV4Request = new StackV4Request();
        internalStackV4Request.setNotificationState(NotificationState.ENABLED);

        assertThatCode(() -> underTest.setNotificationState(internalStackV4Request, sdxCluster, NotificationState.ENABLED))
                .doesNotThrowAnyException();
        assertThat(sdxCluster.getNotificationState()).isEqualTo(NotificationState.ENABLED);
    }

    @Test
    void conflictingNotificationStatesAreRejected() {
        StackV4Request internalStackV4Request = new StackV4Request();
        internalStackV4Request.setNotificationState(NotificationState.ENABLED);

        assertThatThrownBy(() -> underTest.setNotificationState(internalStackV4Request, sdxCluster, NotificationState.DISABLED))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("The request contains DISABLED notificationState but the internal stack request contains ENABLED notificationState.");
    }

    @Test
    void notificationStateIsSetOnTheClusterWithoutAnInternalStackRequest() {
        underTest.setNotificationState(null, sdxCluster, NotificationState.DISABLED);

        assertThat(sdxCluster.getNotificationState()).isEqualTo(NotificationState.DISABLED);
    }

    @ParameterizedTest
    @EnumSource(NotificationState.class)
    void modifyNotificationStateUpdatesCoreThenTheDataLakeRecord(NotificationState notificationState) {
        underTest.modifyNotificationState(sdxCluster, notificationState);

        InOrder inOrder = inOrder(stackService, sdxClusterRepository);
        inOrder.verify(stackService).modifyNotificationState(sdxCluster, notificationState);
        inOrder.verify(sdxClusterRepository).updateNotificationState(SDX_ID, notificationState);
    }

    @Test
    void modifyNotificationStateLeavesTheDataLakeRecordUntouchedWhenCoreFails() {
        doThrow(new IllegalStateException("core is down"))
                .when(stackService).modifyNotificationState(sdxCluster, NotificationState.ENABLED);

        assertThatThrownBy(() -> underTest.modifyNotificationState(sdxCluster, NotificationState.ENABLED))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("core is down");

        verifyNoInteractions(sdxClusterRepository);
    }
}
