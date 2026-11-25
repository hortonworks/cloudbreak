package com.sequenceiq.cloudbreak.jerseyclient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.stream.Stream;

import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ClientErrorException;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.InternalServerErrorException;
import jakarta.ws.rs.NotAcceptableException;
import jakarta.ws.rs.NotAllowedException;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.NotSupportedException;
import jakarta.ws.rs.RedirectionException;
import jakarta.ws.rs.ServerErrorException;
import jakarta.ws.rs.ServiceUnavailableException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.sequenceiq.cloudbreak.common.exception.ExceptionResponse;
import com.sequenceiq.cloudbreak.common.exception.WebApplicationExceptionMessageExtractor;
import com.sequenceiq.cloudbreak.common.json.JsonUtil;

class WebApplicationExceptionEnricherTest {

    private static final String FREEIPA_NOT_AVAILABLE = "Freeipa should be in Available state but currently is START_IN_PROGRESS";

    private static final String EXCEPTION_RESPONSE_BODY = "{\"message\":\"" + FREEIPA_NOT_AVAILABLE + "\"}";

    private static final String EXTRACTED_ERROR_MESSAGE = "Error message: \"" + FREEIPA_NOT_AVAILABLE + "\"";

    private Client client;

    @AfterEach
    void tearDown() {
        if (client != null) {
            client.close();
        }
    }

    @Test
    void testExceptionResponseBody() throws Exception {
        BadRequestException original = callFailingWith(BadRequestException.class, 400, EXCEPTION_RESPONSE_BODY);

        Exception result = WebApplicationExceptionEnricher.enrich(original);

        assertThat(result)
                .isExactlyInstanceOf(BadRequestException.class)
                .hasMessage("HTTP 400 Bad Request: " + EXTRACTED_ERROR_MESSAGE)
                .hasCause(original);
        assertSame(original.getResponse(), ((WebApplicationException) result).getResponse());
    }

    @Test
    void testValidationErrorsBody() throws Exception {
        BadRequestException original = callFailingWith(BadRequestException.class, 400,
                JsonUtil.writeValueAsString(Map.of("validationErrors", Map.of("getByCrn.arg0", "Invalid crn"))));

        Exception result = WebApplicationExceptionEnricher.enrich(original);

        assertThat(result).hasMessage("HTTP 400 Bad Request: Validation error: {\"getByCrn.arg0\":\"Invalid crn\"}");
    }

    @Test
    void testValidationErrorsTakePrecedenceOverMessage() throws Exception {
        BadRequestException original = callFailingWith(BadRequestException.class, 400,
                "{\"message\":\"Invalid request\",\"validationErrors\":{\"name\":\"must not be blank\"}}");

        Exception result = WebApplicationExceptionEnricher.enrich(original);

        assertThat(result).hasMessage("HTTP 400 Bad Request: Validation error: {\"name\":\"must not be blank\"}");
    }

    @Test
    void testJsonBodyWithoutKnownFieldsIsAddedRaw() throws Exception {
        BadRequestException original = callFailingWith(BadRequestException.class, 400, "{\"key\":\"value\"}");

        Exception result = WebApplicationExceptionEnricher.enrich(original);

        assertThat(result).hasMessage("HTTP 400 Bad Request: {\"key\":\"value\"}");
    }

    @Test
    void testNonJsonBodyIsTruncated() throws Exception {
        String body = "x".repeat(WebApplicationExceptionEnricher.MAX_RAW_BODY_LENGTH * 2);
        InternalServerErrorException original = callFailingWith(InternalServerErrorException.class, 500, body);

        Exception result = WebApplicationExceptionEnricher.enrich(original);

        assertThat(result.getMessage())
                .startsWith("HTTP 500 Internal Server Error: xxx")
                .endsWith("...")
                .hasSize("HTTP 500 Internal Server Error: ".length() + WebApplicationExceptionEnricher.MAX_RAW_BODY_LENGTH);
    }

    @Test
    void testEmptyBody() throws Exception {
        BadRequestException original = callFailingWith(BadRequestException.class, 400, "");

        assertSame(original, WebApplicationExceptionEnricher.enrich(original));
    }

    @Test
    void testNoEntity() throws Exception {
        BadRequestException original = callFailingWith(BadRequestException.class, 400, null);

        assertSame(original, WebApplicationExceptionEnricher.enrich(original));
    }

    @Test
    void testClosedResponse() throws Exception {
        BadRequestException original = callFailingWith(BadRequestException.class, 400, EXCEPTION_RESPONSE_BODY);
        original.getResponse().close();

        assertSame(original, WebApplicationExceptionEnricher.enrich(original));
    }

    @Test
    void testAlreadyConsumedResponse() {
        Response response = badRequestResponseMock();
        when(response.bufferEntity()).thenThrow(new IllegalStateException("Entity input stream has already been closed"));
        BadRequestException original = new BadRequestException(response);

        assertSame(original, WebApplicationExceptionEnricher.enrich(original));
    }

    @Test
    void testReadEntityFails() {
        Response response = badRequestResponseMock();
        when(response.readEntity(String.class)).thenThrow(new IllegalStateException("Entity input stream has already been closed"));
        BadRequestException original = new BadRequestException(response);

        assertSame(original, WebApplicationExceptionEnricher.enrich(original));
    }

    @Test
    void testBodyIsStillReadableAfterEnrich() throws Exception {
        BadRequestException original = callFailingWith(BadRequestException.class, 400, EXCEPTION_RESPONSE_BODY);

        WebApplicationException result = (WebApplicationException) WebApplicationExceptionEnricher.enrich(original);

        assertThat(result.getResponse().readEntity(ExceptionResponse.class).getMessage()).isEqualTo(FREEIPA_NOT_AVAILABLE);
        assertThat(new WebApplicationExceptionMessageExtractor().getErrorMessage(result)).isEqualTo(EXTRACTED_ERROR_MESSAGE);
    }

    @Test
    void testNotWebApplicationException() {
        RuntimeException original = new RuntimeException("error");

        assertSame(original, WebApplicationExceptionEnricher.enrich(original));
    }

    @Test
    void testUnsupportedTypeIsReturnedAsIs() throws Exception {
        NotFoundException notFound = callFailingWith(NotFoundException.class, 404, "{\"message\":\"not found\"}");
        RedirectionException redirection = callFailingWith(RedirectionException.class, 307, "{\"message\":\"moved\"}", HttpHeaders.LOCATION, "http://other");

        assertSame(notFound, WebApplicationExceptionEnricher.enrich(notFound));
        assertSame(redirection, WebApplicationExceptionEnricher.enrich(redirection));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("supportedTypes")
    void testSupportedTypeKeepsClassResponseAndCause(Class<? extends WebApplicationException> type, int status, String headerName, String headerValue)
            throws Exception {
        WebApplicationException original = callFailingWith(type, status, "{\"message\":\"real reason\"}", headerName, headerValue);

        Exception result = WebApplicationExceptionEnricher.enrich(original);

        assertThat(result)
                .isExactlyInstanceOf(type)
                .hasMessage(original.getMessage() + ": Error message: \"real reason\"")
                .hasCause(original);
        assertSame(original.getResponse(), ((WebApplicationException) result).getResponse());
    }

    static Stream<Arguments> supportedTypes() {
        return Stream.of(
                Arguments.of(BadRequestException.class, 400, null, null),
                Arguments.of(NotAuthorizedException.class, 401, HttpHeaders.WWW_AUTHENTICATE, "Basic"),
                Arguments.of(ForbiddenException.class, 403, null, null),
                Arguments.of(NotAllowedException.class, 405, HttpHeaders.ALLOW, "GET"),
                Arguments.of(NotAcceptableException.class, 406, null, null),
                Arguments.of(NotSupportedException.class, 415, null, null),
                Arguments.of(ClientErrorException.class, 409, null, null),
                Arguments.of(InternalServerErrorException.class, 500, null, null),
                Arguments.of(ServiceUnavailableException.class, 503, null, null),
                Arguments.of(ServerErrorException.class, 502, null, null)
        );
    }

    private Response badRequestResponseMock() {
        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(400);
        when(response.getStatusInfo()).thenReturn(Response.Status.BAD_REQUEST);
        when(response.hasEntity()).thenReturn(true);
        return response;
    }

    private <T extends WebApplicationException> T callFailingWith(Class<T> type, int status, String body) {
        return callFailingWith(type, status, body, null, null);
    }

    private <T extends WebApplicationException> T callFailingWith(Class<T> type, int status, String body, String headerName, String headerValue) {
        Response.ResponseBuilder responseBuilder = Response.status(status);
        if (body != null) {
            responseBuilder.entity(body).type(MediaType.APPLICATION_JSON_TYPE);
        }
        if (headerName != null) {
            responseBuilder.header(headerName, headerValue);
        }
        Response response = responseBuilder.build();
        client = ClientBuilder.newClient().register((ClientRequestFilter) requestContext -> requestContext.abortWith(response));
        return assertThrows(type, () -> client.target("http://localhost").request().get(String.class));
    }
}
