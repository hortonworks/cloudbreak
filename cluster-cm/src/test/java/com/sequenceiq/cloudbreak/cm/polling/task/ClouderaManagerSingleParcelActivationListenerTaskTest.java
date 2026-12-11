package com.sequenceiq.cloudbreak.cm.polling.task;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.mockito.Mock;

import com.sequenceiq.cloudbreak.cloud.model.ClouderaManagerProduct;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.dto.StackDto;

class ClouderaManagerSingleParcelActivationListenerTaskTest
        extends AbstractClouderaManagerParcelListenerTaskTest<ClouderaManagerSingleParcelActivationListenerTask> {

    @Mock
    private StackDto stackDto;

    @Override
    ClouderaManagerSingleParcelActivationListenerTask setUpUnderTest() {
        when(stackDto.getName()).thenReturn(CLUSTER_NAME);
        when(pollerObject.getStack()).thenReturn(stackDto);

        ClouderaManagerProduct product = new ClouderaManagerProduct();
        product.setName(PRODUCT);
        product.setVersion(VERSION);

        return new ClouderaManagerSingleParcelActivationListenerTask(clouderaManagerApiPojoFactory, clusterEventService,
                clouderaManagerBusyPollingGuard, clouderaManagerRoleLogFetcher, product);
    }

    @Test
    void timeoutDescribesTheParcelInsteadOfTheSyntheticCommand() {
        when(apiParcel.getStage()).thenReturn("DISTRIBUTED");

        assertThatThrownBy(() -> underTest.handleTimeout(pollerObject))
                .isInstanceOf(ClouderaManagerOperationFailedException.class)
                .hasMessageStartingWith("Operation timed out. Failed to activate parcel " + PRODUCT + " " + VERSION)
                .hasMessageContaining("Parcel stage: DISTRIBUTED");
        verify(clouderaManagerApiPojoFactory, never()).getCommandsResourceApi(any());
    }
}
