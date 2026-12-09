package com.sequenceiq.notification.sender;

import static com.sequenceiq.notification.domain.ChannelType.EMAIL;

import java.util.Comparator;
import java.util.List;
import java.util.Set;

import com.sequenceiq.notification.domain.EventChannelPreference;
import com.sequenceiq.notification.domain.NotificationGroupType;
import com.sequenceiq.notification.domain.NotificationType;

/**
 * The event preferences Cloudbreak subscribes a distribution list to: every event type of the group, by email, at all the severities
 * the type declares. The severity of an individual notification does not narrow the subscription, so a later notification of the same
 * type at another declared severity still reaches the list.
 */
public final class DefaultEventChannelPreferences {

    private DefaultEventChannelPreferences() {
    }

    public static List<EventChannelPreference> forGroup(NotificationGroupType notificationGroupType) {
        return NotificationType.getByGroupType(notificationGroupType)
                .stream()
                .sorted(Comparator.naturalOrder())
                .map(DefaultEventChannelPreferences::forType)
                .toList();
    }

    public static EventChannelPreference forType(NotificationType notificationType) {
        return new EventChannelPreference(notificationType.getEventTypeId(), Set.of(EMAIL), notificationType.getNotificationSeverity());
    }
}
