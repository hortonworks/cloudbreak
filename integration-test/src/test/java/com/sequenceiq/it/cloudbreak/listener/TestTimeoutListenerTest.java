package com.sequenceiq.it.cloudbreak.listener;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testng.IInvokedMethod;
import org.testng.IResultMap;
import org.testng.ITestContext;
import org.testng.ITestResult;

import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.exception.TestFailException;

class TestTimeoutListenerTest {

    private final TestTimeoutListener underTest = new TestTimeoutListener();

    private final ITestContext testContext = mock(ITestContext.class);

    private final IResultMap failedTests = mock(IResultMap.class);

    private final IResultMap passedTests = mock(IResultMap.class);

    private final IResultMap skippedTests = mock(IResultMap.class);

    private final ITestResult testResult = mock(ITestResult.class);

    private final IInvokedMethod testMethod = mock(IInvokedMethod.class);

    private final TestContext cloudbreakTestContext = mock(TestContext.class);

    @BeforeEach
    void setUp() {
        when(testMethod.isTestMethod()).thenReturn(true);
        when(testResult.getTestContext()).thenReturn(testContext);
        when(testResult.getName()).thenReturn("myTest");
        when(testResult.getParameters()).thenReturn(new Object[]{cloudbreakTestContext});
        when(cloudbreakTestContext.getResourceNames()).thenReturn(Map.of());
        when(testContext.getFailedTests()).thenReturn(failedTests);
        when(testContext.getPassedTests()).thenReturn(passedTests);
        when(testContext.getSkippedTests()).thenReturn(skippedTests);
        when(failedTests.getAllResults()).thenReturn(Set.of());
        when(passedTests.getAllResults()).thenReturn(Set.of());
        when(skippedTests.getAllResults()).thenReturn(Set.of());
    }

    @Test
    void testFinishedTestIsNotTouched() {
        underTest.beforeInvocation(testMethod, testResult);
        underTest.afterInvocation(testMethod, testResult);

        underTest.onFinish(testContext);

        verify(testResult, never()).setStatus(ITestResult.FAILURE);
        verify(failedTests, never()).addResult(any());
    }

    @Test
    void testUnfinishedTestIsMarkedFailedAndItsResourcesArePersisted() {
        underTest.beforeInvocation(testMethod, testResult);

        underTest.onFinish(testContext);

        verify(testResult).setStatus(ITestResult.FAILURE);
        verify(testResult).setThrowable(any(TestFailException.class));
        verify(testResult).setEndMillis(anyLong());
        verify(failedTests).addResult(testResult);
        // TestInvocationListener reads the resources of the test context to write the resource_names JSON file
        verify(cloudbreakTestContext, atLeastOnce()).getResourceNames();
    }

    @Test
    void testUnfinishedTestIsHandledOnlyOnce() {
        underTest.beforeInvocation(testMethod, testResult);

        underTest.onFinish(testContext);
        underTest.onFinish(testContext);

        verify(failedTests).addResult(testResult);
    }

    @Test
    void testUnfinishedTestAlreadyInResultMapIsNotAddedAgain() {
        when(failedTests.getAllResults()).thenReturn(Set.of(testResult));
        underTest.beforeInvocation(testMethod, testResult);

        underTest.onFinish(testContext);

        verify(testResult).setStatus(ITestResult.FAILURE);
        verify(failedTests, never()).addResult(any());
    }

    @Test
    void testTestOfOtherContextIsNotTouched() {
        underTest.beforeInvocation(testMethod, testResult);

        underTest.onFinish(mock(ITestContext.class));

        verify(testResult, never()).setStatus(ITestResult.FAILURE);
        verify(failedTests, never()).addResult(any());
        underTest.afterInvocation(testMethod, testResult);
    }

    @Test
    void testConfigurationMethodIsNotTracked() {
        IInvokedMethod configMethod = mock(IInvokedMethod.class);
        when(configMethod.isTestMethod()).thenReturn(false);
        underTest.beforeInvocation(configMethod, testResult);

        underTest.onFinish(testContext);

        verify(testResult, never()).setStatus(ITestResult.FAILURE);
        verify(failedTests, never()).addResult(any());
    }

    @Test
    void testTestFailedWithTimeoutOnlyLogs() {
        underTest.onTestFailedWithTimeout(testResult);

        verify(testResult).getStartMillis();
        verify(testResult).getEndMillis();
        verify(testResult, never()).getParameters();
        verify(testResult, never()).setStatus(anyInt());
        verify(failedTests, never()).addResult(any());
        verifyNoInteractions(cloudbreakTestContext);
    }
}
