package com.sequenceiq.it.cloudbreak.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.sequenceiq.it.cloudbreak.exception.TestFailException;

class TestContextWaitingForTest {

    private final TestContext underTest = new E2ETestContext();

    @AfterEach
    void tearDown() {
        Thread.interrupted();
    }

    @Test
    void testInterruptedWaitingThrowsAndRestoresInterruptFlag() {
        Thread.currentThread().interrupt();

        TestFailException exception = assertThrows(TestFailException.class, () -> underTest.waitingFor(Duration.ofSeconds(60), "interrupted"));

        assertThat(exception).hasCauseInstanceOf(InterruptedException.class);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }
}
