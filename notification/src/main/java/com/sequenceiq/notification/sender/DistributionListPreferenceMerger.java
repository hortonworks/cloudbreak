package com.sequenceiq.notification.sender;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.sequenceiq.notification.domain.ChannelType;
import com.sequenceiq.notification.domain.DistributionListManagementType;
import com.sequenceiq.notification.domain.EventChannelPreference;
import com.sequenceiq.notification.domain.NotificationSeverity;

/**
 * Merges requested event preferences into a distribution list's existing subscriptions. Nothing read from the list is removed.
 * <ul>
 *     <li>System-managed lists (Cloudbreak is their only editor): per event type, the union of the existing and requested channels and
 *     severities.</li>
 *     <li>User-managed lists: only event types the list does not have at all are added, so an event type introduced later (e.g.
 *     maintenance) reaches existing lists. The severities and channels the customer chose for an event type the list already has are
 *     kept as they are. An event type the customer removed entirely cannot be told apart from a new one, so it is added again.</li>
 * </ul>
 */
@Component
public class DistributionListPreferenceMerger {

    public MergeResult merge(DistributionListManagementType type, List<EventChannelPreference> existing, List<EventChannelPreference> requested) {
        Map<String, Preference> merged = new LinkedHashMap<>();
        existing.forEach(preference -> merged.computeIfAbsent(preference.eventType(), Preference::new).add(preference));
        Set<String> protectedEventTypes = DistributionListManagementType.USER_MANAGED.equals(type) ? Set.copyOf(merged.keySet()) : Set.of();

        Set<String> changedEventTypes = new LinkedHashSet<>();
        for (EventChannelPreference request : requested) {
            if (nullSafe(request.eventSeverityList()).isEmpty() || protectedEventTypes.contains(request.eventType())) {
                continue;
            }
            Preference target = merged.computeIfAbsent(request.eventType(), Preference::new);
            boolean severitiesAdded = target.severities.addAll(nullSafe(request.eventSeverityList()));
            boolean channelsAdded = target.channels.addAll(channelsOrEmail(request));
            if (severitiesAdded || channelsAdded) {
                changedEventTypes.add(request.eventType());
            }
        }
        List<EventChannelPreference> preferences = merged.values().stream().map(Preference::toPreference).toList();
        return new MergeResult(preferences, Set.copyOf(changedEventTypes));
    }

    private static Set<ChannelType> channelsOrEmail(EventChannelPreference request) {
        Set<ChannelType> channels = nullSafe(request.channelType());
        return channels.isEmpty() ? Set.of(ChannelType.EMAIL) : channels;
    }

    private static <T> Set<T> nullSafe(Set<T> values) {
        return values == null ? Set.of() : values;
    }

    /**
     * @param preferences the full preference list to send to the Notification Service
     * @param changedEventTypes the event types that gained a severity or a channel
     */
    public record MergeResult(List<EventChannelPreference> preferences, Set<String> changedEventTypes) {

        public boolean changed() {
            return !changedEventTypes.isEmpty();
        }
    }

    private static final class Preference {

        private final String eventType;

        private final Set<ChannelType> channels = EnumSet.noneOf(ChannelType.class);

        private final Set<NotificationSeverity> severities = EnumSet.noneOf(NotificationSeverity.class);

        private Preference(String eventType) {
            this.eventType = eventType;
        }

        private void add(EventChannelPreference preference) {
            channels.addAll(nullSafe(preference.channelType()));
            severities.addAll(nullSafe(preference.eventSeverityList()));
        }

        private EventChannelPreference toPreference() {
            return new EventChannelPreference(eventType, Set.copyOf(channels), Set.copyOf(severities));
        }
    }
}
