package com.sequenceiq.it.cloudbreak.listener;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testng.IInvokedMethod;
import org.testng.IInvokedMethodListener;
import org.testng.ITestContext;
import org.testng.ITestListener;
import org.testng.ITestResult;
import org.testng.internal.invokers.InvokedMethod;

import com.sequenceiq.it.cloudbreak.exception.TestFailException;

/**
 * Handles the test timeouts.
 * <p>
 * Per-method timeout ({@code @Test(timeOut)}): TestNG interrupts the test, records the failure, runs {@code TestInvocationListener} (which persists
 * the resources of the test) and the tear down. {@link #onTestFailedWithTimeout(ITestResult)} only logs it; it must not persist the resources again.
 * <p>
 * Suite timeout: TestNG shuts down the worker pool and finishes the suite without waiting for the running tests, then the application exits.
 * A test which is still running never gets a result and its tear down never runs, so its resources would leak. This listener tracks the running
 * test methods. In {@link #onFinish(ITestContext)} (which TestNG calls on the suite thread after the suite timeout) it marks the tests which are
 * still running as failed, adds them to the failed tests of the context and persists their resources in the resource_names JSON file via
 * {@link TestInvocationListener}, so the clean up job can delete them. The hung thread is neither interrupted nor waited for.
 * <p>
 * The state is static, because TestNG may create more instances of the listener (added by instance and by class name);
 * {@link Map#remove(Object)} guarantees that only one of them handles a test.
 */
public class TestTimeoutListener implements IInvokedMethodListener, ITestListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(TestTimeoutListener.class);

    private static final Map<ITestResult, RunningTest> RUNNING_TESTS = new ConcurrentHashMap<>();

    @Override
    public void beforeInvocation(IInvokedMethod invokedMethod, ITestResult testResult) {
        if (invokedMethod.isTestMethod()) {
            RUNNING_TESTS.put(testResult, new RunningTest(System.currentTimeMillis()));
        }
    }

    @Override
    public void afterInvocation(IInvokedMethod invokedMethod, ITestResult testResult) {
        if (invokedMethod.isTestMethod()) {
            RUNNING_TESTS.remove(testResult);
        }
    }

    @Override
    public void onTestFailedWithTimeout(ITestResult result) {
        LOGGER.error("Test timed out: '{}' it took: '{}' ms", result.getName(), result.getEndMillis() - result.getStartMillis());
    }

    @Override
    public void onFinish(ITestContext context) {
        List<ITestResult> unfinished = RUNNING_TESTS.keySet().stream()
                .filter(result -> Objects.equals(result.getTestContext(), context))
                .toList();
        for (ITestResult result : unfinished) {
            // remove returns the value only once, so only one listener instance handles a test
            RunningTest runningTest = RUNNING_TESTS.remove(result);
            if (runningTest != null) {
                markFailed(context, result, runningTest);
            }
        }
    }

    private void markFailed(ITestContext context, ITestResult result, RunningTest runningTest) {
        long now = System.currentTimeMillis();
        String description = String.format("(started at %s, ran %d min)", Instant.ofEpochMilli(runningTest.startMillis()),
                Duration.ofMillis(now - runningTest.startMillis()).toMinutes());
        LOGGER.error("Test '{}' did not finish before the suite timeout {}, marking it as failed", result.getName(), description);
        result.setStatus(ITestResult.FAILURE);
        result.setThrowable(new TestFailException("Test did not finish before the suite timeout " + description));
        result.setEndMillis(now);
        if (!containsResult(context, result)) {
            context.getFailedTests().addResult(result);
        }
        LOGGER.info("Invoking TestInvocationListener to persist created resources in a JSON output file for clean up job.");
        new TestInvocationListener().afterInvocation(new InvokedMethod(now, result), result);
    }

    private boolean containsResult(ITestContext context, ITestResult result) {
        return context.getFailedTests().getAllResults().contains(result)
                || context.getPassedTests().getAllResults().contains(result)
                || context.getSkippedTests().getAllResults().contains(result);
    }

    private record RunningTest(long startMillis) {
    }
}
