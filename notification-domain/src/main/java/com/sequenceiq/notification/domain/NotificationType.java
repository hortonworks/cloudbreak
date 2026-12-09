package com.sequenceiq.notification.domain;

import static com.sequenceiq.notification.domain.ChannelType.EMAIL;
import static com.sequenceiq.notification.domain.NotificationFormFactor.DISTRIBUTION_LIST;
import static com.sequenceiq.notification.domain.NotificationGroupType.DATAHUB;
import static com.sequenceiq.notification.domain.NotificationGroupType.DATALAKE;
import static com.sequenceiq.notification.domain.NotificationGroupType.ENVIRONMENT;
import static com.sequenceiq.notification.domain.NotificationSeverity.ERROR;
import static com.sequenceiq.notification.domain.NotificationSeverity.INFO;
import static com.sequenceiq.notification.domain.NotificationSeverity.WARNING;
import static java.util.stream.Collectors.toSet;

import java.util.Arrays;
import java.util.Set;

public enum NotificationType {
    AZURE_DEFAULT_OUTBOUND(
            "templates/environment/email/azure_default_outbound_template.ftl",
            Set.of(EMAIL),
            DISTRIBUTION_LIST,
            Set.of(INFO, WARNING, ERROR),
            Set.of(ENVIRONMENT),
            "b1417842-1eef-4d65-ac36-02a0e32d424e",
            "Cloudera Data Platform - Azure Default Outbound Warning: %s"
    ),
    STACK_PROVISIONING(
            "templates/stack/email/stack_health_template.ftl",
            Set.of(EMAIL),
            DISTRIBUTION_LIST,
            Set.of(INFO, WARNING, ERROR),
            Set.of(DATAHUB, DATALAKE),
            "216b0ab7-f6ed-4e0a-a5d5-6a16a37d2e81",
            "Cloudera Data Platform - Provisioning Alert: %s"
    ),
    STACK_START_STOP(
            "templates/stack/email/stack_health_template.ftl",
            Set.of(EMAIL),
            DISTRIBUTION_LIST,
            Set.of(INFO, WARNING, ERROR),
            Set.of(DATAHUB, DATALAKE),
            "216b0ab7-f6ed-4e0a-a5d5-6a16a37d2e83",
            "Cloudera Data Platform - Start/Stop Alert: %s"
    ),
    STACK_RESIZE(
            "templates/stack/email/stack_health_template.ftl",
            Set.of(EMAIL),
            DISTRIBUTION_LIST,
            Set.of(INFO, WARNING, ERROR),
            Set.of(DATAHUB, DATALAKE),
            "216b0ab7-f6ed-4e0a-a5d5-6a16a37d2e85",
            "Cloudera Data Platform - Resize Alert: %s"
    ),
    STACK_UPGRADE(
            "templates/stack/email/stack_health_template.ftl",
            Set.of(EMAIL),
            DISTRIBUTION_LIST,
            Set.of(INFO, WARNING, ERROR),
            Set.of(DATAHUB, DATALAKE),
            "216b0ab7-f6ed-4e0a-a5d5-6a16a37d2e86",
            "Cloudera Data Platform - Upgrade Alert: %s"
    ),
    STACK_REPAIR(
            "templates/stack/email/stack_health_template.ftl",
            Set.of(EMAIL),
            DISTRIBUTION_LIST,
            Set.of(INFO, WARNING, ERROR),
            Set.of(DATAHUB, DATALAKE),
            "216b0ab7-f6ed-4e0a-a5d5-6a16a37d2e87",
            "Cloudera Data Platform - Repair Alert: %s"
    ),
    STACK_HEALTH(
            "templates/stack/email/stack_health_template.ftl",
            Set.of(EMAIL),
            DISTRIBUTION_LIST,
            Set.of(INFO, WARNING, ERROR),
            Set.of(DATAHUB, DATALAKE),
            "216b0ab7-f6ed-4e0a-a5d5-6a16a37d2e82",
            "Cloudera Data Platform - Health Alert: %s"
    ),
    MAINTENANCE_WINDOW_UPCOMING(
            "templates/maintenance/email/maintenance_window_template.ftl",
            Set.of(EMAIL),
            DISTRIBUTION_LIST,
            Set.of(INFO),
            Set.of(DATAHUB, DATALAKE, ENVIRONMENT),
            "216b0ab7-f6ed-4e0a-a5d5-6a16a37d2e88",
            "Cloudera Data Platform - Upcoming Maintenance: %s"
    ),
    MAINTENANCE_WINDOW_DIGEST(
            "templates/maintenance/email/maintenance_window_template.ftl",
            Set.of(EMAIL),
            DISTRIBUTION_LIST,
            Set.of(INFO, ERROR),
            Set.of(DATAHUB, DATALAKE, ENVIRONMENT),
            "216b0ab7-f6ed-4e0a-a5d5-6a16a37d2e89",
            "Cloudera Data Platform - Maintenance Summary: %s"
    );

    private final String template;

    private final Set<ChannelType> channelTypes;

    private final NotificationFormFactor notificationFormFactor;

    private final Set<NotificationSeverity> notificationSeverity;

    private final String eventTypeId;

    private final String subjectTemplate;

    private Set<NotificationGroupType> groupTypes;

    @SuppressWarnings("ExecutableStatementCount")
    NotificationType(
            String template,
            Set<ChannelType> channelTypes,
            NotificationFormFactor notificationFormFactor,
            Set<NotificationSeverity> notificationSeverity,
            Set<NotificationGroupType> groupTypes,
            String eventTypeId,
            String subjectTemplate) {
        this.template = template;
        this.channelTypes = channelTypes;
        this.notificationFormFactor = notificationFormFactor;
        this.notificationSeverity = notificationSeverity;
        this.groupTypes = groupTypes;
        this.eventTypeId = eventTypeId;
        this.subjectTemplate = subjectTemplate;
    }

    public String getTemplate() {
        return template;
    }

    public Set<ChannelType> getChannelTypes() {
        return channelTypes;
    }

    public NotificationFormFactor getNotificationFormFactor() {
        return notificationFormFactor;
    }

    public Set<NotificationSeverity> getNotificationSeverity() {
        return notificationSeverity;
    }

    public String getEventTypeId() {
        return eventTypeId;
    }

    public String getSubjectTemplate() {
        return subjectTemplate;
    }

    public Set<NotificationGroupType> getGroupTypes() {
        return groupTypes;
    }

    public static Set<NotificationType> getByGroupType(NotificationGroupType notificationGroupType) {
        return Arrays.stream(NotificationType.values())
                .filter(e -> e.groupTypes.contains(notificationGroupType))
                .collect(toSet());
    }

    public static Set<String> getEventTypeIds(NotificationGroupType notificationGroupType) {
        return getByGroupType(notificationGroupType).stream()
                .map(NotificationType::getEventTypeId)
                .collect(toSet());
    }

    public static Set<NotificationType> getByChannelType(ChannelType channelType) {
        return Set.of(values()).stream()
                .filter(type -> type.getChannelTypes().contains(channelType))
                .collect(toSet());
    }

    @Override
    public String toString() {
        return "NotificationType{" +
                "template='" + template + '\'' +
                ", channelTypes=" + channelTypes +
                ", notificationFormFactor=" + notificationFormFactor +
                ", notificationSeverity=" + notificationSeverity +
                ", groupTypes=" + groupTypes +
                ", eventTypeId='" + eventTypeId + '\'' +
                ", subjectTemplate='" + subjectTemplate + '\'' +
                '}';
    }
}
