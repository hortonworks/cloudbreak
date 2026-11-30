package com.sequenceiq.cloudbreak.orchestrator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorFailedException;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorInProgressException;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorTimeoutException;
import com.sequenceiq.cloudbreak.orchestrator.state.ExitCriteria;
import com.sequenceiq.cloudbreak.orchestrator.state.ExitCriteriaModel;
import com.sequenceiq.cloudbreak.service.CloudbreakException;

class SimpleOrchestratorBootstrapRunnerTest {

    private static final String EXCEPTION_MESSAGE = "exceptionTest";

    @Test
    void bootstrapSuccessWithoutException() throws Exception {
        MDC.put("test", "test");
        Boolean call = new OrchestratorBootstrapRunner(new MockBootstrapRunner(1),
                new MockExitCriteria(),
                new MockExitCriteriaModel(),
                MDC.getCopyOfContextMap()).call();
        assertEquals(true, call);
    }

    @Test
    void bootstrapSuccessWithException() throws Exception {
        MDC.put("test", "test");
        OrchestratorBootstrapRunner runner = new OrchestratorBootstrapRunner(new MockBootstrapRunner(-1),
                new MockExitCriteria(),
                new MockExitCriteriaModel(),
                MDC.getCopyOfContextMap(), 2, 1, 2);
        Boolean result = null;
        try {
            result = runner.call();
        } catch (CloudbreakOrchestratorTimeoutException exception) {
            assertTrue(exception.getMessage().contains(EXCEPTION_MESSAGE));
        }
        assertNull(result);
    }

    @Test
    void bootstrapInProgressUntilRetryLimitIsReportedAsTimeout() {
        OrchestratorBootstrapRunner runner = new OrchestratorBootstrapRunner(new AlwaysFailingBootstrap(new CloudbreakOrchestratorInProgressException(
                EXCEPTION_MESSAGE)), new MockExitCriteria(), new MockExitCriteriaModel(), MDC.getCopyOfContextMap(), 2, 1, 2);

        CloudbreakOrchestratorTimeoutException exception = assertThrows(CloudbreakOrchestratorTimeoutException.class, runner::call);

        assertTrue(exception.getMessage().startsWith("Timeout: Orchestrator component failed to finish in"));
        assertTrue(exception.getMessage().contains(EXCEPTION_MESSAGE));
    }

    @Test
    void bootstrapFailureIsReportedAsFailed() {
        OrchestratorBootstrapRunner runner = new OrchestratorBootstrapRunner(new AlwaysFailingBootstrap(new CloudbreakOrchestratorFailedException(
                EXCEPTION_MESSAGE)), new MockExitCriteria(), new MockExitCriteriaModel(), MDC.getCopyOfContextMap(), 2, 1, 2, ex -> false);

        CloudbreakOrchestratorFailedException exception = assertThrows(CloudbreakOrchestratorFailedException.class, runner::call);

        assertTrue(exception.getMessage().startsWith("Failed: Orchestrator component went failed in"));
        assertTrue(exception.getMessage().contains(EXCEPTION_MESSAGE));
    }

    private static class AlwaysFailingBootstrap implements OrchestratorBootstrap {

        private final Exception exception;

        private AlwaysFailingBootstrap(Exception exception) {
            this.exception = exception;
        }

        @Override
        public Boolean call() throws Exception {
            throw exception;
        }

        @Override
        public String toString() {
            return "AlwaysFailingBootstrap{" +
                    "exception=" + exception +
                    '}';
        }
    }

    private static class MockBootstrapRunner implements OrchestratorBootstrap {

        private int count;

        private final int retryOk;

        private MockBootstrapRunner(int retryOk) {
            this.retryOk = retryOk;
        }

        @Override
        public Boolean call() throws Exception {
            count++;
            if (count != retryOk) {
                throw new CloudbreakException(EXCEPTION_MESSAGE);
            } else {
                return true;
            }
        }

        @Override
        public String toString() {
            return "MockBootstrapRunner{" +
                    "count=" + count +
                    ", retryOk=" + retryOk +
                    '}';
        }
    }

    private static class MockExitCriteriaModel extends ExitCriteriaModel {

    }

    private static class MockExitCriteria implements ExitCriteria {

        @Override
        public boolean isExitNeeded(ExitCriteriaModel exitCriteriaModel) {
            return false;
        }

        @Override
        public String exitMessage() {
            return "test";
        }
    }
}