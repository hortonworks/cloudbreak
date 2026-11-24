package com.sequenceiq.notification.scheduled.register.dto.maintenance;

/**
 * Which maintenance-window email variant is rendered by {@code maintenance_window_template.ftl}.
 */
public enum MaintenanceNotificationKind {
    /** Heads-up sent before a maintenance window opens. */
    UPCOMING,
    /** One summary per maintenance window listing the outcome of every task. */
    DIGEST
}
