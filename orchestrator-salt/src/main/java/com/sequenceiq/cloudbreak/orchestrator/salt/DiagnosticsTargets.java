package com.sequenceiq.cloudbreak.orchestrator.salt;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a parameter of a {@link SaltDiagnostics} method to tell that the targets of the operation are host names: when the operation fails, the
 * failed host names that cannot be mapped to an IP address are sent to the salt-bootstrap of the gateway unresolved, so it resolves them, see
 * {@link SaltDiagnosticsService#diagnoseByHostnames}. The values of the parameter are not used as diagnostics targets, only the failed nodes of the
 * failure and the gateways are.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.PARAMETER)
public @interface DiagnosticsTargets {
}
