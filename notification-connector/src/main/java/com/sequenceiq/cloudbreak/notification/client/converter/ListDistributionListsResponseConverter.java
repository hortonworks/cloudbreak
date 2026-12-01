package com.sequenceiq.cloudbreak.notification.client.converter;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.cloudera.thunderhead.service.notificationadmin.NotificationAdminProto;
import com.sequenceiq.cloudbreak.notification.client.dto.ChannelTypeDto;
import com.sequenceiq.cloudbreak.notification.client.dto.DistributionListDetailsDto;
import com.sequenceiq.cloudbreak.notification.client.dto.EventChannelPreferenceDto;
import com.sequenceiq.cloudbreak.notification.client.dto.ListDistributionListsResponseDto;

@Component
public class ListDistributionListsResponseConverter {

    public ListDistributionListsResponseDto convert(NotificationAdminProto.ListDistributionListGroupsResponse proto) {
        if (proto == null) {
            return new ListDistributionListsResponseDto(null);
        } else {
            List<DistributionListDetailsDto> distributionLists = proto.getDistributionListsList()
                    .stream()
                    .map(this::convertDistributionList)
                    .collect(Collectors.toList());

            return new ListDistributionListsResponseDto(distributionLists);
        }
    }

    private DistributionListDetailsDto convertDistributionList(NotificationAdminProto.DistributionList proto) {
        return new DistributionListDetailsDto(
                proto.getDistributionListId(),
                proto.getResourceCrn(),
                proto.getResourceName(),
                proto.getParentResourceCrn(),
                Set.copyOf(proto.getSlackChannelIdsList()),
                proto.getDistributionListManagementType().name(),
                proto.getEmailAddressesList(),
                proto.getSubscribedEventsList().stream()
                        .map(this::convertSubscribedEvent)
                        .toList()
        );
    }

    private EventChannelPreferenceDto convertSubscribedEvent(NotificationAdminProto.SubscribedEvents proto) {
        Set<ChannelTypeDto> channels = proto.getChannelsList().stream()
                .map(this::convertChannel)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return new EventChannelPreferenceDto(proto.getEventTypeId(), channels, new HashSet<>(proto.getEventSeverityListList()));
    }

    private ChannelTypeDto convertChannel(NotificationAdminProto.ChannelType.Value channel) {
        return switch (channel) {
            case EMAIL -> ChannelTypeDto.EMAIL;
            case IN_APP -> ChannelTypeDto.IN_APP;
            case SLACK -> ChannelTypeDto.SLACK;
            default -> null;
        };
    }
}
