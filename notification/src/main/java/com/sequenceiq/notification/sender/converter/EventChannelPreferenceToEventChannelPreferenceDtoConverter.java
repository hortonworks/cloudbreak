package com.sequenceiq.notification.sender.converter;

import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.notification.client.dto.ChannelTypeDto;
import com.sequenceiq.cloudbreak.notification.client.dto.EventChannelPreferenceDto;
import com.sequenceiq.notification.domain.ChannelType;
import com.sequenceiq.notification.domain.EventChannelPreference;
import com.sequenceiq.notification.domain.NotificationSeverity;

@Component
public class EventChannelPreferenceToEventChannelPreferenceDtoConverter {

    @Inject
    private NotificationSeverityConverter notificationSeverityConverter;

    public EventChannelPreferenceDto convert(EventChannelPreference preference) {
        if (preference == null) {
            return null;
        } else {
            Set<ChannelTypeDto> channelTypes = new HashSet<>();
            Set<String> eventSeverityList = new HashSet<>();
            if (preference.channelType() != null) {
                channelTypes.addAll(
                        preference.channelType().stream()
                                .map(this::convertChannelType)
                                .filter(Objects::nonNull)
                                .collect(Collectors.toSet())
                );
            }
            if (preference.eventSeverityList() != null) {
                eventSeverityList.addAll(preference.eventSeverityList().stream()
                        .map(NotificationSeverity::name)
                        .collect(Collectors.toSet()));
            }
            return new EventChannelPreferenceDto(preference.eventType(), channelTypes, eventSeverityList);
        }
    }

    public List<EventChannelPreferenceDto> convert(List<EventChannelPreference> preferences) {
        if (preferences == null || preferences.isEmpty()) {
            return Collections.emptyList();
        } else {
            return preferences.stream()
                    .map(this::convert)
                    .filter(Objects::nonNull)
                    .toList();
        }
    }

    /**
     * Converts the subscribed events of an existing distribution list back to the domain model.
     * Unknown severity names are dropped rather than guessed, so they can never widen a subscription. Because an updated list is written
     * back in full, a dropped severity is also removed from the list on that write.
     */
    public EventChannelPreference convertToDomain(EventChannelPreferenceDto dto) {
        if (dto == null) {
            return null;
        } else {
            Set<ChannelType> channelTypes = EnumSet.noneOf(ChannelType.class);
            if (dto.channelType() != null) {
                dto.channelType().stream()
                        .filter(Objects::nonNull)
                        .map(this::convertChannelTypeDto)
                        .forEach(channelTypes::add);
            }
            Set<NotificationSeverity> severities = EnumSet.noneOf(NotificationSeverity.class);
            if (dto.eventSeverityList() != null) {
                dto.eventSeverityList().stream()
                        .map(notificationSeverityConverter::safeSeverity)
                        .filter(Objects::nonNull)
                        .forEach(severities::add);
            }
            return new EventChannelPreference(dto.eventType(), channelTypes, severities);
        }
    }

    public List<EventChannelPreference> convertToDomain(List<EventChannelPreferenceDto> dtos) {
        if (dtos == null || dtos.isEmpty()) {
            return Collections.emptyList();
        } else {
            return dtos.stream()
                    .map(this::convertToDomain)
                    .filter(Objects::nonNull)
                    .toList();
        }
    }

    private ChannelType convertChannelTypeDto(ChannelTypeDto channelTypeDto) {
        return switch (channelTypeDto) {
            case EMAIL -> ChannelType.EMAIL;
            case LOCAL_EMAIL -> ChannelType.LOCAL_EMAIL;
            case IN_APP -> ChannelType.IN_APP;
            case SLACK -> ChannelType.SLACK;
        };
    }

    private ChannelTypeDto convertChannelType(ChannelType channelType) {
        if (channelType == null) {
            return null;
        } else {
            return switch (channelType) {
                case EMAIL -> ChannelTypeDto.EMAIL;
                case LOCAL_EMAIL -> ChannelTypeDto.LOCAL_EMAIL;
                case IN_APP -> ChannelTypeDto.IN_APP;
                case SLACK -> ChannelTypeDto.SLACK;
            };
        }
    }
}

