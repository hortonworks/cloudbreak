package com.sequenceiq.cloudbreak.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;

class ThrowableUtilTest {

    @Test
    void collectThrowablesOfNullIsEmpty() {
        assertThat(ThrowableUtil.collectThrowables(null)).isEmpty();
    }

    @Test
    void collectThrowablesOfASingleThrowableContainsOnlyIt() {
        Exception root = new Exception("root");

        assertThat(ThrowableUtil.collectThrowables(root)).containsExactly(root);
    }

    @Test
    void collectThrowablesFollowsTheCauseChainRootFirst() {
        Exception deepest = new IllegalStateException("deepest");
        Exception middle = new RuntimeException("middle", deepest);
        Exception root = new Exception("root", middle);

        assertThat(ThrowableUtil.collectThrowables(root)).containsExactly(root, middle, deepest);
    }

    @Test
    void collectThrowablesIncludesSuppressedExceptionsAfterTheCauseChain() {
        Exception cause = new Exception("cause");
        Exception suppressedWithCause = new Exception("suppressed1", new Exception("suppressedCause"));
        Exception suppressed2 = new Exception("suppressed2");
        Exception root = new Exception("root", cause);
        root.addSuppressed(suppressedWithCause);
        root.addSuppressed(suppressed2);

        List<Throwable> result = ThrowableUtil.collectThrowables(root);

        assertThat(result).containsExactly(root, cause, suppressedWithCause, suppressedWithCause.getCause(), suppressed2);
    }

    @Test
    void collectThrowablesCollectsSuppressedExceptionsOfTheCauses() {
        Exception suppressedOfCause = new Exception("suppressedOfCause");
        Exception cause = new Exception("cause");
        cause.addSuppressed(suppressedOfCause);
        Exception root = new Exception("root", cause);

        assertThat(ThrowableUtil.collectThrowables(root)).containsExactly(root, cause, suppressedOfCause);
    }

    @Test
    void collectThrowablesIsCycleSafe() {
        Exception first = new Exception("first");
        Exception second = new Exception("second", first);
        first.initCause(second);
        second.addSuppressed(first);
        first.addSuppressed(second);

        assertThat(ThrowableUtil.collectThrowables(first)).containsExactly(first, second);
    }

    @Test
    void collectThrowablesReturnsASharedSuppressedThrowableOnlyOnce() {
        Exception shared = new Exception("shared");
        Exception cause = new Exception("cause");
        cause.addSuppressed(shared);
        Exception root = new Exception("root", cause);
        root.addSuppressed(shared);

        assertThat(ThrowableUtil.collectThrowables(root)).containsExactly(root, cause, shared);
    }

    @Test
    void collectThrowablesComparesByIdentity() {
        Exception root = new Exception("same");
        Exception equalLookingCause = new Exception("same");
        root.addSuppressed(equalLookingCause);

        assertThat(ThrowableUtil.collectThrowables(root)).hasSize(2).containsExactly(root, equalLookingCause);
    }

    @Test
    void testNullInput() {
        assertNull(ThrowableUtil.getSpecificCauseRecursively(null, ConstraintViolationException.class), "For null input it shall return with null");
    }

    @Test
    void testNullCause() {
        RuntimeException t = new RuntimeException();
        assertNull(ThrowableUtil.getSpecificCauseRecursively(t, ConstraintViolationException.class), "If no cause found it should return with null");
    }

    @Test
    void testExceptionIsTheRootCause() {
        ConstraintViolationException t = new ConstraintViolationException(null, null, null);
        assertEquals(t, ThrowableUtil.getSpecificCauseRecursively(t, ConstraintViolationException.class),
                "It should return with the same object if the root cause is the exception itself");
    }

    @Test
    void testExpectedExceptionIsOneLevelDeep() {
        ConstraintViolationException t = new ConstraintViolationException(null, null, null);
        RuntimeException rt = new RuntimeException("RT", t);
        assertEquals(t, ThrowableUtil.getSpecificCauseRecursively(rt, ConstraintViolationException.class), "Should find the desired exception if cause s set");
    }
}
