package com.sequenceiq.environment.exception.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status;

import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import com.sequenceiq.cloudbreak.common.exception.ExceptionResponse;
import com.sequenceiq.environment.environment.domain.Environment;

public class OptimisticLockingFailureExceptionMapperTest {

    private final OptimisticLockingFailureExceptionMapper underTest = new OptimisticLockingFailureExceptionMapper();

    @Test
    void mapsToConflictWithARetryableMessageInsteadOfTheHibernateInternals() {
        ObjectOptimisticLockingFailureException exception = new ObjectOptimisticLockingFailureException(Environment.class, 1L);

        Object entity;
        try (Response response = underTest.toResponse(exception)) {
            assertThat(response.getStatusInfo()).isEqualTo(Status.CONFLICT);
            entity = response.getEntity();
        }
        assertThat(entity).isInstanceOf(ExceptionResponse.class);
        assertThat(((ExceptionResponse) entity).getMessage())
                .isEqualTo("The resource has been modified by another request in the meantime, please retry the operation.");
    }
}
