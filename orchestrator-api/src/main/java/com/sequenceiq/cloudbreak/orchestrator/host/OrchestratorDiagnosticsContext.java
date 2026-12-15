package com.sequenceiq.cloudbreak.orchestrator.host;

/**
 * Thread-scoped opt-out of the automatic diagnostics of the failed (or unresponsive minion) salt operations, without passing a flag in the parameters
 * of the call. Use it for callers whose salt calls are probes on a path where a failure was already diagnosed (for example the cdp-doctor probes of the
 * conclusion checker), where the diagnostics would only repeat and delay the answer.
 * <p>
 * The scope is per thread and is not propagated to other threads: salt calls started from another thread (an executor, an async task) inside the scope
 * are diagnosed as usual. Scopes can be nested, the diagnostics stay disabled until the outermost scope ends.
 */
public final class OrchestratorDiagnosticsContext {

    private static final ThreadLocal<Boolean> DIAGNOSTICS_DISABLED = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private OrchestratorDiagnosticsContext() {
    }

    /**
     * Runs the action with the diagnostics disabled on the current thread, and restores the previous state afterwards, even if the action throws.
     */
    public static <T, E extends Exception> T withoutDiagnostics(DiagnosticsSupplier<T, E> action) throws E {
        boolean previous = DIAGNOSTICS_DISABLED.get();
        DIAGNOSTICS_DISABLED.set(Boolean.TRUE);
        try {
            return action.get();
        } finally {
            if (previous) {
                DIAGNOSTICS_DISABLED.set(Boolean.TRUE);
            } else {
                DIAGNOSTICS_DISABLED.remove();
            }
        }
    }

    public static boolean isDiagnosticsDisabled() {
        return DIAGNOSTICS_DISABLED.get();
    }

    @FunctionalInterface
    public interface DiagnosticsSupplier<T, E extends Exception> {

        T get() throws E;
    }
}
