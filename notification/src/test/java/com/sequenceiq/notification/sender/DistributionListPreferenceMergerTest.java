package com.sequenceiq.notification.sender;

import static com.sequenceiq.notification.domain.DistributionListManagementType.SYSTEM_MANAGED;
import static com.sequenceiq.notification.domain.DistributionListManagementType.USER_MANAGED;
import static com.sequenceiq.notification.domain.NotificationSeverity.ERROR;
import static com.sequenceiq.notification.domain.NotificationSeverity.INFO;
import static com.sequenceiq.notification.domain.NotificationSeverity.WARNING;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.sequenceiq.notification.domain.ChannelType;
import com.sequenceiq.notification.domain.EventChannelPreference;
import com.sequenceiq.notification.domain.NotificationSeverity;

class DistributionListPreferenceMergerTest {

    private static final String STACK = "stack-event";

    private static final String MAINTENANCE = "maintenance-event";

    private final DistributionListPreferenceMerger underTest = new DistributionListPreferenceMerger();

    @Test
    void systemManagedListUnionsSeveritiesSoInfoThenErrorKeepsBoth() {
        DistributionListPreferenceMerger.MergeResult afterInfo = underTest.merge(SYSTEM_MANAGED, List.of(), List.of(email(STACK, INFO)));
        DistributionListPreferenceMerger.MergeResult afterError =
                underTest.merge(SYSTEM_MANAGED, afterInfo.preferences(), List.of(email(STACK, ERROR)));

        assertThat(afterError.preferences()).containsExactly(email(STACK, INFO, ERROR));
        assertThat(afterError.changedEventTypes()).containsExactly(STACK);
        assertThat(afterError.changed()).isTrue();
    }

    @Test
    void systemManagedListGainsRequestedChannelOnExistingEventType() {
        EventChannelPreference existing = new EventChannelPreference(STACK, Set.of(ChannelType.IN_APP), Set.of(WARNING));

        DistributionListPreferenceMerger.MergeResult result = underTest.merge(SYSTEM_MANAGED, List.of(existing), List.of(email(STACK, WARNING)));

        assertThat(result.preferences())
                .containsExactly(new EventChannelPreference(STACK, Set.of(ChannelType.EMAIL, ChannelType.IN_APP), Set.of(WARNING)));
        assertThat(result.changed()).isTrue();
    }

    @Test
    void userManagedListGainsMissingEventTypeAndKeepsItsOwnSubscriptions() {
        DistributionListPreferenceMerger.MergeResult result = underTest.merge(USER_MANAGED, List.of(email(STACK, ERROR)),
                List.of(email(MAINTENANCE, INFO), email(STACK, ERROR)));

        assertThat(result.preferences()).containsExactly(email(STACK, ERROR), email(MAINTENANCE, INFO));
        assertThat(result.changedEventTypes()).containsExactly(MAINTENANCE);
    }

    @Test
    void userManagedListKeepsTheSeveritiesAndChannelsTheCustomerChoseForAKnownEventType() {
        EventChannelPreference customer = new EventChannelPreference(STACK, Set.of(ChannelType.IN_APP), Set.of(WARNING));

        DistributionListPreferenceMerger.MergeResult result = underTest.merge(USER_MANAGED, List.of(customer), List.of(email(STACK, INFO, ERROR)));

        assertThat(result.preferences()).containsExactly(customer);
        assertThat(result.changed()).isFalse();
    }

    @Test
    void userManagedListUnionsRequestsForTheSameMissingEventType() {
        DistributionListPreferenceMerger.MergeResult result = underTest.merge(USER_MANAGED, List.of(),
                List.of(email(MAINTENANCE, INFO), email(MAINTENANCE, ERROR)));

        assertThat(result.preferences()).containsExactly(email(MAINTENANCE, INFO, ERROR));
    }

    @Test
    void requestWithoutChannelDefaultsToEmail() {
        DistributionListPreferenceMerger.MergeResult result = underTest.merge(USER_MANAGED, List.of(),
                List.of(new EventChannelPreference(MAINTENANCE, null, Set.of(INFO))));

        assertThat(result.preferences()).containsExactly(email(MAINTENANCE, INFO));
    }

    @Test
    void requestWithoutSeverityIsIgnored() {
        DistributionListPreferenceMerger.MergeResult result = underTest.merge(SYSTEM_MANAGED, List.of(email(STACK, ERROR)),
                List.of(new EventChannelPreference(MAINTENANCE, Set.of(ChannelType.EMAIL), null)));

        assertThat(result.preferences()).containsExactly(email(STACK, ERROR));
        assertThat(result.changed()).isFalse();
    }

    @Test
    void nothingNewMeansUnchanged() {
        DistributionListPreferenceMerger.MergeResult result =
                underTest.merge(SYSTEM_MANAGED, List.of(email(STACK, INFO, ERROR)), List.of(email(STACK, ERROR)));

        assertThat(result.changed()).isFalse();
        assertThat(result.changedEventTypes()).isEmpty();
        assertThat(result.preferences()).containsExactly(email(STACK, INFO, ERROR));
    }

    private static EventChannelPreference email(String eventType, NotificationSeverity... severities) {
        return new EventChannelPreference(eventType, Set.of(ChannelType.EMAIL), Set.of(severities));
    }
}
