package com.sequenceiq.cloudbreak.orchestrator.salt;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a public {@link SaltOrchestrator} or {@link SaltTelemetryOrchestrator} method as a flow-critical salt operation: when it fails, the failure is
 * followed by a salt-bootstrap diagnostics call, see {@link SaltOrchestratorDiagnosticsAspect}, and the report is added to the exception thrown to the
 * caller as a suppressed exception. Methods without it are never diagnosed.
 * <p>
 * Use it only for the steps of provisioning, upscale, downscale, termination, repair, upgrade, recipe, telemetry-install, database backup and restore
 * (disaster recovery), secret rotation, cloud storage validation, SELinux enablement or Cloudera Manager restart flows that bootstrap minions, run salt
 * states, execute recipes or distribute pillars and files, and whose failure fails the flow. It is also used for running ad-hoc shell commands and
 * file edits on the hosts ({@code runCommandOnAllHosts}, {@code runCommandOnHosts}, {@code runShellCommandOnNodes},
 * {@code replacePatternInFileOnAllHosts}); these are also called from sync jobs and API request threads, where the extra diagnostics latency on failure
 * is accepted. Do not use it for probes, status or read-only queries, for other methods called from periodic (Quartz, status checker or sync) jobs or
 * from API request threads, or for calls with custom, short connector timeouts: the diagnostics call adds the default connector timeouts and the
 * executor retries to the failure.
 * Calls nested under an annotated method are not diagnosed again. A single call can opt out with
 * {@link com.sequenceiq.cloudbreak.orchestrator.host.OrchestratorStateParams#setDiagnosticsDisabled(boolean)}, the calls of a thread scope with
 * {@link com.sequenceiq.cloudbreak.orchestrator.host.OrchestratorDiagnosticsContext#withoutDiagnostics}, for probes on a path where a failure was already
 * diagnosed.
 * <p>
 * Besides failures, the methods that return the per-host output of a salt command can be diagnosed when they return normally, see
 * {@link #checkResultForUnresponsiveMinions()}.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface SaltDiagnostics {

    /**
     * Set it on the methods that return the per-host output (a map of host name to output) of a salt command, which does not fail when a minion
     * does not answer, but contains salt's "Minion did not return" answer for that host. When set, a normal return of the outermost annotated call is
     * inspected and, if any host did not return, the diagnostics are collected and logged for those hosts. The result is returned unchanged and no
     * exception is thrown.
     */
    boolean checkResultForUnresponsiveMinions() default false;
}
