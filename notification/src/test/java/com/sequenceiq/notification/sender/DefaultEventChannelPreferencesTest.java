package com.sequenceiq.notification.sender;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.sequenceiq.notification.domain.ChannelType;
import com.sequenceiq.notification.domain.EventChannelPreference;
import com.sequenceiq.notification.domain.NotificationGroupType;
import com.sequenceiq.notification.domain.NotificationSeverity;
import com.sequenceiq.notification.domain.NotificationType;

class DefaultEventChannelPreferencesTest {

    @ParameterizedTest
    @EnumSource(NotificationGroupType.class)
    void everyEventTypeOfTheGroupIsSubscribedByEmailAtItsDeclaredSeverities(NotificationGroupType group) {
        List<EventChannelPreference> preferences = DefaultEventChannelPreferences.forGroup(group);

        Map<String, NotificationType> typesById = NotificationType.getByGroupType(group).stream()
                .collect(Collectors.toMap(NotificationType::getEventTypeId, type -> type));
        assertThat(preferences).extracting(EventChannelPreference::eventType).containsExactlyInAnyOrderElementsOf(typesById.keySet());
        assertThat(preferences).allSatisfy(preference -> {
            assertThat(preference.channelType()).containsExactly(ChannelType.EMAIL);
            assertThat(preference.eventSeverityList()).isEqualTo(typesById.get(preference.eventType()).getNotificationSeverity());
        });
    }

    @Test
    void environmentListSubscribesToAzureDefaultOutboundAtWarning() {
        EventChannelPreference azure = preferenceOf(NotificationGroupType.ENVIRONMENT, NotificationType.AZURE_DEFAULT_OUTBOUND);

        assertThat(azure.eventSeverityList()).contains(NotificationSeverity.WARNING);
    }

    @Test
    void maintenanceIsSubscribedAtInfo() {
        assertThat(preferenceOf(NotificationGroupType.DATAHUB, NotificationType.MAINTENANCE_WINDOW_UPCOMING).eventSeverityList())
                .isEqualTo(Set.of(NotificationSeverity.INFO));
        assertThat(preferenceOf(NotificationGroupType.DATAHUB, NotificationType.MAINTENANCE_WINDOW_DIGEST).eventSeverityList())
                .isEqualTo(Set.of(NotificationSeverity.INFO, NotificationSeverity.ERROR));
    }

    private static EventChannelPreference preferenceOf(NotificationGroupType group, NotificationType type) {
        return DefaultEventChannelPreferences.forGroup(group).stream()
                .filter(preference -> preference.eventType().equals(type.getEventTypeId()))
                .findFirst()
                .orElseThrow();
    }
}
