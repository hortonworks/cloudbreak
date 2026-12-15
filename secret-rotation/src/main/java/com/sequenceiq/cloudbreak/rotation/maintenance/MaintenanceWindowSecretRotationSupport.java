package com.sequenceiq.cloudbreak.rotation.maintenance;

import static com.sequenceiq.cloudbreak.rotation.config.PeriodicRotationProperties.IGNORE_PREVALIDATE_ERRORS;
import static com.sequenceiq.cloudbreak.rotation.config.PeriodicRotationProperties.MAINTENANCE_WINDOW_PROPERTY_PREFIX;
import static com.sequenceiq.cloudbreak.rotation.config.PeriodicRotationProperties.MAINTENANCE_WINDOW_RUN_ATTEMPT;
import static com.sequenceiq.cloudbreak.rotation.config.PeriodicRotationProperties.MAINTENANCE_WINDOW_RUN_ID;
import static com.sequenceiq.cloudbreak.rotation.config.PeriodicRotationProperties.MAINTENANCE_WINDOW_TASK_ID;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.sequenceiq.cloudbreak.auth.crn.Crn;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;

/**
 * Shared {@code SECRET_ROTATION} maintenance task semantics for Cloudbreak, Data Lake, and FreeIPA submitters.
 * One secret type per task; {@code work_item_id} is the secret name.
 * <p>
 * Deliberately free of {@code maintenance-api} types: the dispatch contract ({@code execution_ref}, task kind)
 * belongs to each submitter's registrar, so this rotation-side helper stays independent of the maintenance service.
 */
public final class MaintenanceWindowSecretRotationSupport {

    public static final String TASK_TYPE = "SECRET_ROTATION";

    public static final String PAYLOAD_SECRET_NAMES = "secretNames";

    private static final Logger LOGGER = LoggerFactory.getLogger(MaintenanceWindowSecretRotationSupport.class);

    private MaintenanceWindowSecretRotationSupport() {
    }

    public static String workItemIdForSecretName(String secretName) {
        return requireSecretName(secretName, "secret name");
    }

    public static Map<String, Object> taskPayload(String secretName) {
        return Map.of(PAYLOAD_SECRET_NAMES, List.of(requireSecretName(secretName, "secret name")));
    }

    /** {@code work_item_id} is authoritative; payload {@code secretNames}, if present, must list that name only. */
    public static String resolveSecretName(String workItemId, Map<String, Object> taskPayload) {
        String secretName = requireSecretName(workItemId, "work_item_id");
        if (taskPayload == null || !taskPayload.containsKey(PAYLOAD_SECRET_NAMES)) {
            return secretName;
        }
        if (!singleSecretFromPayload(taskPayload).equals(secretName)) {
            throw new BadRequestException(
                    PAYLOAD_SECRET_NAMES + " in task_payload must contain only '" + secretName + "'");
        }
        return secretName;
    }

    /**
     * @param attempt the run's attempt from the dispatch request, reported back with the outcome; omitted when {@code null}
     */
    public static Map<String, String> maintenanceWindowAdditionalProperties(Long taskId, Long runId, Integer attempt) {
        Map<String, String> properties = new HashMap<>();
        properties.put(IGNORE_PREVALIDATE_ERRORS, "true");
        properties.put(MAINTENANCE_WINDOW_TASK_ID, String.valueOf(taskId));
        properties.put(MAINTENANCE_WINDOW_RUN_ID, String.valueOf(runId));
        if (attempt != null) {
            properties.put(MAINTENANCE_WINDOW_RUN_ATTEMPT, String.valueOf(attempt));
        }
        return Map.copyOf(properties);
    }

    /**
     * Returns the maintenance window run that triggered the rotation, or empty if a maintenance window did not trigger it.
     * The account is always taken from the rotated resource's CRN, never from the properties.
     *
     * @throws IllegalArgumentException if the run id is present but the task id is missing or an id is not a number
     * @throws com.sequenceiq.cloudbreak.auth.crn.CrnParseException if the run id is present but the resource CRN is invalid
     */
    public static Optional<MaintenanceWindowRunReference> maintenanceWindowRun(String resourceCrn, Map<String, String> additionalProperties) {
        if (additionalProperties == null || !additionalProperties.containsKey(MAINTENANCE_WINDOW_RUN_ID)) {
            return Optional.empty();
        }
        return Optional.of(new MaintenanceWindowRunReference(
                Crn.safeFromString(resourceCrn).getAccountId(),
                parseId(additionalProperties, MAINTENANCE_WINDOW_TASK_ID),
                parseId(additionalProperties, MAINTENANCE_WINDOW_RUN_ID),
                parseAttempt(additionalProperties)));
    }

    /**
     * Returns the properties without the {@code maintenance-window-*} keys. Use it on every rotation request that does not come
     * from a maintenance window execute handler, so a caller cannot make the rotation report the outcome of a run.
     */
    public static Map<String, String> withoutMaintenanceWindowProperties(Map<String, String> additionalProperties) {
        if (additionalProperties == null || additionalProperties.isEmpty()) {
            return additionalProperties;
        }
        Map<String, String> filtered = new HashMap<>(additionalProperties);
        if (filtered.keySet().removeIf(key -> key != null && key.startsWith(MAINTENANCE_WINDOW_PROPERTY_PREFIX))) {
            LOGGER.warn("Ignoring {} properties of a secret rotation request; only maintenance windows may set them",
                    MAINTENANCE_WINDOW_PROPERTY_PREFIX + "*");
        }
        return filtered;
    }

    /** Builds a run outcome error detail from a summary and the failure cause, if there is one. */
    public static String failureReason(String summary, Throwable cause) {
        if (cause == null) {
            return summary;
        }
        String detail = cause.getMessage() == null || cause.getMessage().isBlank() ? cause.getClass().getSimpleName() : cause.getMessage();
        return summary + ": " + detail;
    }

    private static Integer parseAttempt(Map<String, String> additionalProperties) {
        String value = additionalProperties.get(MAINTENANCE_WINDOW_RUN_ATTEMPT);
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(MAINTENANCE_WINDOW_RUN_ATTEMPT + " is not a valid attempt: " + value, e);
        }
    }

    private static Long parseId(Map<String, String> additionalProperties, String key) {
        String value = additionalProperties.get(key);
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " is not a valid id: " + value, e);
        }
    }

    private static String singleSecretFromPayload(Map<String, Object> taskPayload) {
        Object raw = taskPayload.get(PAYLOAD_SECRET_NAMES);
        if (!(raw instanceof List<?> list) || list.size() != 1 || !(list.get(0) instanceof String secretName)) {
            throw new BadRequestException(PAYLOAD_SECRET_NAMES + " must be a list of one secret type name");
        }
        return requireSecretName(secretName, PAYLOAD_SECRET_NAMES);
    }

    private static String requireSecretName(String value, String fieldLabel) {
        if (value == null || value.isBlank()) {
            throw new BadRequestException(fieldLabel + " must not be blank");
        }
        String trimmed = value.trim();
        if (trimmed.contains(",")) {
            throw new BadRequestException(fieldLabel + " must be a single secret type name");
        }
        return trimmed;
    }
}
