package com.sequenceiq.cloudbreak.jerseyclient;

import java.util.Map;

import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ClientErrorException;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.InternalServerErrorException;
import jakarta.ws.rs.NotAcceptableException;
import jakarta.ws.rs.NotAllowedException;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.NotSupportedException;
import jakarta.ws.rs.ServerErrorException;
import jakarta.ws.rs.ServiceUnavailableException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.sequenceiq.cloudbreak.common.exception.WebApplicationExceptionMessageExtractor;

public final class WebApplicationExceptionEnricher {

    static final int MAX_RAW_BODY_LENGTH = 1000;

    private static final Logger LOGGER = LoggerFactory.getLogger(WebApplicationExceptionEnricher.class);

    private static final Map<Class<?>, CopyConstructor> COPY_CONSTRUCTORS = Map.of(
            BadRequestException.class, BadRequestException::new,
            NotAuthorizedException.class, NotAuthorizedException::new,
            ForbiddenException.class, ForbiddenException::new,
            NotAllowedException.class, NotAllowedException::new,
            NotAcceptableException.class, NotAcceptableException::new,
            NotSupportedException.class, NotSupportedException::new,
            ClientErrorException.class, ClientErrorException::new,
            InternalServerErrorException.class, InternalServerErrorException::new,
            ServiceUnavailableException.class, ServiceUnavailableException::new,
            ServerErrorException.class, ServerErrorException::new);

    private WebApplicationExceptionEnricher() {
    }

    public static Exception enrich(Exception exception) {
        CopyConstructor copyConstructor = COPY_CONSTRUCTORS.get(exception.getClass());
        if (copyConstructor != null) {
            WebApplicationException webApplicationException = (WebApplicationException) exception;
            try {
                String detail = extractDetail(webApplicationException.getResponse());
                if (StringUtils.isNotBlank(detail)) {
                    return copyConstructor.create(webApplicationException.getMessage() + ": " + detail, webApplicationException.getResponse(),
                            webApplicationException);
                }
            } catch (Exception e) {
                LOGGER.debug("Cannot add the response body to the message of {}", exception.getClass().getName(), e);
            }
        }
        return exception;
    }

    private static String extractDetail(Response response) {
        if (response == null || !response.hasEntity()) {
            return null;
        }
        response.bufferEntity();
        String body = response.readEntity(String.class);
        if (StringUtils.isBlank(body)) {
            return null;
        }
        return StringUtils.abbreviate(WebApplicationExceptionMessageExtractor.getErrorMessageFromResponseBody(body).strip(), MAX_RAW_BODY_LENGTH);
    }

    @FunctionalInterface
    private interface CopyConstructor {
        WebApplicationException create(String message, Response response, Throwable cause);
    }
}
