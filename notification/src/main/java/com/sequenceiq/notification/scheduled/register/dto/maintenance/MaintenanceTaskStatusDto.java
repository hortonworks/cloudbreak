package com.sequenceiq.notification.scheduled.register.dto.maintenance;

import java.util.Objects;

import org.apache.commons.lang3.StringUtils;

/**
 * One task row of the maintenance-window email table (Task / Status / Detail).
 */
public class MaintenanceTaskStatusDto {

    static final String NO_DETAIL = "—";

    private final String taskName;

    private final String status;

    private final String statusColor;

    private final String detail;

    private MaintenanceTaskStatusDto(Builder builder) {
        this.taskName = builder.taskName;
        this.status = builder.status.getLabel();
        this.statusColor = builder.status.getColor();
        this.detail = StringUtils.isBlank(builder.detail) ? NO_DETAIL : builder.detail;
    }

    public String getTaskName() {
        return taskName;
    }

    public String getStatus() {
        return status;
    }

    public String getStatusColor() {
        return statusColor;
    }

    public String getDetail() {
        return detail;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        MaintenanceTaskStatusDto that = (MaintenanceTaskStatusDto) o;
        return Objects.equals(taskName, that.taskName)
                && Objects.equals(status, that.status)
                && Objects.equals(statusColor, that.statusColor)
                && Objects.equals(detail, that.detail);
    }

    @Override
    public int hashCode() {
        return Objects.hash(taskName, status, statusColor, detail);
    }

    @Override
    public String toString() {
        return "MaintenanceTaskStatusDto{" +
                "taskName='" + taskName + '\'' +
                ", status='" + status + '\'' +
                ", statusColor='" + statusColor + '\'' +
                ", detail='" + detail + '\'' +
                '}';
    }

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {

        private String taskName;

        private MaintenanceTaskDisplayStatus status;

        private String detail;

        public Builder taskName(String taskName) {
            this.taskName = taskName;
            return this;
        }

        public Builder status(MaintenanceTaskDisplayStatus status) {
            this.status = status;
            return this;
        }

        public Builder detail(String detail) {
            this.detail = detail;
            return this;
        }

        public MaintenanceTaskStatusDto build() {
            Objects.requireNonNull(taskName, "taskName must not be null");
            Objects.requireNonNull(status, "status must not be null");
            return new MaintenanceTaskStatusDto(this);
        }
    }
}
