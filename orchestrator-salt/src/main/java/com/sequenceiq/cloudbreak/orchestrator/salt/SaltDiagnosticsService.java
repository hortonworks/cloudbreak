package com.sequenceiq.cloudbreak.orchestrator.salt;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.google.common.net.InetAddresses;
import com.sequenceiq.cloudbreak.common.orchestration.Node;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorCancelledException;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorException;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorFailedException;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.orchestrator.model.OrchestratorDiagnosticsResult;
import com.sequenceiq.cloudbreak.orchestrator.salt.client.SaltBootstrapDiagnosticsUnsupportedException;
import com.sequenceiq.cloudbreak.orchestrator.salt.client.SaltConnector;
import com.sequenceiq.cloudbreak.util.ThrowableUtil;

/**
 * Diagnoses the failure of the flow-critical salt operations through the salt-bootstrap diagnostics endpoint, and returns the results.
 * The {@link SaltOrchestratorDiagnosticsAspect} calls it for the {@link SaltOrchestrator} and {@link SaltTelemetryOrchestrator} methods annotated with
 * {@link SaltDiagnostics}, and only for the outermost annotated call, so a failure is diagnosed once. The failure is only read, never changed: the
 * caller attaches the returned results to it.
 * <p>
 * The diagnostics targets are the failed nodes reported by any {@link CloudbreakOrchestratorException} in the cause and suppressed chain
 * ({@code nodesWithErrors}), plus the private addresses of all the gateways, which are always diagnosed, as the salt-master side of the checks is needed
 * even when they did not fail. When the failure names no node, only the gateways are diagnosed, so the fan-out never widens to the cluster. The failed
 * keys are mapped to private IPs through the known nodes (by private IP, host name or FQDN) and the gateways (by host name), and the keys that cannot
 * be mapped are kept only when they are IP literals, so the salt-bootstrap never needs a DNS lookup, except for {@link #diagnoseByHostnames}, which
 * sends them as they are. Cancelled or interrupted operations are not diagnosed.
 * <p>
 * The diagnostics are collected through the first working gateway of the gateway candidates: the primary gateway first, then the others in the order
 * of the arguments, de-duplicated by address. A gateway fails over to the next one when its connector cannot be created or used, or when it returns
 * no real check (no results or only {@link SaltConnector#DIAGNOSTICS_ERROR_ID} errors). The failover stops after a connect error or a timeout, as the
 * other gateways would most likely time out as well and the failure would be delayed further. When no gateway works, a single
 * {@link SaltConnector#DIAGNOSTICS_ERROR_ID} error is returned, with the tried gateways as its nodes and the reason of each in its message. When a
 * gateway has no diagnostics endpoint ({@link SaltBootstrapDiagnosticsUnsupportedException}), its salt-bootstrap is too old: the other gateways are not
 * tried, as they run the same version, and nothing is reported. A new connector with explicit, short timeouts is created for every attempt, so the
 * connectors of the caller are never used or closed. The thread interrupt flag is checked before every gateway and it is never cleared.
 * <p>
 * The diagnosis never throws. When nothing was collected (cancelled or interrupted operation, no gateway or target, no diagnostics support or an
 * internal error), the returned list is empty.
 */
@Service
public class SaltDiagnosticsService {

    private static final Logger LOGGER = LoggerFactory.getLogger(SaltDiagnosticsService.class);

    // the salt-bootstrap probes its targets for 10 s and the distribute call has a 20 s timeout, so 30 s is enough to read a response
    private static final int CONNECT_TIMEOUT_MS = 10_000;

    private static final int READ_TIMEOUT_MS = 30_000;

    @Inject
    private SaltService saltService;

    /**
     * @param operation  the name of the failed operation, for logging
     * @param gateways   the gateway candidates, the primary one is tried first, then the others in the order of the argument
     * @param knownNodes the nodes of the operation, used to map the failed nodes to IPs
     * @param failure    the failure to diagnose, its failed nodes are the targets; it is not changed and never thrown by this method
     * @return the diagnostics results, empty when nothing was collected
     */
    public List<OrchestratorDiagnosticsResult> diagnose(String operation, List<GatewayConfig> gateways, Collection<Node> knownNodes, Exception failure) {
        return diagnose(operation, gateways, knownNodes, false, failure);
    }

    /**
     * Like {@link #diagnose(String, List, Collection, Exception)} for operations that know no nodes, only host names: the failed nodes that cannot be
     * mapped to an IP by the gateways are sent as host names, so the salt-bootstrap of the gateway resolves them. These operations run on clusters that
     * are up, where the FQDNs resolve; when they do not, that is likely the cause of the salt failure as well, and the diagnostics surface it as an
     * unreachable node.
     *
     * @param operation the name of the failed operation, for logging
     * @param gateways  the gateway candidates, the primary one is tried first, then the others in the order of the argument
     * @param failure   the failure to diagnose, its failed nodes are the targets; it is not changed and never thrown by this method
     * @return the diagnostics results, empty when nothing was collected
     */
    public List<OrchestratorDiagnosticsResult> diagnoseByHostnames(String operation, List<GatewayConfig> gateways, Exception failure) {
        return diagnose(operation, gateways, List.of(), true, failure);
    }

    private List<OrchestratorDiagnosticsResult> diagnose(String operation, List<GatewayConfig> gateways, Collection<Node> knownNodes,
            boolean keepHostnames, Exception failure) {
        try {
            List<Throwable> throwables = ThrowableUtil.collectThrowables(failure);
            if (throwables.stream().anyMatch(t -> t instanceof CloudbreakOrchestratorCancelledException || t instanceof InterruptedException)) {
                LOGGER.debug("Salt operation {} was cancelled or interrupted, skipping diagnostics", operation);
                return List.of();
            }
            List<OrchestratorDiagnosticsResult> results = collectResults(operation, gateways, knownNodes, keepHostnames, throwables).orElse(List.of());
            if (!results.isEmpty()) {
                logResults(operation, results);
            }
            return results;
        } catch (Exception e) {
            LOGGER.warn("Failed to diagnose the failed salt operation", e);
            return List.of();
        }
    }

    /**
     * @return the results, or empty when there is nothing to report: no gateway or target, an interrupted thread, or no diagnostics support
     */
    private Optional<List<OrchestratorDiagnosticsResult>> collectResults(String operation, List<GatewayConfig> gatewayArguments,
            Collection<Node> knownNodes, boolean keepHostnames, List<Throwable> throwables) {
        List<GatewayConfig> gateways = gatewayCandidates(gatewayArguments);
        if (gateways.isEmpty()) {
            LOGGER.debug("Salt operation {} failed but no gateway found, skipping diagnostics", operation);
            return Optional.empty();
        }
        Set<String> targets = findTargets(throwables, gateways, knownNodes == null ? List.of() : List.copyOf(knownNodes), keepHostnames);
        if (targets.isEmpty()) {
            LOGGER.debug("Salt operation {} failed but no diagnostics target found, skipping diagnostics", operation);
            return Optional.empty();
        }
        Map<String, String> failures = new LinkedHashMap<>();
        GatewayConfig primary = gateways.getFirst();
        for (GatewayConfig gateway : gateways) {
            if (Thread.currentThread().isInterrupted()) {
                LOGGER.debug("The thread is interrupted during the diagnostics of salt operation {}, stopping", operation);
                return Optional.empty();
            }
            String address = gatewayAddress(gateway);
            try {
                List<OrchestratorDiagnosticsResult> results = collectThroughGateway(gateway, targets);
                if (!gateway.equals(primary)) {
                    LOGGER.info("Salt-bootstrap diagnostics were served by gateway {}, which is not the primary gateway", address);
                }
                return Optional.of(results);
            } catch (SaltBootstrapDiagnosticsUnsupportedException e) {
                LOGGER.debug("Salt-bootstrap on gateway {} does not support diagnostics, skipping", address);
                return Optional.empty();
            } catch (Exception e) {
                LOGGER.warn("Salt-bootstrap diagnostics through gateway {} failed", address, e);
                failures.put(address, "failed to collect diagnostics: " + reason(e));
                if (isConnectErrorOrTimeout(e)) {
                    LOGGER.warn("Salt-bootstrap diagnostics through gateway {} failed with a connect error or a timeout, "
                            + "the remaining gateways are skipped", address);
                    break;
                }
            }
        }
        return Optional.of(List.of(allGatewaysFailed(failures)));
    }

    /**
     * @return the results of the first real checks, never empty
     * @throws IllegalStateException when there is no real check: no results, or only {@link SaltConnector#DIAGNOSTICS_ERROR_ID} errors
     */
    private List<OrchestratorDiagnosticsResult> collectThroughGateway(GatewayConfig gateway, Set<String> targets) {
        try (SaltConnector saltConnector = saltService.createSaltConnector(gateway, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)) {
            List<OrchestratorDiagnosticsResult> results = saltConnector.collectDiagnosticsResults(targets);
            if (results == null || results.isEmpty()) {
                throw new IllegalStateException("salt-bootstrap returned no diagnostics results");
            } else if (results.stream().allMatch(result -> SaltConnector.DIAGNOSTICS_ERROR_ID.equals(result.id()))) {
                throw new IllegalStateException(errorMessages(results));
            }
            return results;
        }
    }

    private String reason(Exception e) {
        return e.getMessage() != null ? e.getMessage() : e.getClass().getName();
    }

    private boolean isConnectErrorOrTimeout(Exception e) {
        return ThrowableUtil.collectThrowables(e).stream()
                .anyMatch(t -> t instanceof ConnectException || t instanceof SocketTimeoutException || t instanceof HttpTimeoutException);
    }

    private String errorMessages(List<OrchestratorDiagnosticsResult> results) {
        return results.stream()
                .map(OrchestratorDiagnosticsResult::message)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.joining(", "));
    }

    /**
     * One error for all the failed gateways: their addresses are the nodes, and the message holds the reason of each gateway.
     */
    private OrchestratorDiagnosticsResult allGatewaysFailed(Map<String, String> failures) {
        String reasons = failures.entrySet().stream()
                .map(failure -> failure.getKey() + ": " + failure.getValue())
                .collect(Collectors.joining("; "));
        return new OrchestratorDiagnosticsResult(SaltConnector.DIAGNOSTICS_ERROR_ID, OrchestratorDiagnosticsResult.STATUS_ERROR,
                "salt-bootstrap diagnostics failed through every gateway: " + reasons, List.copyOf(failures.keySet()));
    }

    /**
     * @return the gateways with the primary gateway first and the others in the order of the argument, de-duplicated by address
     */
    private List<GatewayConfig> gatewayCandidates(List<GatewayConfig> gatewayArguments) {
        if (gatewayArguments == null) {
            return List.of();
        }
        Map<Object, GatewayConfig> candidates = new LinkedHashMap<>();
        for (GatewayConfig gatewayConfig : primaryFirst(gatewayArguments.stream().filter(Objects::nonNull).toList())) {
            candidates.putIfAbsent(gatewayKey(gatewayConfig), gatewayConfig);
        }
        return new ArrayList<>(candidates.values());
    }

    /**
     * The primary gateway is the one of {@link SaltService#getPrimaryGatewayConfig}; when it cannot be resolved (it throws when no gateway is
     * primary), the order of the argument is kept.
     */
    private List<GatewayConfig> primaryFirst(List<GatewayConfig> gatewayConfigs) {
        if (gatewayConfigs.isEmpty()) {
            return gatewayConfigs;
        }
        try {
            GatewayConfig primary = saltService.getPrimaryGatewayConfig(gatewayConfigs);
            if (primary == null) {
                return gatewayConfigs;
            }
            return Stream.concat(Stream.of(primary), gatewayConfigs.stream().filter(gateway -> !Objects.equals(gateway, primary))).toList();
        } catch (CloudbreakOrchestratorFailedException | RuntimeException e) {
            LOGGER.debug("Failed to resolve the primary gateway for diagnostics, keeping the order of the gateways", e);
            return gatewayConfigs;
        }
    }

    /**
     * @return the private address, else the public one, else the connection address of the gateway; the gateway itself when it has no address
     */
    private Object gatewayKey(GatewayConfig gatewayConfig) {
        return Stream.of(gatewayConfig.getPrivateAddress(), gatewayConfig.getPublicAddress(), gatewayConfig.getConnectionAddress())
                .filter(Objects::nonNull)
                .findFirst()
                .map(Object.class::cast)
                .orElse(gatewayConfig);
    }

    private String gatewayAddress(GatewayConfig gatewayConfig) {
        return Stream.of(gatewayConfig.getPrivateAddress(), gatewayConfig.getPublicAddress(), gatewayConfig.getConnectionAddress())
                .filter(Objects::nonNull)
                .findFirst()
                .orElse("unknown");
    }

    private Set<String> findTargets(List<Throwable> throwables, List<GatewayConfig> gateways, List<Node> nodes, boolean keepHostnames) {
        // when the failure names no node, only the gateways are diagnosed: the known nodes must not widen the fan-out to the whole cluster
        Set<String> targets = new LinkedHashSet<>(mapToTargets(failedNodeKeys(throwables), nodes, gateways, keepHostnames));
        Set<String> gatewayAddresses = gateways.stream().map(GatewayConfig::getPrivateAddress).filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        // the gateways are always diagnosed, as the salt-master side of the checks is needed even when they did not fail
        targets.removeAll(gatewayAddresses);
        targets.addAll(gatewayAddresses);
        return targets;
    }

    private Set<String> failedNodeKeys(List<Throwable> throwables) {
        Set<String> keys = new LinkedHashSet<>();
        for (Throwable throwable : throwables) {
            if (throwable instanceof CloudbreakOrchestratorException orchestratorException) {
                orchestratorException.getNodesWithErrors().keySet().stream()
                        .filter(key -> key != null && !key.isBlank())
                        .forEach(keys::add);
            }
        }
        return keys;
    }

    /**
     * Maps the keys to private IPs; the keys that cannot be mapped are kept as host names only when {@code keepHostnames} is set, otherwise dropped.
     */
    private Set<String> mapToTargets(Collection<String> keys, List<Node> nodes, List<GatewayConfig> gateways, boolean keepHostnames) {
        Set<String> targets = new LinkedHashSet<>();
        Set<String> unmapped = new LinkedHashSet<>();
        for (String key : keys) {
            if (key != null && !key.isBlank()) {
                toIp(key, nodes, gateways).ifPresentOrElse(targets::add, () -> unmapped.add(key));
            }
        }
        if (keepHostnames) {
            targets.addAll(unmapped);
        } else if (!unmapped.isEmpty()) {
            LOGGER.debug("Nodes without a known private IP are not diagnosed, salt-bootstrap would have to resolve them: {}", unmapped);
        }
        return targets;
    }

    /**
     * Maps a private IP, a host name or an FQDN ({@code hostname.domain}, case insensitive) of a known node, or a host name of a gateway, to a private
     * IP. Anything else is kept only when it is an IP literal, so the salt-bootstrap never has to resolve a name.
     */
    private Optional<String> toIp(String key, List<Node> nodes, List<GatewayConfig> gateways) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        return nodes.stream()
                .filter(node -> node.isIdentifiedBy(key) && node.getPrivateIp() != null)
                .map(Node::getPrivateIp)
                .findFirst()
                .or(() -> gateways.stream()
                        .filter(gateway -> gateway.isIdentifiedBy(key) && gateway.getPrivateAddress() != null)
                        .map(GatewayConfig::getPrivateAddress)
                        .findFirst())
                .or(() -> Optional.of(key).filter(InetAddresses::isInetAddress));
    }

    private void logResults(String operation, List<OrchestratorDiagnosticsResult> results) {
        List<OrchestratorDiagnosticsResult> problems = results.stream().filter(OrchestratorDiagnosticsResult::isProblem).toList();
        if (problems.isEmpty()) {
            LOGGER.info("Salt operation {} failed, diagnostics found no problems, number of results: {}", operation, results.size());
        } else {
            LOGGER.warn("Salt operation {} failed, diagnostics found problems: {}", operation, problems);
        }
    }
}
