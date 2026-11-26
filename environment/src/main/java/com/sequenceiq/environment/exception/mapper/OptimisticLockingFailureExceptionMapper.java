package com.sequenceiq.environment.exception.mapper;

import jakarta.ws.rs.core.Response.Status;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;

import ch.qos.logback.classic.Level;

@Component
public class OptimisticLockingFailureExceptionMapper extends EnvironmentBaseExceptionMapper<OptimisticLockingFailureException> {

    @Override
    protected String getErrorMessage(OptimisticLockingFailureException exception) {
        return "The resource has been modified by another request in the meantime, please retry the operation.";
    }

    @Override
    protected Level getLogLevel() {
        return Level.WARN;
    }

    @Override
    public Status getResponseStatus(OptimisticLockingFailureException exception) {
        return Status.CONFLICT;
    }

    @Override
    public Class<OptimisticLockingFailureException> getExceptionType() {
        return OptimisticLockingFailureException.class;
    }
}
