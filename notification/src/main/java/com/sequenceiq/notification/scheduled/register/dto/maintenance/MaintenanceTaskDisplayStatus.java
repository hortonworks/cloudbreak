package com.sequenceiq.notification.scheduled.register.dto.maintenance;

/**
 * Customer-facing status of a maintenance task row in the maintenance-window email, with its display label and the
 * color taken from the shared Cloudera email palette ({@code cloudera_email_layout.ftl}).
 */
public enum MaintenanceTaskDisplayStatus {
    SCHEDULED("SCHEDULED", "#5555F9"),
    IN_PROGRESS("IN PROGRESS", "#5555F9"),
    COMPLETED("COMPLETED", "#120046"),
    SKIPPED("SKIPPED", "#5F6D7E"),
    NOT_RUN("NOT RUN", "#5F6D7E"),
    FAILED("FAILED", "#B00020");

    private final String label;

    private final String color;

    MaintenanceTaskDisplayStatus(String label, String color) {
        this.label = label;
        this.color = color;
    }

    public String getLabel() {
        return label;
    }

    public String getColor() {
        return color;
    }
}
