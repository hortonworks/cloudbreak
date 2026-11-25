package com.sequenceiq.mock.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.HttpStatusCodeException;

class RestResponseEntityExceptionHandlerTest {

    private final RestResponseEntityExceptionHandler underTest = new RestResponseEntityExceptionHandler();

    @Test
    void testGatewayTimeoutIsReturnedWithTheStatusText() {
        HttpStatusCodeException exception = HttpServerErrorException.create(HttpStatus.GATEWAY_TIMEOUT, "Gateway Timeout",
                HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);

        ResponseEntity<Object> response = underTest.handleHttpStatusCodeException(exception);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(response.getBody()).isEqualTo("Gateway Timeout");
    }

    @Test
    void testClientErrorIsReturnedWithTheStatusText() {
        HttpStatusCodeException exception = HttpClientErrorException.create(HttpStatus.BAD_REQUEST, "Bad Request",
                HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);

        ResponseEntity<Object> response = underTest.handleHttpStatusCodeException(exception);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isEqualTo("Bad Request");
    }

    @Test
    void testServerErrorWithCustomStatusTextKeepsStatusCode() {
        HttpStatusCodeException exception = new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE, "mock is down");

        ResponseEntity<Object> response = underTest.handleHttpStatusCodeException(exception);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).isEqualTo("mock is down");
    }
}
