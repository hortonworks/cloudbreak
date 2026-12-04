package com.sequenceiq.cloudbreak.jerseyclient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.Signature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.common.exception.ExceptionResponse;
import com.sequenceiq.cloudbreak.common.exception.WebApplicationExceptionMessageExtractor;
import com.sequenceiq.cloudbreak.common.json.JsonUtil;
import com.sequenceiq.cloudbreak.common.metrics.MetricService;
import com.sequenceiq.cloudbreak.common.metrics.type.MetricTag;
import com.sequenceiq.cloudbreak.common.metrics.type.MetricType;
import com.sequenceiq.cloudbreak.concurrent.FlowThreadUtil;

@ExtendWith(MockitoExtension.class)
class RetryAndMetricsJerseyClientAspectTest {

    private static final String FREEIPA_NOT_AVAILABLE = "Freeipa should be in Available state but currently is START_IN_PROGRESS";

    private static final String EXTRACTED_ERROR_MESSAGE = "Error message: \"" + FREEIPA_NOT_AVAILABLE + "\"";

    private final RetryAndMetricsJerseyClientAspect underTest = new RetryAndMetricsJerseyClientAspect();

    @Mock
    private MetricService metricService;

    @Mock
    private ProceedingJoinPoint proceedingJoinPoint;

    @Mock
    private Signature signature;

    private Client client;

    @BeforeEach
    void setUp() {
        RetryTemplate noRetry = RetryTemplate.builder().maxAttempts(1).build();
        ReflectionTestUtils.setField(underTest, "jerseyClientRetryTemplate", noRetry);
        ReflectionTestUtils.setField(underTest, "quartzJerseyClientRetryTemplate", noRetry);
        ReflectionTestUtils.setField(underTest, "flowJerseyClientRetryTemplate", noRetry);
        ReflectionTestUtils.setField(underTest, "metricService", metricService);
        when(proceedingJoinPoint.getSignature()).thenReturn(signature);
        when(signature.getDeclaringType()).thenReturn(RetryAndMetricsJerseyClientAspectTest.class);
        when(signature.getName()).thenReturn("start");
    }

    @AfterEach
    void tearDown() {
        if (client != null) {
            client.close();
        }
    }

    @Test
    // CHECKSTYLE:OFF
    void testBadRequestIsRethrownWithTheResponseBodyMessage() throws Throwable {
    // CHECKSTYLE:ON
        BadRequestException original = callFailingWith(Response.Status.BAD_REQUEST, BadRequestException.class);
        when(proceedingJoinPoint.proceed()).thenThrow(original);

        BadRequestException thrown = assertThrows(BadRequestException.class, () -> underTest.restApiCallWithRetryAndMetrics(proceedingJoinPoint));

        assertThat(thrown)
                .hasMessage("HTTP 400 Bad Request: " + EXTRACTED_ERROR_MESSAGE)
                .hasCause(original);
        assertThat(new WebApplicationExceptionMessageExtractor().getErrorMessage(thrown)).isEqualTo(EXTRACTED_ERROR_MESSAGE);
        verify(metricService).incrementMetricCounter(MetricType.REST_OPERATION_FAILED,
                MetricTag.TARGET_API.name(), RetryAndMetricsJerseyClientAspectTest.class.getSimpleName(),
                MetricTag.TARGET_METHOD.name(), "start",
                MetricTag.EXCEPTION_TYPE.name(), BadRequestException.class.getName());
    }

    @Test
    // CHECKSTYLE:OFF
    void testNotFoundIsRethrownUntouched() throws Throwable {
    // CHECKSTYLE:ON
        NotFoundException original = callFailingWith(Response.Status.NOT_FOUND, NotFoundException.class);
        when(proceedingJoinPoint.proceed()).thenThrow(original);

        NotFoundException thrown = assertThrows(NotFoundException.class, () -> underTest.restApiCallWithRetryAndMetrics(proceedingJoinPoint));

        assertSame(original, thrown);
        assertThat(thrown.getResponse().readEntity(ExceptionResponse.class).getMessage()).isEqualTo(FREEIPA_NOT_AVAILABLE);
    }

    @Test
    // CHECKSTYLE:OFF
    void testOtherExceptionIsRethrownUntouched() throws Throwable {
    // CHECKSTYLE:ON
        IllegalStateException original = new IllegalStateException("error");
        when(proceedingJoinPoint.proceed()).thenThrow(original);

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> underTest.restApiCallWithRetryAndMetrics(proceedingJoinPoint));

        assertSame(original, thrown);
    }

    @Test
    // CHECKSTYLE:OFF
    void testFlowThreadUsesFlowRetryTemplate() throws Throwable {
    // CHECKSTYLE:ON
        ReflectionTestUtils.setField(underTest, "flowJerseyClientRetryTemplate", RetryTemplate.builder().maxAttempts(3).noBackoff().build());
        IllegalStateException original = new IllegalStateException("error");
        when(proceedingJoinPoint.proceed()).thenThrow(original);

        String originalThreadName = Thread.currentThread().getName();
        Thread.currentThread().setName(FlowThreadUtil.FLOW_THREAD_NAME_PREFIX + "-0");
        try {
            IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> underTest.restApiCallWithRetryAndMetrics(proceedingJoinPoint));
            assertSame(original, thrown);
        } finally {
            Thread.currentThread().setName(originalThreadName);
        }
        verify(proceedingJoinPoint, times(3)).proceed();
    }

    private <T extends WebApplicationException> T callFailingWith(Response.Status status, Class<T> type) throws Exception {
        Response response = Response.status(status)
                .entity(JsonUtil.writeValueAsString(new ExceptionResponse(FREEIPA_NOT_AVAILABLE)))
                .type(MediaType.APPLICATION_JSON_TYPE)
                .build();
        client = ClientBuilder.newClient().register((ClientRequestFilter) requestContext -> requestContext.abortWith(response));
        return assertThrows(type, () -> client.target("http://localhost").request().get(String.class));
    }
}
