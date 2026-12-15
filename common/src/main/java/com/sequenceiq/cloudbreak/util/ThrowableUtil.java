package com.sequenceiq.cloudbreak.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import com.sequenceiq.cloudbreak.common.exception.NotFoundException;

public class ThrowableUtil {

    private ThrowableUtil() {
    }

    public static <T> T getSpecificCauseRecursively(Throwable t, Class<T> causeType) {
        if (causeType.isInstance(t)) {
            return causeType.cast(t);
        } else if (t == null) {
            return null;
        }
        return getSpecificCauseRecursively(t.getCause(), causeType);
    }

    /**
     * Collects the given throwable, its cause chain and all the suppressed exceptions, depth first: the root first, then its cause (recursively),
     * then its suppressed exceptions (recursively). Every throwable is returned once, even if the graph contains cycles, and null is ignored.
     * <p>
     * commons-lang3 {@code ExceptionUtils.getThrowableList} is not used, because it follows the cause chain only and skips the suppressed exceptions.
     *
     * @param root the throwable to start from, may be null
     * @return the throwables in discovery order, empty when the root is null
     */
    public static List<Throwable> collectThrowables(Throwable root) {
        List<Throwable> result = new ArrayList<>();
        collect(root, Collections.newSetFromMap(new IdentityHashMap<>()), result);
        return result;
    }

    private static void collect(Throwable throwable, Set<Throwable> visited, List<Throwable> result) {
        if (throwable == null || !visited.add(throwable)) {
            return;
        }
        result.add(throwable);
        collect(throwable.getCause(), visited, result);
        for (Throwable suppressed : throwable.getSuppressed()) {
            collect(suppressed, visited, result);
        }
    }

    public static Supplier<NotFoundException> notFound(String what, Object which) {
        return () -> new NotFoundException(String.format("%s '%s' not found.", what, which));
    }
}
