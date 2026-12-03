package com.sequenceiq.cloudbreak.conclusion.step;

import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_FAILED_ROLES_FOUND;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_FAILED_ROLES_FOUND_DETAILS;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_FAILED_ROLES_MORE;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_FAILED_ROLE_ENTRY;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_FAILED_ROLE_ENTRY_NO_HOST;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_FAILED_ROLE_ENTRY_NO_HOST_WITH_STDERR;
import static com.sequenceiq.cloudbreak.conclusion.step.ConclusionMessage.CM_FAILED_ROLE_ENTRY_WITH_STDERR;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.cluster.api.ClusterApi;
import com.sequenceiq.cloudbreak.cluster.api.ClusterHealthService;
import com.sequenceiq.cloudbreak.cluster.model.FailedClusterRole;
import com.sequenceiq.cloudbreak.cluster.util.RoleStderrSuffix;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.message.CloudbreakMessagesService;
import com.sequenceiq.cloudbreak.service.cluster.ClusterApiConnectors;
import com.sequenceiq.cloudbreak.service.stack.StackService;

/**
 * Conclusion step reached on the Salt-success branch of the DEFAULT tree. It asks Cloudera Manager for the roles that
 * are in a failed (BAD health) state and, if there are any, surfaces a short, bounded conclusion naming the first few
 * roles (with a redacted stderr extract where available). The full list is kept in the (log only) details.
 * <p>
 * The conclusion string is intentionally capped: it is persisted on the user-facing event, so at most
 * {@code cb.cm.role.stderr.fetch.max.roles} roles are listed, then {@code and N more}, and the whole string is
 * abbreviated to {@value #MAX_CONCLUSION_LENGTH} characters. Querying CM is best effort for the purposes of this step:
 * any failure is
 * logged and reported as success so the tree continues to the network checker rather than producing a misleading
 * conclusion.
 * <p>
 * The user-facing conclusion is gated by {@code cb.cm.role.stderr.ui.enabled} (off by default): while it is off the
 * failed roles and their stderr are logged only and the step reports success, so the user sees the same conclusions as
 * without this step.
 */
@Component
public class CmRoleFailureConclusionStep extends ConclusionStep {

    private static final Logger LOGGER = LoggerFactory.getLogger(CmRoleFailureConclusionStep.class);

    private static final int MAX_CONCLUSION_LENGTH = 2000;

    private static final String ROLE_SEPARATOR = "; ";

    @Inject
    private StackService stackService;

    @Inject
    private ClusterApiConnectors clusterApiConnectors;

    @Inject
    private CloudbreakMessagesService cloudbreakMessagesService;

    @Value("${cb.cm.role.stderr.fetch.enabled:true}")
    private boolean stderrFetchEnabled;

    @Value("${cb.cm.role.stderr.ui.enabled:false}")
    private boolean stderrUiEnabled;

    // Upper bound on how many failed roles are named in the (persisted) conclusion before collapsing to "and N more".
    @Value("${cb.cm.role.stderr.fetch.max.roles:3}")
    private int maxListedRoles;

    @Override
    public Conclusion check(Long resourceId) {
        if (!stderrFetchEnabled) {
            LOGGER.debug("Cloudera Manager failed-role conclusion is disabled (cb.cm.role.stderr.fetch.enabled=false), skipping it");
            return succeeded();
        }
        Stack stack = stackService.getById(resourceId);
        try {
            ClusterApi connector = clusterApiConnectors.getConnector(stack);
            // clusterHealthService() is a prototype bean whose creation logs into CM, so obtain it once and reuse it.
            ClusterHealthService clusterHealthService = connector.clusterHealthService();
            List<FailedClusterRole> failedRoles = clusterHealthService.getFailedRoles();
            if (CollectionUtils.isEmpty(failedRoles)) {
                return succeeded();
            }
            return buildFailedConclusion(stack, clusterHealthService, failedRoles);
        } catch (Exception e) {
            LOGGER.warn("Checking failed Cloudera Manager roles did not succeed, continuing with the next conclusion step, error: {}",
                    e.getMessage());
            return succeeded();
        }
    }

    private Conclusion buildFailedConclusion(Stack stack, ClusterHealthService clusterHealthService, List<FailedClusterRole> failedRoles) {
        List<FailedClusterRole> listedRoles = failedRoles.stream().limit(maxListedRoles).toList();
        Map<String, String> stderrExtracts = fetchStderrExtracts(stack, clusterHealthService, listedRoles);

        StringBuilder rolesText = new StringBuilder();
        for (FailedClusterRole role : listedRoles) {
            if (rolesText.length() > 0) {
                rolesText.append(ROLE_SEPARATOR);
            }
            rolesText.append(formatRole(role, stderrExtracts.get(role.serviceName() + "/" + role.roleName())));
        }
        int remaining = failedRoles.size() - listedRoles.size();
        if (remaining > 0) {
            rolesText.append(ROLE_SEPARATOR).append(cloudbreakMessagesService.getMessageWithArgs(CM_FAILED_ROLES_MORE, remaining));
        }

        // The CM_FAILED_ROLES_FOUND template already ends the sentence with ". Please check ...", so strip a trailing
        // period from the roles summary (a role reason often ends in one) to avoid rendering a double period.
        String rolesSummary = StringUtils.removeEnd(rolesText.toString().strip(), ".");
        String conclusion = StringUtils.abbreviate(cloudbreakMessagesService.getMessageWithArgs(CM_FAILED_ROLES_FOUND, rolesSummary),
                MAX_CONCLUSION_LENGTH);
        String details = cloudbreakMessagesService.getMessageWithArgs(CM_FAILED_ROLES_FOUND_DETAILS, formatAllRoles(failedRoles));
        LOGGER.warn(details);
        if (!stderrUiEnabled) {
            LOGGER.info("Cloudera Manager failed-role conclusion is not shown to the user (cb.cm.role.stderr.ui.enabled=false), "
                    + "continuing with the next conclusion step. Conclusion: {}", conclusion);
            return succeeded();
        }
        return failed(conclusion, details);
    }

    private Map<String, String> fetchStderrExtracts(Stack stack, ClusterHealthService clusterHealthService, List<FailedClusterRole> listedRoles) {
        String statusReason = StringUtils.defaultString(stack.getStatusReason());
        // A role whose stderr is already in the status reason is still listed in the conclusion, but without a stderr
        // extract: skipping the fetch here means formatRole gets a null extract for it, so the same stderr is not
        // repeated to the user.
        List<FailedClusterRole> rolesToFetch = listedRoles.stream()
                .filter(role -> !statusReasonAlreadyContainsRole(statusReason, role))
                .toList();
        if (rolesToFetch.isEmpty()) {
            return Map.of();
        }
        try {
            return clusterHealthService.getRoleStderrExtracts(rolesToFetch);
        } catch (Exception e) {
            LOGGER.warn("Fetching Cloudera Manager role stderr extracts did not succeed, reporting roles without extracts, error: {}", e.getMessage());
            return Map.of();
        }
    }

    private boolean statusReasonAlreadyContainsRole(String statusReason, FailedClusterRole role) {
        // RoleStderrSuffix.MARKER matches both the current and the legacy suffix formats already persisted on status
        // reasons; the service/role check below is applied to the text after it.
        int markerIndex = statusReason.indexOf(RoleStderrSuffix.MARKER);
        if (markerIndex < 0) {
            return false;
        }
        return statusReason.substring(markerIndex).contains(role.serviceName() + "/" + role.roleName());
    }

    private String formatAllRoles(List<FailedClusterRole> failedRoles) {
        return failedRoles.stream()
                .map(role -> formatRole(role, null))
                .collect(Collectors.joining(ROLE_SEPARATOR));
    }

    private String formatRole(FailedClusterRole role, String stderrExtract) {
        String reason = StringUtils.defaultString(role.reason());
        boolean hasHost = StringUtils.isNotBlank(role.hostName());
        boolean hasStderr = StringUtils.isNotBlank(stderrExtract);
        if (hasHost) {
            return hasStderr
                    ? cloudbreakMessagesService.getMessageWithArgs(CM_FAILED_ROLE_ENTRY_WITH_STDERR,
                            role.serviceName(), role.roleName(), role.hostName(), reason, stderrExtract)
                    : cloudbreakMessagesService.getMessageWithArgs(CM_FAILED_ROLE_ENTRY,
                            role.serviceName(), role.roleName(), role.hostName(), reason);
        }
        return hasStderr
                ? cloudbreakMessagesService.getMessageWithArgs(CM_FAILED_ROLE_ENTRY_NO_HOST_WITH_STDERR,
                        role.serviceName(), role.roleName(), reason, stderrExtract)
                : cloudbreakMessagesService.getMessageWithArgs(CM_FAILED_ROLE_ENTRY_NO_HOST,
                        role.serviceName(), role.roleName(), reason);
    }
}
