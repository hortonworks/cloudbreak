package com.sequenceiq.freeipa.controller.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.validation.ValidationResult;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.image.ImageSettingsRequest;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.instance.InstanceGroupRequest;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.create.CreateFreeIpaRequest;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.create.FreeIpaMaintenanceWindowScheduleRequest;
import com.sequenceiq.freeipa.maintenancewindow.FreeIpaMaintenanceWindowScheduleService;
import com.sequenceiq.freeipa.service.image.SupportedOsService;
import com.sequenceiq.freeipa.service.stack.StackService;
import com.sequenceiq.freeipa.util.CrnService;
import com.sequenceiq.maintenance.api.v1.schedule.validation.MaintenanceWindowValidationMessages;

@SpringBootTest
@ExtendWith(SpringExtension.class)
@TestPropertySource(properties = {
        "freeipa.max.instances=4",
        "freeipa.max.instance.groups=1"
})
@ContextConfiguration(classes = CreateFreeIpaRequestValidator.class)
class CreateFreeIpaRequestValidatorTest {

    private static final String ACCOUNT_ID = "accountId";

    @Autowired
    private CreateFreeIpaRequestValidator underTest;

    @MockitoBean
    private StackService stackService;

    @MockitoBean
    private CrnService crnService;

    @MockitoBean
    private SupportedOsService supportedOsService;

    @MockitoBean
    private EntitlementService entitlementService;

    @BeforeEach
    void setUp() {
        when(crnService.getCurrentAccountId()).thenReturn(ACCOUNT_ID);
        when(supportedOsService.isSupported(any())).thenReturn(true);
        // Default: maintenance service not wired in (empty Optional). Individual tests override as needed.
        ReflectionTestUtils.setField(underTest, "maintenanceScheduleService", Optional.empty());
    }

    @Test
    void validateShouldNotContainErrors() {
        CreateFreeIpaRequest request = new CreateFreeIpaRequest();
        InstanceGroupRequest instanceGroupRequest = new InstanceGroupRequest();
        instanceGroupRequest.setNodeCount(1);
        request.setInstanceGroups(List.of(instanceGroupRequest));

        ValidationResult result = underTest.validate(request);

        assertThat(result.hasError()).isFalse();
    }

    @Test
    void validateShouldNotContainErrorsForHA() {
        CreateFreeIpaRequest request = new CreateFreeIpaRequest();
        InstanceGroupRequest instanceGroupRequest = new InstanceGroupRequest();
        instanceGroupRequest.setNodeCount(2);
        request.setInstanceGroups(List.of(instanceGroupRequest));

        ValidationResult result = underTest.validate(request);

        assertThat(result.hasError()).isFalse();
    }

    @Test
    void validateShouldContainErrorWhenMaintenanceScheduleRequestedButServiceNotConfigured() {
        CreateFreeIpaRequest request = new CreateFreeIpaRequest();
        InstanceGroupRequest instanceGroupRequest = new InstanceGroupRequest();
        instanceGroupRequest.setNodeCount(1);
        request.setInstanceGroups(List.of(instanceGroupRequest));
        request.setMaintenanceWindowSchedule(new FreeIpaMaintenanceWindowScheduleRequest());

        ValidationResult result = underTest.validate(request);

        assertThat(result.hasError()).isTrue();
        assertThat(result.getErrors()).contains(MaintenanceWindowValidationMessages.NOT_CONFIGURED_VALIDATION_ERROR);
    }

    @Test
    void validateShouldContainErrorWhenMaintenanceScheduleRequestedButAccountNotEntitled() {
        ReflectionTestUtils.setField(underTest, "maintenanceScheduleService",
                Optional.of(mock(FreeIpaMaintenanceWindowScheduleService.class)));
        when(entitlementService.isMaintenanceWindowEnabled(ACCOUNT_ID)).thenReturn(false);
        CreateFreeIpaRequest request = new CreateFreeIpaRequest();
        InstanceGroupRequest instanceGroupRequest = new InstanceGroupRequest();
        instanceGroupRequest.setNodeCount(1);
        request.setInstanceGroups(List.of(instanceGroupRequest));
        request.setMaintenanceWindowSchedule(new FreeIpaMaintenanceWindowScheduleRequest());

        ValidationResult result = underTest.validate(request);

        assertThat(result.hasError()).isTrue();
        assertThat(result.getErrors()).contains(MaintenanceWindowValidationMessages.NOT_ENTITLED_VALIDATION_ERROR);
    }

    @Test
    void validateShouldContainErrorsWhenThereAreNoInstanceGroups() {
        CreateFreeIpaRequest request = new CreateFreeIpaRequest();

        ValidationResult result = underTest.validate(request);

        assertThat(result.hasError()).isTrue();
    }

    @Test
    void validateShouldContainErrorsWhenThereAreZeroNodes() {
        CreateFreeIpaRequest request = new CreateFreeIpaRequest();
        InstanceGroupRequest instanceGroupRequest = new InstanceGroupRequest();
        instanceGroupRequest.setNodeCount(0);
        request.setInstanceGroups(List.of(instanceGroupRequest));

        ValidationResult result = underTest.validate(request);

        assertThat(result.hasError()).isTrue();
    }

    @Test
    void validateShouldContainErrorsWhenThereAreTooManyNodes() {
        CreateFreeIpaRequest request = new CreateFreeIpaRequest();
        InstanceGroupRequest instanceGroupRequest = new InstanceGroupRequest();
        instanceGroupRequest.setNodeCount(5);
        request.setInstanceGroups(List.of(instanceGroupRequest));

        ValidationResult result = underTest.validate(request);

        assertThat(result.hasError()).isTrue();
    }

    @Test
    void validateShouldContainErrorsWhenThereAreTooManyInstanceGroups() {
        CreateFreeIpaRequest request = new CreateFreeIpaRequest();
        InstanceGroupRequest instanceGroupRequest = new InstanceGroupRequest();
        instanceGroupRequest.setNodeCount(1);
        request.setInstanceGroups(List.of(instanceGroupRequest, instanceGroupRequest));

        ValidationResult result = underTest.validate(request);

        assertThat(result.hasError()).isTrue();
    }

    @Test
    void validateSupportedOs() {
        CreateFreeIpaRequest request = new CreateFreeIpaRequest();
        ImageSettingsRequest image = new ImageSettingsRequest();
        image.setOs("redhat8");
        request.setImage(image);
        when(supportedOsService.isSupported(image.getOs())).thenReturn(false);

        ValidationResult result = underTest.validate(request);

        assertThat(result.hasError()).isTrue();
        assertThat(result.getFormattedErrors()).contains("Requested FreeIPA os 'redhat8' is not supported");
    }
}
