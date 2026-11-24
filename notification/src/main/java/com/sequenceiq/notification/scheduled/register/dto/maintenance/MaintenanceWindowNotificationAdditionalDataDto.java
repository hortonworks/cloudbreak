package com.sequenceiq.notification.scheduled.register.dto.maintenance;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import com.sequenceiq.notification.scheduled.register.dto.BaseNotificationRegisterAdditionalDataDto;

/**
 * Model of {@code templates/maintenance/email/maintenance_window_template.ftl}: one maintenance window for one
 * notification target (Data Hub, Data Lake or the environment for FreeIPA), either as an upcoming-window heads-up or as
 * the per-window digest of every task outcome.
 */
public class MaintenanceWindowNotificationAdditionalDataDto extends BaseNotificationRegisterAdditionalDataDto {

    private final String kind;

    private final String mainTitle;

    private final String headline;

    private final String resourceType;

    private final String environmentName;

    private final String windowString;

    private final String recurrence;

    private final String outcomeSummary;

    private final String outcomeColor;

    private final List<MaintenanceTaskStatusDto> tasks;

    private final String nextWindowString;

    private final String controlPlaneUrl;

    @SuppressWarnings("ExecutableStatementCount")
    private MaintenanceWindowNotificationAdditionalDataDto(Builder builder) {
        super(builder.name, builder.crn);
        this.kind = builder.kind.name().toLowerCase(Locale.ROOT);
        this.mainTitle = builder.mainTitle;
        this.headline = builder.headline;
        this.resourceType = builder.resourceType;
        this.environmentName = builder.environmentName;
        this.windowString = builder.windowString;
        this.recurrence = builder.recurrence;
        this.outcomeSummary = builder.outcomeSummary;
        this.outcomeColor = builder.outcomeColor;
        this.tasks = List.copyOf(builder.tasks);
        this.nextWindowString = builder.nextWindowString;
        this.controlPlaneUrl = builder.controlPlaneUrl;
    }

    public String getKind() {
        return kind;
    }

    public String getMainTitle() {
        return mainTitle;
    }

    public String getHeadline() {
        return headline;
    }

    public String getResourceType() {
        return resourceType;
    }

    public String getEnvironmentName() {
        return environmentName;
    }

    public String getWindowString() {
        return windowString;
    }

    public String getRecurrence() {
        return recurrence;
    }

    public String getOutcomeSummary() {
        return outcomeSummary;
    }

    public String getOutcomeColor() {
        return outcomeColor;
    }

    public List<MaintenanceTaskStatusDto> getTasks() {
        return tasks;
    }

    public String getNextWindowString() {
        return nextWindowString;
    }

    public String getControlPlaneUrl() {
        return controlPlaneUrl;
    }

    @SuppressWarnings("checkstyle:CyclomaticComplexity")
    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        if (!super.equals(o)) {
            return false;
        }
        MaintenanceWindowNotificationAdditionalDataDto that = (MaintenanceWindowNotificationAdditionalDataDto) o;
        return Objects.equals(kind, that.kind)
                && Objects.equals(mainTitle, that.mainTitle)
                && Objects.equals(headline, that.headline)
                && Objects.equals(resourceType, that.resourceType)
                && Objects.equals(environmentName, that.environmentName)
                && Objects.equals(windowString, that.windowString)
                && Objects.equals(recurrence, that.recurrence)
                && Objects.equals(outcomeSummary, that.outcomeSummary)
                && Objects.equals(outcomeColor, that.outcomeColor)
                && Objects.equals(tasks, that.tasks)
                && Objects.equals(nextWindowString, that.nextWindowString)
                && Objects.equals(controlPlaneUrl, that.controlPlaneUrl);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), kind, mainTitle, headline, resourceType, environmentName, windowString, recurrence,
                outcomeSummary, outcomeColor, tasks, nextWindowString, controlPlaneUrl);
    }

    @Override
    public String toString() {
        return "MaintenanceWindowNotificationAdditionalDataDto{" +
                "kind='" + kind + '\'' +
                ", mainTitle='" + mainTitle + '\'' +
                ", headline='" + headline + '\'' +
                ", resourceType='" + resourceType + '\'' +
                ", environmentName='" + environmentName + '\'' +
                ", windowString='" + windowString + '\'' +
                ", recurrence='" + recurrence + '\'' +
                ", outcomeSummary='" + outcomeSummary + '\'' +
                ", outcomeColor='" + outcomeColor + '\'' +
                ", tasks=" + tasks +
                ", nextWindowString='" + nextWindowString + '\'' +
                ", controlPlaneUrl='" + controlPlaneUrl + '\'' +
                ", " + super.toString() +
                '}';
    }

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {

        private String name;

        private String crn;

        private MaintenanceNotificationKind kind;

        private String mainTitle;

        private String headline;

        private String resourceType;

        private String environmentName;

        private String windowString;

        private String recurrence;

        private String outcomeSummary;

        private String outcomeColor;

        private final List<MaintenanceTaskStatusDto> tasks = new ArrayList<>();

        private String nextWindowString;

        private String controlPlaneUrl;

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        public Builder crn(String crn) {
            this.crn = crn;
            return this;
        }

        public Builder kind(MaintenanceNotificationKind kind) {
            this.kind = kind;
            return this;
        }

        public Builder mainTitle(String mainTitle) {
            this.mainTitle = mainTitle;
            return this;
        }

        public Builder headline(String headline) {
            this.headline = headline;
            return this;
        }

        public Builder resourceType(String resourceType) {
            this.resourceType = resourceType;
            return this;
        }

        public Builder environmentName(String environmentName) {
            this.environmentName = environmentName;
            return this;
        }

        public Builder windowString(String windowString) {
            this.windowString = windowString;
            return this;
        }

        public Builder recurrence(String recurrence) {
            this.recurrence = recurrence;
            return this;
        }

        public Builder outcome(String outcomeSummary, MaintenanceTaskDisplayStatus outcomeStatus) {
            this.outcomeSummary = outcomeSummary;
            this.outcomeColor = outcomeStatus.getColor();
            return this;
        }

        public Builder addTask(MaintenanceTaskStatusDto task) {
            this.tasks.add(task);
            return this;
        }

        public Builder tasks(List<MaintenanceTaskStatusDto> tasks) {
            this.tasks.clear();
            this.tasks.addAll(tasks);
            return this;
        }

        public Builder nextWindowString(String nextWindowString) {
            this.nextWindowString = nextWindowString;
            return this;
        }

        public Builder controlPlaneUrl(String controlPlaneUrl) {
            this.controlPlaneUrl = controlPlaneUrl;
            return this;
        }

        public MaintenanceWindowNotificationAdditionalDataDto build() {
            Objects.requireNonNull(name, "name must not be null");
            Objects.requireNonNull(kind, "kind must not be null");
            Objects.requireNonNull(mainTitle, "mainTitle must not be null");
            Objects.requireNonNull(headline, "headline must not be null");
            Objects.requireNonNull(resourceType, "resourceType must not be null");
            Objects.requireNonNull(windowString, "windowString must not be null");
            return new MaintenanceWindowNotificationAdditionalDataDto(this);
        }
    }
}
