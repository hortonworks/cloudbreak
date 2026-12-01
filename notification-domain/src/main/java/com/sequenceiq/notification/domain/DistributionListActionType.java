package com.sequenceiq.notification.domain;

import java.util.Locale;

/**
 * Represents the action that triggered a distribution list create-or-update request.
 * REGISTRATION: a resource is registered for notifications (on creation, and before every send). It never removes anything from an
 * existing list: requested event preferences are merged into it, so event types added later (e.g. maintenance) reach existing lists.
 */
public enum DistributionListActionType {
    REGISTRATION;

    public static DistributionListActionType fromString(String actionType) {
        return DistributionListActionType.valueOf(actionType.toUpperCase(Locale.ROOT));
    }
}
