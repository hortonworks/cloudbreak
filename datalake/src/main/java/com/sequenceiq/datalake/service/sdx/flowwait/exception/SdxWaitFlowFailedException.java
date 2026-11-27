package com.sequenceiq.datalake.service.sdx.flowwait.exception;

/**
 * Breaks a wait task when the awaited flow is known to have failed. Its message is the failure reason of the flow and is shown to the
 * customer, unlike other reasons a wait task can stop for.
 */
public class SdxWaitFlowFailedException extends RuntimeException {

    public SdxWaitFlowFailedException(String failureReason) {
        super(failureReason);
    }
}
