package com.sequenceiq.mock.clouderamanager.v31.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import com.sequenceiq.mock.clouderamanager.base.RolesResourceOperation;

@ExtendWith(MockitoExtension.class)
public class RolesResourceV31ControllerTest {

    private static final String MOCK_UUID = "mockUuid";

    private static final String CLUSTER_NAME = "test-cluster";

    private static final String SERVICE_NAME = "hdfs";

    private static final String ROLE_NAME = "hdfs-NAMENODE";

    @Mock
    private RolesResourceOperation rolesResourceOperation;

    @InjectMocks
    private RolesResourceV31Controller underTest;

    @Test
    public void testGetStandardErrorDelegatesToOperation() {
        ResponseEntity<String> expected = ResponseEntity.ok("stderr");
        when(rolesResourceOperation.getStandardError(MOCK_UUID, CLUSTER_NAME, ROLE_NAME, SERVICE_NAME)).thenReturn(expected);

        ResponseEntity<String> actual = underTest.getStandardError(MOCK_UUID, CLUSTER_NAME, ROLE_NAME, SERVICE_NAME);

        Assertions.assertThat(actual).isSameAs(expected);
        verify(rolesResourceOperation).getStandardError(MOCK_UUID, CLUSTER_NAME, ROLE_NAME, SERVICE_NAME);
    }
}
