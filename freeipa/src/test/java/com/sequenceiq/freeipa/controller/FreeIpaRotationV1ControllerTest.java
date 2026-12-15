package com.sequenceiq.freeipa.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.rotate.FreeIpaSecretRotationRequest;
import com.sequenceiq.freeipa.service.rotation.FreeIpaSecretRotationService;

@ExtendWith(MockitoExtension.class)
class FreeIpaRotationV1ControllerTest {

    private static final String ENVIRONMENT_CRN = "crn:cdp:environments:us-west-1:acc-1:environment:env-1";

    @Mock
    private FreeIpaSecretRotationService freeIpaSecretRotationService;

    @InjectMocks
    private FreeIpaRotationV1Controller underTest;

    @Test
    void rotateSecretsByCrnDropsMaintenanceWindowProperties() {
        FreeIpaSecretRotationRequest request = new FreeIpaSecretRotationRequest();
        request.setSecrets(List.of("SECRET_TYPE"));
        request.setAdditionalProperties(Map.of(
                "maintenance-window-task-id", "10",
                "maintenance-window-run-id", "20",
                "ignore-prevalidate-errors", "true"));

        underTest.rotateSecretsByCrn(ENVIRONMENT_CRN, request);

        ArgumentCaptor<FreeIpaSecretRotationRequest> requestCaptor = ArgumentCaptor.forClass(FreeIpaSecretRotationRequest.class);
        verify(freeIpaSecretRotationService).rotateSecretsByCrn(eq("acc-1"), eq(ENVIRONMENT_CRN), requestCaptor.capture());
        assertThat(requestCaptor.getValue().getAdditionalProperties()).containsOnly(Map.entry("ignore-prevalidate-errors", "true"));
    }
}
