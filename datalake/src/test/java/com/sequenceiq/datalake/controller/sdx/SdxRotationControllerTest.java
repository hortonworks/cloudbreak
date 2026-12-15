package com.sequenceiq.datalake.controller.sdx;

import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.rotation.RotationFlowExecutionType;
import com.sequenceiq.datalake.service.rotation.SdxRotationService;
import com.sequenceiq.sdx.api.model.SdxSecretRotationRequest;

@ExtendWith(MockitoExtension.class)
class SdxRotationControllerTest {

    private static final String DATALAKE_CRN = "crn:cdp:datalake:us-west-1:acc-1:datalake:dl-1";

    @Mock
    private SdxRotationService sdxRotationService;

    @InjectMocks
    private SdxRotationController underTest;

    @Test
    void rotateSecretsDropsMaintenanceWindowProperties() {
        SdxSecretRotationRequest request = new SdxSecretRotationRequest();
        request.setCrn(DATALAKE_CRN);
        request.setSecrets(List.of("SECRET_TYPE"));
        request.setExecutionType(RotationFlowExecutionType.ROTATE);
        request.setAdditionalProperties(Map.of(
                "maintenance-window-task-id", "10",
                "maintenance-window-run-id", "20",
                "ignore-prevalidate-errors", "true"));

        underTest.rotateSecrets(request);

        verify(sdxRotationService).triggerSecretRotation(DATALAKE_CRN, List.of("SECRET_TYPE"), RotationFlowExecutionType.ROTATE,
                Map.of("ignore-prevalidate-errors", "true"));
    }
}
