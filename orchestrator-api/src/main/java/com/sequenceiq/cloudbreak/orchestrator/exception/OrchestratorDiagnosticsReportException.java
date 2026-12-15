package com.sequenceiq.cloudbreak.orchestrator.exception;

import java.util.List;
import java.util.stream.Collectors;

import com.sequenceiq.cloudbreak.orchestrator.model.OrchestratorDiagnosticsResult;

/**
 * The report of the diagnostics of a failed orchestrator operation. It is added to the original failure as a suppressed exception, so the report is
 * part of the stack trace stored in the flow failure event, while the type, the message and the cause of the failure stay the same. It has no stack
 * trace and is not suppressible. When the original failure was created with suppression disabled, {@link Throwable#addSuppressed} silently ignores
 * the report, which is then only logged.
 * <p>
 * It is never thrown. It deliberately does not extend {@link CloudbreakOrchestratorException}, so the code that scans the cause and suppressed
 * exception chain for orchestrator failures (for example the failed node lookup) does not treat it as one.
 */
public class OrchestratorDiagnosticsReportException extends RuntimeException {

    public OrchestratorDiagnosticsReportException(List<OrchestratorDiagnosticsResult> results) {
        super(message(results), null, false, false);
    }

    private static String message(List<OrchestratorDiagnosticsResult> results) {
        List<OrchestratorDiagnosticsResult> all = results == null ? List.of() : results;
        List<OrchestratorDiagnosticsResult> problems = all.stream().filter(OrchestratorDiagnosticsResult::isProblem).toList();
        if (problems.isEmpty()) {
            return "Diagnostics found no problems (" + all.size() + " checks)";
        }
        return problems.stream()
                .map(problem -> "\n  " + problem.id() + " [" + problem.status() + "] " + problem.message() + " nodes=" + problem.nodes())
                .collect(Collectors.joining("", "Diagnostics found problems:", ""));
    }
}
