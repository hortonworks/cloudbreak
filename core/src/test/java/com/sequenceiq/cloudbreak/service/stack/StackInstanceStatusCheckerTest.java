package com.sequenceiq.cloudbreak.service.stack;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.TestUtil;
import com.sequenceiq.cloudbreak.cloud.handler.InstanceStateQuery;
import com.sequenceiq.cloudbreak.cloud.model.CloudInstance;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceProviderHealth;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceProviderHealth.ProviderHealthStatus;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceStatus;
import com.sequenceiq.cloudbreak.cloud.model.InstanceStatus;
import com.sequenceiq.cloudbreak.converter.spi.CredentialToCloudCredentialConverter;
import com.sequenceiq.cloudbreak.converter.spi.InstanceMetaDataToCloudInstanceConverter;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.service.environment.credential.CredentialConverter;
import com.sequenceiq.environment.api.v1.credential.endpoint.CredentialEndpoint;
import com.sequenceiq.environment.client.EnvironmentInternalCrnClient;
import com.sequenceiq.environment.client.EnvironmentServiceCrnEndpoints;

@ExtendWith(MockitoExtension.class)
class StackInstanceStatusCheckerTest {

    @InjectMocks
    private StackInstanceStatusChecker underTest;

    @Mock
    private InstanceMetaDataToCloudInstanceConverter cloudInstanceConverter;

    @Mock
    private InstanceStateQuery instanceStateQuery;

    @Mock
    private EnvironmentInternalCrnClient environmentInternalCrnClient;

    @Mock
    private CredentialConverter credentialConverter;

    @Mock
    private CredentialToCloudCredentialConverter cloudCredentialConverter;

    @Mock
    private EnvironmentServiceCrnEndpoints environmentServiceCrnEndpoints;

    @Mock
    private CredentialEndpoint credentialEndpoint;

    private Stack stack;

    private List<CloudInstance> instanceMetaData;

    @BeforeEach
    void setUp() {
        stack = TestUtil.stack();
        stack.setParameters(new HashMap<>());
        instanceMetaData = new ArrayList<>();
    }

    private void setUpCredentials() {
        when(environmentInternalCrnClient.withInternalCrn()).thenReturn(environmentServiceCrnEndpoints);
        when(environmentServiceCrnEndpoints.credentialV1Endpoint()).thenReturn(credentialEndpoint);
    }

    @Test
    void shouldNotQueryWithEmptyInstances() {
        underTest.queryInstanceStatuses(stack, instanceMetaData);

        verify(instanceStateQuery, never()).getCloudVmInstanceStatusesWithoutRetry(any(), any(), any());
        verify(instanceStateQuery, never()).getCloudVmInstanceStatuses(any(), any(), any());
    }

    @Test
    void shouldQueryWhenInstancesArePresent() {
        setUpCredentials();
        instanceMetaData.add(mock(CloudInstance.class));

        underTest.queryInstanceStatuses(stack, instanceMetaData);

        verify(instanceStateQuery).getCloudVmInstanceStatusesWithoutRetry(any(), any(), any());
        verify(instanceStateQuery, never()).getCloudVmInstanceStatuses(any(), any(), any());
    }

    @Test
    void shouldReportUnknownStatusWhenStatusQueryFails() {
        setUpCredentials();
        instanceMetaData.add(mock(CloudInstance.class));
        when(instanceStateQuery.getCloudVmInstanceStatusesWithoutRetry(any(), any(), any())).thenThrow(RuntimeException.class);

        List<CloudVmInstanceStatus> cloudVmInstanceStatuses = underTest.queryInstanceStatuses(stack, instanceMetaData);

        Assertions.assertThat(cloudVmInstanceStatuses)
                .allMatch(cloudVmInstanceStatus -> cloudVmInstanceStatus.getStatus().equals(InstanceStatus.UNKNOWN));
        verify(instanceStateQuery, never()).getCloudVmInstanceStatuses(any(), any(), any());
    }

    @Test
    void shouldNotQueryProviderHealthWithEmptyInstances() {
        Assertions.assertThat(underTest.queryInstanceProviderHealth(stack, instanceMetaData)).isEmpty();

        verify(instanceStateQuery, never()).getCloudVmInstanceProviderHealth(any(), any(), any());
    }

    @Test
    void shouldDelegateProviderHealthQuery() {
        setUpCredentials();
        CloudInstance cloudInstance = mock(CloudInstance.class);
        instanceMetaData.add(cloudInstance);
        CloudVmInstanceProviderHealth health = new CloudVmInstanceProviderHealth(cloudInstance, ProviderHealthStatus.IMPAIRED, "impaired");
        when(instanceStateQuery.getCloudVmInstanceProviderHealth(any(), any(), eq(instanceMetaData))).thenReturn(List.of(health));

        Assertions.assertThat(underTest.queryInstanceProviderHealth(stack, instanceMetaData)).containsExactly(health);
    }

    @Test
    void shouldReturnEmptyProviderHealthWhenQueryFails() {
        setUpCredentials();
        instanceMetaData.add(mock(CloudInstance.class));
        when(instanceStateQuery.getCloudVmInstanceProviderHealth(any(), any(), any())).thenThrow(new RuntimeException("error"));

        Assertions.assertThat(underTest.queryInstanceProviderHealth(stack, instanceMetaData)).isEmpty();
    }

    @Test
    void shouldReturnEmptyProviderHealthWhenCredentialFetchFails() {
        when(environmentInternalCrnClient.withInternalCrn()).thenThrow(new RuntimeException("error"));
        instanceMetaData.add(mock(CloudInstance.class));

        Assertions.assertThat(underTest.queryInstanceProviderHealth(stack, instanceMetaData)).isEmpty();

        verify(instanceStateQuery, never()).getCloudVmInstanceProviderHealth(any(), any(), any());
    }

}
