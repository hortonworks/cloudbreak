package com.sequenceiq.notification.domain;

import java.util.List;
import java.util.Set;

public class DistributionList extends Subscription {

    private String externalId;

    private DistributionListManagementType type;

    private List<EventChannelPreference> subscribedEvents = List.of();

    private Set<String> emailAddresses = Set.of();

    public String getExternalId() {
        return externalId;
    }

    public void setExternalId(String externalId) {
        this.externalId = externalId;
    }

    public DistributionListManagementType getType() {
        return type;
    }

    public void setType(DistributionListManagementType type) {
        this.type = type;
    }

    public List<EventChannelPreference> getSubscribedEvents() {
        return subscribedEvents;
    }

    public void setSubscribedEvents(List<EventChannelPreference> subscribedEvents) {
        this.subscribedEvents = subscribedEvents == null ? List.of() : List.copyOf(subscribedEvents);
    }

    public Set<String> getEmailAddresses() {
        return emailAddresses;
    }

    public void setEmailAddresses(Set<String> emailAddresses) {
        this.emailAddresses = emailAddresses == null ? Set.of() : Set.copyOf(emailAddresses);
    }

    public String generateDistributionListUuid() {
        return String.join("/", getResourceName(), getResourceCrn(), this.externalId);
    }

    public String toString() {
        return super.toString() + " DistributionList{" +
                "externalDistributionListId='" + externalId + '\'' +
                ", type=" + type +
                ", subscribedEvents=" + subscribedEvents +
                '}';
    }

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {

        private String externalDistributionListId;

        private DistributionListManagementType type;

        private String resourceCrn;

        private String resourceName;

        private String parentResourceCrn;

        private List<EventChannelPreference> subscribedEvents = List.of();

        private Set<String> emailAddresses = Set.of();

        public Builder resourceCrn(String resourceCrn) {
            this.resourceCrn = resourceCrn;
            return this;
        }

        public Builder resourceName(String resourceName) {
            this.resourceName = resourceName;
            return this;
        }

        public Builder parentResourceCrn(String parentResourceCrn) {
            this.parentResourceCrn = parentResourceCrn;
            return this;
        }

        public Builder externalDistributionListId(String externalDistributionListId) {
            this.externalDistributionListId = externalDistributionListId;
            return this;
        }

        public Builder type(DistributionListManagementType type) {
            this.type = type;
            return this;
        }

        public Builder emailAddresses(Set<String> emailAddresses) {
            this.emailAddresses = emailAddresses;
            return this;
        }

        public Builder subscribedEvents(List<EventChannelPreference> subscribedEvents) {
            this.subscribedEvents = subscribedEvents;
            return this;
        }

        public DistributionList build() {
            DistributionList distributionList = new DistributionList();
            distributionList.setResourceCrn(resourceCrn);
            distributionList.setResourceName(resourceName);
            distributionList.setParentResourceCrn(parentResourceCrn);
            distributionList.setExternalId(externalDistributionListId);
            distributionList.setType(type);
            distributionList.setSubscribedEvents(subscribedEvents);
            distributionList.setEmailAddresses(emailAddresses);
            return distributionList;
        }
    }
}
