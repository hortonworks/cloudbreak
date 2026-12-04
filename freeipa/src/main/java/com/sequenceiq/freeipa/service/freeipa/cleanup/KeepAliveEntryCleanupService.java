package com.sequenceiq.freeipa.service.freeipa.cleanup;

import static com.sequenceiq.cloudbreak.util.TimeUtil.MILLISEC_MULTIPLIER;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.dyngr.Polling;
import com.dyngr.core.AttemptResults;
import com.dyngr.exception.PollerException;
import com.sequenceiq.cloudbreak.cloud.model.Image;
import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.cloudbreak.orchestrator.exception.CloudbreakOrchestratorException;
import com.sequenceiq.cloudbreak.orchestrator.host.HostOrchestrator;
import com.sequenceiq.cloudbreak.orchestrator.host.OrchestratorStateParams;
import com.sequenceiq.cloudbreak.orchestrator.host.OrchestratorStateRetryParams;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.common.model.OsType;
import com.sequenceiq.freeipa.entity.InstanceMetaData;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.service.GatewayConfigService;
import com.sequenceiq.freeipa.service.freeipa.PrimaryGatewayFirstThenSortByFqdnComparator;
import com.sequenceiq.freeipa.service.orchestrator.OrchestratorParamsProvider;
import com.sequenceiq.freeipa.service.stack.StackService;

/**
 * Deletes the replication keep-alive entries ({@code cn=repl keep alive <rid>,<suffix>}) of the FreeIPA servers leaving in a downscale, once
 * and from one surviving server, before {@code server_del} runs for them. The CleanAllRUV tasks that the topology plugin then starts on every
 * master find no entry left to delete, so only one keep-alive DEL CSN exists and the masters cannot replay concurrent deletes to each other
 * forever. Best effort: a failure is logged and never fails the downscale, which is then no worse off than without this step.
 * <p>
 * The downscale runs this while the departing servers are still up with their FreeIPA services stopped. Once their VMs are terminated, the
 * deleter's replication agreements to them hang on connecting until the TCP connect times out (about two minutes), and meanwhile the deleter
 * sends the delete to no other server either.
 */
@Service
public class KeepAliveEntryCleanupService {

    private static final Logger LOGGER = LoggerFactory.getLogger(KeepAliveEntryCleanupService.class);

    private static final String SALT_STATE = "freeipa/remove-keepalive-entries";

    private static final String SALT_STATE_SLS = "freeipa.remove-keepalive-entries";

    private static final int SLS_EXISTS_CONNECT_TIMEOUT_MS = 5_000;

    private static final int SLS_EXISTS_READ_TIMEOUT_MS = 15_000;

    private static final int POLL_INTERVAL_SEC = 5;

    /**
     * The script ends by its timeout plus one cut-short LDAP read (10s) plus the 5s kill grace; this covers that and the salt overhead. When
     * the poll budget runs out or a poll fails anyway, runSaltState waits until no delete can be sent any more.
     */
    private static final int SCRIPT_OVERHEAD_SEC = 30;

    /**
     * No rerun after a failed run (OrchestratorBootstrapRunner stops once the error count exceeds this): a rerun after the script's timeout
     * would only double the time the downscale waits for a best-effort step.
     */
    private static final int MAX_RETRY_ON_ERROR = 1;

    /** The script kills a delete cut short at its deadline 5s later ({@code timeout -k 5}). */
    private static final long DELETE_KILL_GRACE_SEC = 5;

    /** The minions compare the delete cutoff, set from this service's clock, with their own clocks. */
    private static final long CLOCK_SKEW_MARGIN_SEC = 15;

    private static final long WAIT_CHECK_INTERVAL_SEC = 1;

    @Value("${freeipa.replication.keepalive-cleanup.enabled}")
    private boolean enabled;

    @Value("${freeipa.replication.keepalive-cleanup.timeout-sec}")
    private long timeoutSec;

    @Value("${freeipa.replication.keepalive-cleanup.interval-sec}")
    private long intervalSec;

    @Inject
    private StackService stackService;

    @Inject
    private OrchestratorParamsProvider orchestratorParamsProvider;

    @Inject
    private HostOrchestrator hostOrchestrator;

    @Inject
    private GatewayConfigService gatewayConfigService;

    @Inject
    private Clock clock;

    /**
     * Decides what the cleanup does, or returns empty when it is skipped. Only reads the given stack, so the flow action can call it; never
     * throws. The plan is the payload of the flow's next transition and so stored in the flow log, which a restarted flow replays.
     */
    public Optional<KeepAliveCleanupPlan> planKeepAliveCleanup(Stack stack, Collection<String> removedHosts) {
        Set<String> hosts = removedHosts == null ? Set.of() : removedHosts.stream()
                .filter(StringUtils::isNotBlank)
                .collect(Collectors.toSet());
        if (!enabled) {
            LOGGER.info("Skipping the keep-alive entry cleanup of removed hosts {}: disabled by freeipa.replication.keepalive-cleanup.enabled", hosts);
        } else if (hosts.isEmpty()) {
            LOGGER.info("Skipping the keep-alive entry cleanup: no host is removed");
        } else {
            try {
                return planKeepAliveCleanupOfHosts(stack, hosts);
            } catch (Exception e) {
                LOGGER.warn("Planning the keep-alive entry cleanup of removed hosts {} failed, skipping it. Continuing with the downscale.", hosts, e);
            }
        }
        return Optional.empty();
    }

    /**
     * Runs the cleanup that {@link #planKeepAliveCleanup} planned. Never throws. A restarted flow calls this again with the same plan, so the
     * same deleter deletes (a second delete of an entry already deleted there returns "No such object" and adds no CSN) and no delete is
     * started after the same cutoff. Once the cutoff has passed, e.g. when the flow was restarted late, nothing is run. Unless the run
     * succeeded or the salt state is not present (so no job can have been started), this returns only once no delete can be sent any more: a
     * job started before a restart, or a run that failed or whose outcome is unknown (e.g. a lost poll), may still be deleting, and the
     * downscale goes on to {@code server_del}, after which a delete is the race this step prevents. The salt state probe runs here rather than
     * when planning, so the planning makes no outgoing call; its time (normally under a second) comes out of the delete window.
     */
    public void removeKeepAliveEntries(Long stackId, KeepAliveCleanupPlan plan) {
        if (plan == null) {
            LOGGER.info("Skipping the keep-alive entry cleanup: it was not planned");
        } else if (!enabled) {
            LOGGER.info("Skipping the keep-alive entry cleanup planned in {}: disabled by freeipa.replication.keepalive-cleanup.enabled", plan);
            waitUntilNoDeleteCanBeSent(plan.getDeleteCutoffEpochMillis());
        } else if (clock.getCurrentTimeMillis() >= plan.getDeleteCutoffEpochMillis()) {
            LOGGER.warn("Skipping the keep-alive entry cleanup planned in {}: its delete cutoff has passed (e.g. the flow was restarted late)",
                    plan);
            waitUntilNoDeleteCanBeSent(plan.getDeleteCutoffEpochMillis());
        } else {
            try {
                Stack stack = stackService.getByIdWithListsInTransaction(stackId);
                GatewayConfig saltGatewayConfig = gatewayConfigService.getPrimaryGatewayConfigForSalt(stack);
                if (saltStateMissing(saltGatewayConfig)) {
                    LOGGER.info("Skipping the keep-alive entry cleanup of removed hosts {}: salt state '{}' is not present on this cluster "
                            + "(it predates the feature)", plan.getRemovedHosts(), SALT_STATE_SLS);
                } else {
                    LOGGER.info("Removing the keep-alive entries of removed hosts {}: {} deletes them, surviving servers {} wait for the delete",
                            plan.getRemovedHosts(), plan.getDeleter(), plan.getTargets());
                    runSaltState(stack, saltGatewayConfig, plan);
                    LOGGER.info("Removed the keep-alive entries of removed hosts {}", plan.getRemovedHosts());
                }
            } catch (Exception e) {
                LOGGER.warn("Removing the keep-alive entries of removed hosts {} failed. Continuing with the downscale. Script output "
                        + "(see also /var/log/freeipa_keepalive_cleanup.log on the surviving servers): {}", plan.getRemovedHosts(), nodeErrors(e), e);
                waitUntilNoDeleteCanBeSent(plan.getDeleteCutoffEpochMillis());
            }
        }
    }

    private Optional<KeepAliveCleanupPlan> planKeepAliveCleanupOfHosts(Stack stack, Set<String> removedHosts) {
        Set<String> removedHostsLowerCase = removedHosts.stream().map(host -> host.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        List<InstanceMetaData> survivors = stack.getNotDeletedInstanceMetaDataSet().stream()
                .filter(instance -> StringUtils.isNotBlank(instance.getDiscoveryFQDN()))
                .filter(instance -> !removedHostsLowerCase.contains(instance.getDiscoveryFQDN().toLowerCase(Locale.ROOT)))
                .toList();
        Optional<String> deleter = selectDeleter(survivors);
        List<String> el7Survivors = survivors.stream().filter(this::runsOnEl7).map(InstanceMetaData::getDiscoveryFQDN).toList();
        if (deleter.isEmpty()) {
            LOGGER.warn("Skipping the keep-alive entry cleanup of removed hosts {}: no surviving server is available to delete them. "
                    + "Surviving servers: {}", removedHosts, survivors.stream().map(InstanceMetaData::getDiscoveryFQDN).toList());
        } else if (!el7Survivors.isEmpty()) {
            LOGGER.info("Skipping the keep-alive entry cleanup of removed hosts {}: surviving servers {} run CentOS 7 / RHEL 7, where the "
                    + "cleanup is not supported", removedHosts, el7Survivors);
        } else {
            Set<String> targets = survivors.stream().map(InstanceMetaData::getDiscoveryFQDN).collect(Collectors.toSet());
            KeepAliveCleanupPlan plan = new KeepAliveCleanupPlan(removedHosts, deleter.get(), targets,
                    clock.getCurrentTimeMillis() + timeoutSec * MILLISEC_MULTIPLIER);
            LOGGER.info("Planned the keep-alive entry cleanup: {}", plan);
            return Optional.of(plan);
        }
        return Optional.empty();
    }

    /** The script starts no delete after the plan's cutoff, which was set from this clock, so a minion that starts the job late cannot move it. */
    private void runSaltState(Stack stack, GatewayConfig saltGatewayConfig, KeepAliveCleanupPlan plan) throws CloudbreakOrchestratorException {
        OrchestratorStateParams stateParams = orchestratorParamsProvider.createStateParamsForTargets(stack, plan.getTargets(), SALT_STATE);
        stateParams.setPrimaryGatewayConfig(saltGatewayConfig);
        stateParams.setStateParams(buildPillar(plan));
        stateParams.setStateRetryParams(buildRetryParams());
        hostOrchestrator.runOrchestratorState(stateParams);
    }

    private void waitUntilNoDeleteCanBeSent(long deleteCutoffMillis) {
        long waitUntilMillis = deleteCutoffMillis + (DELETE_KILL_GRACE_SEC + CLOCK_SKEW_MARGIN_SEC) * MILLISEC_MULTIPLIER;
        long remainingMillis = waitUntilMillis - clock.getCurrentTimeMillis();
        if (remainingMillis > 0) {
            LOGGER.info("The keep-alive cleanup job may still be running; waiting {}ms until it can send no delete before continuing",
                    remainingMillis);
            try {
                Polling.waitPeriodly(WAIT_CHECK_INTERVAL_SEC, TimeUnit.SECONDS)
                        .run(() -> clock.getCurrentTimeMillis() >= waitUntilMillis ? AttemptResults.justFinish() : AttemptResults.justContinue());
            } catch (PollerException e) {
                LOGGER.warn("Stopped waiting for the keep-alive cleanup job to stop deleting before the end of the wait", e);
            }
        }
    }

    /**
     * CentOS 7 and RHEL 7 images both have os type {@code redhat7}. An instance without an image or an os type counts as EL7, as old CentOS 7
     * images have no os type.
     */
    private boolean runsOnEl7(InstanceMetaData instance) {
        Image image = instance.getImage() == null ? null : instance.getImage().getUnchecked(Image.class);
        return image == null || OsType.getByOsTypeStringWithCentos7Fallback(image.getOsType()) == OsType.CENTOS7;
    }

    private Optional<String> selectDeleter(List<InstanceMetaData> survivors) {
        return survivors.stream()
                .filter(InstanceMetaData::isAvailable)
                .min(new PrimaryGatewayFirstThenSortByFqdnComparator())
                .map(InstanceMetaData::getDiscoveryFQDN);
    }

    private boolean saltStateMissing(GatewayConfig primaryGatewayConfig) {
        try {
            return !hostOrchestrator.doesPhaseSlsExistWithTimeouts(primaryGatewayConfig, SALT_STATE_SLS, SLS_EXISTS_CONNECT_TIMEOUT_MS,
                    SLS_EXISTS_READ_TIMEOUT_MS);
        } catch (CloudbreakOrchestratorException e) {
            LOGGER.warn("Could not determine whether salt state '{}' is present on {}, running it anyway: {}", SALT_STATE_SLS,
                    primaryGatewayConfig.getHostname(), e.getMessage());
            return false;
        }
    }

    private Map<String, Object> buildPillar(KeepAliveCleanupPlan plan) {
        return Map.of("freeipa", Map.of("keepalive_cleanup", Map.<String, Object>of(
                "removed_hosts", String.join(",", plan.getRemovedHosts().stream().sorted().toList()),
                "deleter", plan.getDeleter(),
                "delete_cutoff_epoch", plan.getDeleteCutoffEpochMillis() / MILLISEC_MULTIPLIER,
                "timeout_sec", timeoutSec,
                "interval_sec", intervalSec)));
    }

    private OrchestratorStateRetryParams buildRetryParams() {
        OrchestratorStateRetryParams retryParams = new OrchestratorStateRetryParams();
        retryParams.setSleepTime(POLL_INTERVAL_SEC * MILLISEC_MULTIPLIER);
        retryParams.setMaxRetry((int) ((timeoutSec + SCRIPT_OVERHEAD_SEC) / POLL_INTERVAL_SEC));
        retryParams.setMaxRetryOnError(MAX_RETRY_ON_ERROR);
        return retryParams;
    }

    private String nodeErrors(Exception e) {
        return ExceptionUtils.getThrowableList(e).stream()
                .filter(CloudbreakOrchestratorException.class::isInstance)
                .map(t -> ((CloudbreakOrchestratorException) t).getNodesWithErrors())
                .filter(Objects::nonNull)
                .filter(nodesWithErrors -> !nodesWithErrors.isEmpty())
                .map(Object::toString)
                .findFirst()
                .orElse("n/a");
    }
}
