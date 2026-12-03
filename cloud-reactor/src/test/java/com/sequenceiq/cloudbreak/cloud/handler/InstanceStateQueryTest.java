package com.sequenceiq.cloudbreak.cloud.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.cloud.Authenticator;
import com.sequenceiq.cloudbreak.cloud.CloudConnector;
import com.sequenceiq.cloudbreak.cloud.InstanceConnector;
import com.sequenceiq.cloudbreak.cloud.context.AuthenticatedContext;
import com.sequenceiq.cloudbreak.cloud.context.CloudContext;
import com.sequenceiq.cloudbreak.cloud.init.CloudPlatformConnectors;
import com.sequenceiq.cloudbreak.cloud.model.CloudCredential;
import com.sequenceiq.cloudbreak.cloud.model.CloudInstance;
import com.sequenceiq.cloudbreak.cloud.model.CloudPlatformVariant;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceProviderHealth;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceProviderHealth.ProviderHealthStatus;
import com.sequenceiq.cloudbreak.cloud.model.Platform;
import com.sequenceiq.cloudbreak.cloud.model.Variant;

@ExtendWith(MockitoExtension.class)
class InstanceStateQueryTest {

    @Mock
    private CloudPlatformConnectors cloudPlatformConnectors;

    @Mock
    private CloudConnector connector;

    @Mock
    private Authenticator authenticator;

    @Mock
    private InstanceConnector instanceConnector;

    @Mock
    private CloudContext cloudContext;

    @Mock
    private CloudCredential cloudCredential;

    @Mock
    private AuthenticatedContext authenticatedContext;

    @InjectMocks
    private InstanceStateQuery underTest;

    @Test
    void testGetCloudVmInstanceProviderHealthDelegates() {
        CloudInstance instance = mock(CloudInstance.class);
        List<CloudInstance> instances = List.of(instance);
        List<CloudVmInstanceProviderHealth> expected = List.of(new CloudVmInstanceProviderHealth(instance, ProviderHealthStatus.IMPAIRED, "d"));
        when(cloudContext.getPlatformVariant()).thenReturn(new CloudPlatformVariant(Platform.platform("AWS"),
                Variant.variant("AWS")));
        when(cloudPlatformConnectors.get(cloudContext.getPlatformVariant())).thenReturn(connector);
        when(connector.authentication()).thenReturn(authenticator);
        when(authenticator.authenticate(cloudContext, cloudCredential)).thenReturn(authenticatedContext);
        when(connector.instances()).thenReturn(instanceConnector);
        when(instanceConnector.checkProviderHealth(authenticatedContext, instances)).thenReturn(expected);

        assertEquals(expected, underTest.getCloudVmInstanceProviderHealth(cloudCredential, cloudContext, instances));
    }
}
