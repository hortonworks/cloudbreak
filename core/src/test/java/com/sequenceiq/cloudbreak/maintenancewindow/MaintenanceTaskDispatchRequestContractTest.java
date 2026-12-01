package com.sequenceiq.cloudbreak.maintenancewindow;

import static com.sequenceiq.cloudbreak.maintenancewindow.MaintenanceTaskDispatchRequestTestBuilder.RESOURCE_CRN;
import static com.sequenceiq.cloudbreak.maintenancewindow.MaintenanceTaskDispatchRequestTestBuilder.aDispatchRequest;
import static org.assertj.core.api.Assertions.assertThat;

import java.beans.Introspector;
import java.beans.PropertyDescriptor;
import java.util.Arrays;
import java.util.Set;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.api.v1.maintenance.model.MaintenanceTaskDispatchRequest;

/**
 * Cloudbreak-specific parts of the maintenance window dispatch DTO. The shared wire contract - every submitter DTO
 * round-tripping the producer's JSON - is covered end-to-end by
 * {@code com.sequenceiq.maintenance.dispatcher.model.MaintenanceTaskDispatchRequestContractTest} in the
 * {@code maintenance} module; this keeps only what is specific to this submitter's {@link MaintenanceTaskDispatchRequest}:
 * its {@code @ValidCrn} resource descriptor, the {@code @AccountIdMatchesResourceCrn} group wiring, and JavaBean access
 * to {@code resourceCrn}.
 */
class MaintenanceTaskDispatchRequestContractTest {

    private static final String WRONG_RESOURCE_TYPE_CRN = "crn:cdp:datalake:us-west-1:acc-12345:datalake:my-dl";

    private static Validator validator;

    @BeforeAll
    static void setUpValidator() {
        ValidatorFactory factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    /**
     * Authorization resolves {@code @ResourceCrn} via commons-beanutils, which needs a {@code getResourceCrn()}
     * accessor; a record (only {@code resourceCrn()}) would silently break internal-actor tenant resolution and 403
     * every dispatch.
     */
    @Test
    void resourceCrnIsDiscoverableAsAJavaBeanProperty() throws Exception {
        PropertyDescriptor[] descriptors =
                Introspector.getBeanInfo(MaintenanceTaskDispatchRequest.class).getPropertyDescriptors();

        PropertyDescriptor resourceCrn = Arrays.stream(descriptors)
                .filter(descriptor -> "resourceCrn".equals(descriptor.getName()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "resourceCrn is not a discoverable JavaBean property; the authorization aspects cannot "
                                + "resolve the target tenant and every dispatch will fail with 403"));

        assertThat(resourceCrn.getReadMethod()).isNotNull();
        assertThat(resourceCrn.getReadMethod().getName()).isEqualTo("getResourceCrn");
        assertThat(resourceCrn.getReadMethod().invoke(aDispatchRequest().build())).isEqualTo(RESOURCE_CRN);
    }

    /**
     * {@code @AccountIdMatchesResourceCrn} only fires when its group is on the annotation and {@code @GroupSequence}
     * redefines {@code Default}; assert that wiring here (the constraint itself is covered by
     * {@code AccountIdMatchesResourceCrnValidatorTest} in {@code common}).
     */
    @Test
    void accountIdMismatchWithResourceCrnIsRejected() {
        MaintenanceTaskDispatchRequest request = aDispatchRequest().withAccountId("other-account").build();

        Set<ConstraintViolation<MaintenanceTaskDispatchRequest>> violations = validator.validate(request);

        assertThat(violations).hasSize(1);
        assertThat(violations.iterator().next().getPropertyPath()).hasToString("accountId");
        assertThat(violations.iterator().next().getMessage()).contains("account_id");
    }

    @Test
    void resourceCrnOfWrongResourceTypeIsRejected() {
        MaintenanceTaskDispatchRequest request = aDispatchRequest().withResourceCrn(WRONG_RESOURCE_TYPE_CRN).build();

        Set<ConstraintViolation<MaintenanceTaskDispatchRequest>> violations = validator.validate(request);

        assertThat(violations).anyMatch(violation -> "resourceCrn".equals(violation.getPropertyPath().toString()));
    }

    @Test
    void dispatchRequestWithThisSubmittersResourceCrnPassesValidation() {
        MaintenanceTaskDispatchRequest request = aDispatchRequest().build();

        assertThat(validator.validate(request)).isEmpty();
    }
}
