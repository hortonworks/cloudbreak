package com.sequenceiq.cloudbreak.orchestrator.salt;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.inject.Inject;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Pointcut;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.common.collect.ArrayListMultimap;
import com.google.common.collect.Multimap;
import com.sequenceiq.cloudbreak.common.orchestration.Node;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorFailedException;
import com.sequenceiq.cloudbreak.orchestrator.exception.OrchestratorDiagnosticsReportException;
import com.sequenceiq.cloudbreak.orchestrator.host.OrchestratorDiagnosticsContext;
import com.sequenceiq.cloudbreak.orchestrator.host.OrchestratorGrainRunnerParams;
import com.sequenceiq.cloudbreak.orchestrator.host.OrchestratorRunParams;
import com.sequenceiq.cloudbreak.orchestrator.host.OrchestratorStateParams;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.orchestrator.model.OrchestratorDiagnosticsResult;

/**
 * Diagnoses the failure of the flow-critical salt operations, the public {@link SaltOrchestrator} and {@link SaltTelemetryOrchestrator} methods
 * annotated with {@link SaltDiagnostics}, exactly once, at the outermost annotated call. Methods without the annotation are never diagnosed. The aspect has
 * the highest precedence, so it wraps the Spring Retry advice (order {@code LOWEST_PRECEDENCE - 1}) and runs only after the retries are used up.
 * <p>
 * The inputs of the diagnosis are found in the arguments of the call: the gateways ({@link GatewayConfig} arguments, collections of them, the primary
 * gateway of the state and grain runner params and the gateways of the run params), and the nodes (every collection of {@link Node}, the nodes of the
 * grain runner and run params). The operations with {@link OrchestratorStateParams} are diagnosed by host names, unless the params disable the
 * diagnostics, and so are the ones with a {@link DiagnosticsTargets} parameter. The diagnostics are also skipped, for both failures and results, on
 * a thread inside an {@link OrchestratorDiagnosticsContext#withoutDiagnostics} scope. The collection of the results, the gateway failover and the target
 * mapping are the job of the {@link SaltDiagnosticsService}.
 * <p>
 * When there are results, they are attached to the original failure as a suppressed {@link OrchestratorDiagnosticsReportException}, and the very same
 * exception instance is rethrown, whatever its type is. Without results, the failure is rethrown untouched. An exception created with suppression
 * disabled ignores {@link Throwable#addSuppressed}, in which case the results are only logged by the {@link SaltDiagnosticsService}. The diagnosis
 * never throws.
 * <p>
 * The methods annotated with {@link SaltDiagnostics#checkResultForUnresponsiveMinions()} are also inspected when they return normally: salt does not fail
 * a command when a minion does not answer, the per-host output of that minion is the {@link SaltOrchestrator#UNRESPONSIVE_MINION_MSG} answer
 * instead. For the outermost call, the hosts with such an answer are diagnosed with the same inputs as a failure (the hosts are the failed nodes of a
 * synthetic failure, that is never thrown), only the diagnostics are collected and logged by the {@link SaltDiagnosticsService}. When the call has no
 * known node argument, the hosts, which are the salt minion ids, are diagnosed by host names. The result is always returned unchanged, and the check
 * never throws.
 */
@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SaltOrchestratorDiagnosticsAspect {

    private static final Logger LOGGER = LoggerFactory.getLogger(SaltOrchestratorDiagnosticsAspect.class);

    private static final ThreadLocal<Integer> CALL_DEPTH = ThreadLocal.withInitial(() -> 0);

    @Inject
    private SaltDiagnosticsService saltDiagnosticsService;

    @Pointcut("execution(public * com.sequenceiq.cloudbreak.orchestrator.salt.SaltOrchestrator.*(..)) "
            + "|| execution(public * com.sequenceiq.cloudbreak.orchestrator.salt.SaltTelemetryOrchestrator.*(..))")
    public void saltOrchestratorMethods() {
    }

    @Pointcut("@annotation(com.sequenceiq.cloudbreak.orchestrator.salt.SaltDiagnostics)")
    public void saltDiagnosticsAnnotatedMethods() {
    }

    @Around("saltOrchestratorMethods() && saltDiagnosticsAnnotatedMethods()")
    public Object diagnoseOnFailure(ProceedingJoinPoint joinPoint) throws Throwable {
        if (OrchestratorDiagnosticsContext.isDiagnosticsDisabled()) {
            LOGGER.debug("The diagnostics are disabled on this thread for salt operation {}, skipping", operationName(joinPoint));
            return joinPoint.proceed();
        }
        int depth = CALL_DEPTH.get();
        CALL_DEPTH.set(depth + 1);
        try {
            Object result = joinPoint.proceed();
            if (depth == 0) {
                diagnoseUnresponsiveMinions(joinPoint, result);
            }
            return result;
        } catch (Exception e) {
            if (depth == 0) {
                diagnose(joinPoint, e);
            }
            throw e;
        } finally {
            if (depth == 0) {
                CALL_DEPTH.remove();
            } else {
                CALL_DEPTH.set(depth);
            }
        }
    }

    /**
     * Attaches the diagnostics report to the failure as a suppressed exception, when there are results. Never throws.
     */
    private void diagnose(ProceedingJoinPoint joinPoint, Exception thrown) {
        try {
            List<OrchestratorDiagnosticsResult> results = collectResults(operationName(joinPoint), mostSpecificMethod(joinPoint),
                    argumentsOf(joinPoint), thrown, false);
            if (!results.isEmpty()) {
                thrown.addSuppressed(new OrchestratorDiagnosticsReportException(results));
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to diagnose the failed salt operation", e);
        }
    }

    /**
     * Collects and logs the diagnostics of the hosts that did not answer, when the method asks for it. The result is not touched. Never throws.
     */
    private void diagnoseUnresponsiveMinions(ProceedingJoinPoint joinPoint, Object result) {
        try {
            if (result instanceof Map<?, ?> hostOutputs) {
                Method method = mostSpecificMethod(joinPoint);
                SaltDiagnostics saltDiagnostics = method.getAnnotation(SaltDiagnostics.class);
                Set<String> unresponsiveMinions = saltDiagnostics != null && saltDiagnostics.checkResultForUnresponsiveMinions()
                        ? findUnresponsiveMinions(hostOutputs)
                        : Set.of();
                if (!unresponsiveMinions.isEmpty()) {
                    String operation = operationName(joinPoint);
                    LOGGER.warn("Salt operation {} returned without an answer from minions {}, collecting diagnostics", operation, unresponsiveMinions);
                    collectResults(operation, method, argumentsOf(joinPoint), unresponsiveMinionsFailure(unresponsiveMinions), true);
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to diagnose the unresponsive minions of the salt operation", e);
        }
    }

    private Set<String> findUnresponsiveMinions(Map<?, ?> hostOutputs) {
        Set<String> hosts = new LinkedHashSet<>();
        hostOutputs.forEach((host, output) -> {
            if (host != null && isUnresponsiveMinionOutput(output)) {
                hosts.add(host.toString());
            }
        });
        return hosts;
    }

    private boolean isUnresponsiveMinionOutput(Object output) {
        String text = null;
        if (output instanceof String string) {
            text = string;
        } else if (output instanceof JsonNode jsonNode && jsonNode.isTextual()) {
            text = jsonNode.asText();
        }
        return text != null && text.contains(SaltOrchestrator.UNRESPONSIVE_MINION_MSG);
    }

    /**
     * The input of the diagnosis only, it is never thrown.
     */
    private Exception unresponsiveMinionsFailure(Set<String> unresponsiveMinions) {
        Multimap<String, String> nodesWithErrors = ArrayListMultimap.create();
        unresponsiveMinions.forEach(host -> nodesWithErrors.put(host, SaltOrchestrator.UNRESPONSIVE_MINION_MSG));
        return new CloudbreakOrchestratorFailedException("Minions did not return: " + unresponsiveMinions, nodesWithErrors);
    }

    private Method mostSpecificMethod(ProceedingJoinPoint joinPoint) {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        Class<?> targetClass = joinPoint.getTarget() != null ? AopUtils.getTargetClass(joinPoint.getTarget()) : signature.getDeclaringType();
        return AopUtils.getMostSpecificMethod(signature.getMethod(), targetClass);
    }

    private String operationName(ProceedingJoinPoint joinPoint) {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        return signature.getDeclaringType().getSimpleName() + "." + signature.getName();
    }

    private Object[] argumentsOf(ProceedingJoinPoint joinPoint) {
        Object[] args = joinPoint.getArgs();
        return args == null ? new Object[0] : args;
    }

    /**
     * @param hostnamesWithoutNodes diagnose by host names, when there is no known node among the arguments to map the failed nodes to IPs
     */
    private List<OrchestratorDiagnosticsResult> collectResults(String operation, Method method, Object[] arguments, Exception thrown,
            boolean hostnamesWithoutNodes) {
        List<GatewayConfig> gateways = findGateways(arguments);
        for (Object argument : arguments) {
            if (argument instanceof OrchestratorStateParams stateParams) {
                if (stateParams.isDiagnosticsDisabled()) {
                    LOGGER.debug("The diagnostics are disabled for the state params of salt operation {}, skipping", operation);
                    return List.of();
                }
                return saltDiagnosticsService.diagnoseByHostnames(operation, gateways, thrown);
            }
        }
        if (hasDiagnosticsTargetsParameter(method)) {
            return saltDiagnosticsService.diagnoseByHostnames(operation, gateways, thrown);
        }
        List<Node> nodes = findNodes(arguments);
        if (hostnamesWithoutNodes && nodes.isEmpty()) {
            return saltDiagnosticsService.diagnoseByHostnames(operation, gateways, thrown);
        }
        return saltDiagnosticsService.diagnose(operation, gateways, nodes, thrown);
    }

    private List<GatewayConfig> findGateways(Object[] arguments) {
        List<GatewayConfig> gateways = new ArrayList<>();
        for (Object argument : arguments) {
            if (argument instanceof GatewayConfig gatewayConfig) {
                gateways.add(gatewayConfig);
            } else if (argument instanceof Collection<?> collection) {
                gateways.addAll(elementsOfType(collection, GatewayConfig.class));
            } else if (argument instanceof OrchestratorStateParams stateParams) {
                addIfPresent(gateways, stateParams.getPrimaryGatewayConfig());
            } else if (argument instanceof OrchestratorGrainRunnerParams grainRunnerParams) {
                addIfPresent(gateways, grainRunnerParams.getPrimaryGatewayConfig());
            } else if (argument instanceof OrchestratorRunParams runParams && runParams.gatewayConfigs() != null) {
                gateways.addAll(elementsOfType(runParams.gatewayConfigs(), GatewayConfig.class));
            }
        }
        return gateways;
    }

    private void addIfPresent(List<GatewayConfig> gateways, GatewayConfig gatewayConfig) {
        if (gatewayConfig != null) {
            gateways.add(gatewayConfig);
        }
    }

    private List<Node> findNodes(Object[] arguments) {
        List<Node> nodes = new ArrayList<>();
        for (Object argument : arguments) {
            if (argument instanceof Collection<?> collection) {
                nodes.addAll(elementsOfType(collection, Node.class));
            } else if (argument instanceof OrchestratorGrainRunnerParams grainRunnerParams && grainRunnerParams.getAllNodes() != null) {
                nodes.addAll(elementsOfType(grainRunnerParams.getAllNodes(), Node.class));
            } else if (argument instanceof OrchestratorRunParams runParams && runParams.nodes() != null) {
                nodes.addAll(elementsOfType(runParams.nodes(), Node.class));
            }
        }
        return nodes;
    }

    private boolean hasDiagnosticsTargetsParameter(Method method) {
        for (Annotation[] annotations : method.getParameterAnnotations()) {
            for (Annotation annotation : annotations) {
                if (annotation instanceof DiagnosticsTargets) {
                    return true;
                }
            }
        }
        return false;
    }

    private <T> List<T> elementsOfType(Collection<?> collection, Class<T> type) {
        List<T> result = new ArrayList<>();
        for (Object element : collection) {
            if (type.isInstance(element)) {
                result.add(type.cast(element));
            }
        }
        return result;
    }
}
