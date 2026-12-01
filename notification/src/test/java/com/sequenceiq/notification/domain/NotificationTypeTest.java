package com.sequenceiq.notification.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Set;

import org.junit.jupiter.api.Test;

class NotificationTypeTest {

    private static final String MAINTENANCE_TEMPLATE = "templates/maintenance/email/maintenance_window_template.ftl";

    @Test
    void maintenanceTypesAreEmailOnlyDistributionListTypesForEveryGroup() {
        assertThat(NotificationType.MAINTENANCE_WINDOW_UPCOMING.getEventTypeId()).isEqualTo("216b0ab7-f6ed-4e0a-a5d5-6a16a37d2e88");
        assertThat(NotificationType.MAINTENANCE_WINDOW_UPCOMING.getNotificationSeverity()).containsExactly(NotificationSeverity.INFO);
        assertThat(NotificationType.MAINTENANCE_WINDOW_DIGEST.getEventTypeId()).isEqualTo("216b0ab7-f6ed-4e0a-a5d5-6a16a37d2e89");
        assertThat(NotificationType.MAINTENANCE_WINDOW_DIGEST.getNotificationSeverity())
                .containsExactlyInAnyOrder(NotificationSeverity.INFO, NotificationSeverity.ERROR);
        for (NotificationType type : Set.of(NotificationType.MAINTENANCE_WINDOW_UPCOMING, NotificationType.MAINTENANCE_WINDOW_DIGEST)) {
            assertThat(type.getTemplate()).isEqualTo(MAINTENANCE_TEMPLATE);
            // IN_APP has no generator yet, adding it would break sending
            assertThat(type.getChannelTypes()).containsExactly(ChannelType.EMAIL);
            assertThat(type.getNotificationFormFactor()).isEqualTo(NotificationFormFactor.DISTRIBUTION_LIST);
            assertThat(type.getGroupTypes()).containsExactlyInAnyOrder(NotificationGroupType.DATAHUB, NotificationGroupType.DATALAKE,
                    NotificationGroupType.ENVIRONMENT);
        }
    }

    @Test
    void everyGroupSubscribesToTheMaintenanceEvents() {
        for (NotificationGroupType group : NotificationGroupType.values()) {
            assertThat(NotificationType.getEventTypeIds(group))
                    .contains(NotificationType.MAINTENANCE_WINDOW_UPCOMING.getEventTypeId(), NotificationType.MAINTENANCE_WINDOW_DIGEST.getEventTypeId());
        }
    }

    @Test
    void eventTypeIdsAreUnique() {
        assertThat(Arrays.stream(NotificationType.values()).map(NotificationType::getEventTypeId)).doesNotHaveDuplicates();
    }

    @Test
    void maintenanceTemplateExistsOnClasspath() {
        assertThat(getClass().getClassLoader().getResource(MAINTENANCE_TEMPLATE)).isNotNull();
    }
}
