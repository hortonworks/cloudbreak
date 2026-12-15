package com.sequenceiq.cloudbreak.orchestrator.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

class OrchestratorDiagnosticsContextTest {

    @Test
    void diagnosticsAreEnabledByDefault() {
        assertFalse(OrchestratorDiagnosticsContext.isDiagnosticsDisabled());
    }

    @Test
    void diagnosticsAreDisabledInsideAndEnabledAfter() {
        String result = OrchestratorDiagnosticsContext.withoutDiagnostics(() -> {
            assertTrue(OrchestratorDiagnosticsContext.isDiagnosticsDisabled());
            return "result";
        });

        assertEquals("result", result);
        assertFalse(OrchestratorDiagnosticsContext.isDiagnosticsDisabled());
    }

    @Test
    void stateIsRestoredAfterAnException() {
        IllegalStateException failure = new IllegalStateException("failed");

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> OrchestratorDiagnosticsContext.withoutDiagnostics(() -> {
            throw failure;
        }));

        assertSame(failure, thrown);
        assertFalse(OrchestratorDiagnosticsContext.isDiagnosticsDisabled());
    }

    @Test
    void checkedExceptionIsPropagated() {
        IOException failure = new IOException("failed");

        IOException thrown = assertThrows(IOException.class, () -> OrchestratorDiagnosticsContext.<String, IOException>withoutDiagnostics(() -> {
            throw failure;
        }));

        assertSame(failure, thrown);
        assertFalse(OrchestratorDiagnosticsContext.isDiagnosticsDisabled());
    }

    @Test
    void nestedScopeKeepsDiagnosticsDisabledUntilTheOuterScopeEnds() {
        OrchestratorDiagnosticsContext.withoutDiagnostics(() -> {
            OrchestratorDiagnosticsContext.withoutDiagnostics(() -> {
                assertTrue(OrchestratorDiagnosticsContext.isDiagnosticsDisabled());
                return null;
            });
            assertTrue(OrchestratorDiagnosticsContext.isDiagnosticsDisabled());
            return null;
        });

        assertFalse(OrchestratorDiagnosticsContext.isDiagnosticsDisabled());
    }

    @Test
    void nestedScopeFailureKeepsTheOuterScopeDisabled() {
        OrchestratorDiagnosticsContext.withoutDiagnostics(() -> {
            assertThrows(IllegalStateException.class, () -> OrchestratorDiagnosticsContext.withoutDiagnostics(() -> {
                throw new IllegalStateException("failed");
            }));
            assertTrue(OrchestratorDiagnosticsContext.isDiagnosticsDisabled());
            return null;
        });

        assertFalse(OrchestratorDiagnosticsContext.isDiagnosticsDisabled());
    }

    @Test
    void scopeIsNotPropagatedToOtherThreads() throws Exception {
        boolean disabledInOtherThread = OrchestratorDiagnosticsContext.withoutDiagnostics(
                () -> CompletableFuture.supplyAsync(OrchestratorDiagnosticsContext::isDiagnosticsDisabled).get());

        assertFalse(disabledInOtherThread);
    }
}
