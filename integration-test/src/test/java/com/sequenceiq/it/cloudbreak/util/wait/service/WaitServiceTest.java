package com.sequenceiq.it.cloudbreak.util.wait.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.exception.TestFailException;

class WaitServiceTest {

    private final WaitService<WaitObject> underTest = new WaitService<>();

    private final StatusChecker<WaitObject> statusChecker = mock(StatusChecker.class);

    private final WaitObject waitObject = mock(WaitObject.class);

    private final TestContext testContext = mock(TestContext.class);

    @AfterEach
    void tearDown() {
        Thread.interrupted();
    }

    @Test
    void testInterruptedWhileSleepingStopsWaitingAndRestoresInterruptFlag() {
        Thread.currentThread().interrupt();

        TestFailException exception = assertThrows(TestFailException.class,
                () -> underTest.waitObject(statusChecker, waitObject, testContext, Duration.ofSeconds(60), 10, 1));

        assertThat(exception).hasCauseInstanceOf(InterruptedException.class);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }
}
