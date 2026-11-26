package com.sequenceiq.mock.clouderamanager.base;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.sequenceiq.mock.clouderamanager.ClouderaManagerStoreService;
import com.sequenceiq.mock.clouderamanager.ResponseCreatorComponent;

@ExtendWith(MockitoExtension.class)
public class RolesResourceOperationTest {

    private static final String MOCK_UUID = "mockUuid";

    private static final String CLUSTER_NAME = "test-cluster";

    private static final String SERVICE_NAME = "hdfs";

    private static final String ROLE_NAME = "hdfs-NAMENODE";

    @Spy
    private ResponseCreatorComponent responseCreatorComponent;

    @Mock
    private ClouderaManagerStoreService clouderaManagerStoreService;

    @InjectMocks
    private RolesResourceOperation underTest;

    @Test
    public void testGetStandardErrorReturnsOkWithRoleAwareStderrBody() {
        ResponseEntity<String> response = underTest.getStandardError(MOCK_UUID, CLUSTER_NAME, ROLE_NAME, SERVICE_NAME);

        Assertions.assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        Assertions.assertThat(response.getBody()).isNotBlank();
        Assertions.assertThat(response.getBody())
                .contains("Caused by:")
                .contains("Address already in use")
                .contains(SERVICE_NAME + "/" + ROLE_NAME);
    }

    @Test
    public void testGetStandardErrorBodyMatchesRoleAwareTemplate() {
        ResponseEntity<String> response = underTest.getStandardError(MOCK_UUID, CLUSTER_NAME, ROLE_NAME, SERVICE_NAME);

        Assertions.assertThat(response.getBody()).isEqualTo(RolesResourceOperation.buildRoleStderr(SERVICE_NAME, ROLE_NAME));
    }

    @Test
    public void testGetStandardErrorBodyIsDistinctPerRole() {
        String firstBody = underTest.getStandardError(MOCK_UUID, CLUSTER_NAME, ROLE_NAME, SERVICE_NAME).getBody();
        String secondBody = underTest.getStandardError(MOCK_UUID, CLUSTER_NAME, "hdfs-DATANODE", SERVICE_NAME).getBody();

        Assertions.assertThat(firstBody).isNotEqualTo(secondBody);
        Assertions.assertThat(secondBody).contains(SERVICE_NAME + "/hdfs-DATANODE");
    }
}
