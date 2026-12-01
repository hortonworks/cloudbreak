package com.sequenceiq.notification.sender;

import static com.sequenceiq.notification.domain.ChannelType.EMAIL;
import static com.sequenceiq.notification.domain.NotificationGroupType.ENVIRONMENT;
import static com.sequenceiq.notification.domain.NotificationSeverity.ERROR;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.cloudera.thunderhead.service.usermanagement.UserManagementProto;
import com.sequenceiq.cloudbreak.auth.altus.GrpcUmsClient;
import com.sequenceiq.cloudbreak.auth.altus.model.UserWithResourceRole;
import com.sequenceiq.cloudbreak.auth.altus.service.RoleCrnGenerator;
import com.sequenceiq.cloudbreak.auth.crn.Crn;
import com.sequenceiq.cloudbreak.notification.client.GrpcNotificationClient;
import com.sequenceiq.cloudbreak.notification.client.dto.CreateOrUpdateAccountMetadataDto;
import com.sequenceiq.cloudbreak.notification.client.dto.CreateOrUpdateDistributionListRequestDto;
import com.sequenceiq.cloudbreak.notification.client.dto.CreateOrUpdateDistributionListResponseDto;
import com.sequenceiq.cloudbreak.notification.client.dto.DeleteDistributionListRequestDto;
import com.sequenceiq.cloudbreak.notification.client.dto.DistributionListDetailsDto;
import com.sequenceiq.cloudbreak.notification.client.dto.DistributionListDto;
import com.sequenceiq.cloudbreak.notification.client.dto.EventChannelPreferenceDto;
import com.sequenceiq.cloudbreak.notification.client.dto.ListDistributionListsRequestDto;
import com.sequenceiq.cloudbreak.notification.client.dto.ListDistributionListsResponseDto;
import com.sequenceiq.notification.config.NotificationConfig;
import com.sequenceiq.notification.domain.ChannelType;
import com.sequenceiq.notification.domain.DistributionList;
import com.sequenceiq.notification.domain.DistributionListActionType;
import com.sequenceiq.notification.domain.DistributionListManagementType;
import com.sequenceiq.notification.domain.EventChannelPreference;
import com.sequenceiq.notification.domain.NotificationGroupType;
import com.sequenceiq.notification.domain.NotificationSeverity;
import com.sequenceiq.notification.domain.NotificationType;
import com.sequenceiq.notification.sender.converter.EventChannelPreferenceToEventChannelPreferenceDtoConverter;
import com.sequenceiq.notification.sender.dto.CreateDistributionListRequest;

@Service
public class DistributionListManagementService {

    private static final Logger LOGGER = LoggerFactory.getLogger(DistributionListManagementService.class);

    private final NotificationConfig config;

    private final GrpcNotificationClient grpcNotificationClient;

    private final GrpcUmsClient grpcUmsClient;

    private final RoleCrnGenerator roleCrnGenerator;

    private final EventChannelPreferenceToEventChannelPreferenceDtoConverter channelPreferenceConverter;

    private final DistributionListPreferenceMerger preferenceMerger;

    public DistributionListManagementService(GrpcNotificationClient grpcNotificationClient,
            GrpcUmsClient grpcUmsClient,
            RoleCrnGenerator roleCrnGenerator,
            NotificationConfig config,
            EventChannelPreferenceToEventChannelPreferenceDtoConverter channelPreferenceConverter,
            DistributionListPreferenceMerger preferenceMerger) {
        this.grpcNotificationClient = grpcNotificationClient;
        this.grpcUmsClient = grpcUmsClient;
        this.roleCrnGenerator = roleCrnGenerator;
        this.config = config;
        this.channelPreferenceConverter = channelPreferenceConverter;
        this.preferenceMerger = preferenceMerger;
    }

    public List<DistributionList> createOrUpdateLists(Set<CreateDistributionListRequest> requests) {
        LOGGER.debug("Creating or updating distribution lists for resource CRNs {}", requests);
        return requests.stream()
                .map(this::createOrUpdateList)
                .filter(Optional::isPresent)
                .map(Optional::get)
                .collect(Collectors.toList());
    }

    public Optional<DistributionList> createOrUpdateList(
            String parentResourceCrn,
            String parentResourceName,
            String targetResourceName,
            String targetResourceCrn,
            NotificationGroupType notificationGroupType,
            NotificationSeverity notificationSeverity,
            DistributionListActionType distributionListActionType) {
        List<EventChannelPreference> preferences = NotificationType.getEventTypeIds(notificationGroupType)
                .stream()
                .map(id -> new EventChannelPreference(id, Set.of(ChannelType.EMAIL), Set.of(notificationSeverity)))
                .toList();
        CreateDistributionListRequest request = new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(parentResourceCrn)
                .withParentResourceName(parentResourceName)
                .withTargetResourceCrn(targetResourceCrn)
                .withTargetResourceName(targetResourceName)
                .withEventChannelPreferences(preferences)
                .withActionType(distributionListActionType)
                .build();
        return createOrUpdateList(request);
    }

    public Optional<DistributionList> createOrUpdateList(CreateDistributionListRequest request) {
        String targetResourceCrnAsString = request.getTargetResourceCrn();
        Crn targetResourceCrn = Crn.safeFromString(targetResourceCrnAsString);
        boolean enabled = config.isEnabled(targetResourceCrn);
        LOGGER.debug("Creating or updating distribution list enabled: {} with request: {}", enabled, request);
        if (enabled) {
            List<EventChannelPreference> eventChannelPreferences = request.getEventChannelPreferences();
            String accountId = targetResourceCrn.getAccountId();
            try {
                List<DistributionList> existingDistributionLists = queryTargetLists(request);
                if (hasDistributionListForResource(existingDistributionLists)) {
                    LOGGER.info("Distribution list already exists for resourceCrn: {}, updating it now!", targetResourceCrnAsString);
                    return insertorUpdateDistributionListConfig(existingDistributionLists,
                            ListUpdate.of(request, request.getTargetResourceCrn(), eventChannelPreferences));
                } else {
                    List<DistributionList> distributionLists = queryParentLists(request);
                    if (noParentDistributionList(distributionLists)) {
                        LOGGER.info("No distribution list exists for parent resourceCrn: {}, creating one now!", request.getParentResourceCrn());
                        Optional<DistributionList> distributionList = createParentDistributionList(request, accountId);
                        if (distributionList.isPresent()) {
                            distributionLists = List.of(distributionList.get());
                        }
                    }
                    LOGGER.info("Distribution list already exists for resourceCrn: {}, updating it now!", targetResourceCrnAsString);
                    Optional<DistributionList> resourceDistributionList = Optional.empty();
                    if (!request.parentAndTargetIsTheSame()) {
                        resourceDistributionList = insertorUpdateDistributionListConfig(distributionLists,
                                ListUpdate.of(request, request.getParentResourceCrn(), eventChannelPreferences));
                    }
                    if (environmentListCreation(request, resourceDistributionList, distributionLists)) {
                        return getEnvironmentDistributionList(distributionLists);
                    }
                    return resourceDistributionList.isPresent() && !noParentDistributionList(distributionLists) ?
                            getEnvironmentDistributionList(distributionLists) : resourceDistributionList;
                }
            } catch (Exception e) {
                LOGGER.warn("Error during creating or updating distribution list for resourceCrn: {}", targetResourceCrnAsString, e);
            }
        }
        return Optional.empty();
    }

    private boolean environmentListCreation(
            CreateDistributionListRequest request,
            Optional<DistributionList> resourceDistributionList,
            List<DistributionList> distributionLists
    ) {
        return resourceDistributionList.isEmpty() && !noParentDistributionList(distributionLists) && request.parentAndTargetIsTheSame();
    }

    private Optional<DistributionList> getEnvironmentDistributionList(List<DistributionList> distributionLists) {
        return distributionLists
                .stream()
                .filter(e -> Crn.fromString(e.getResourceCrn()).getService().equals(Crn.Service.ENVIRONMENTS))
                .findFirst();
    }

    private List<DistributionList> queryTargetLists(CreateDistributionListRequest request) {
        return listDistributionListsForResource(request.getTargetResourceCrn());
    }

    private List<DistributionList> queryParentLists(CreateDistributionListRequest request) {
        return listDistributionListsForResource(request.getParentResourceCrn());
    }

    private boolean noParentDistributionList(List<DistributionList> distributionLists) {
        return distributionLists.isEmpty();
    }

    private @NonNull Optional<DistributionList> createParentDistributionList(CreateDistributionListRequest request, String accountId) {
        return createDistributionList(
                accountId,
                request.getParentResourceCrn(),
                request.getParentResourceCrn(),
                request.getParentResourceName(),
                NotificationType.getEventTypeIds(ENVIRONMENT)
                        .stream()
                        .map(id -> new EventChannelPreference(id, Set.of(EMAIL), Set.of(ERROR)))
                        .toList()
        );
    }

    private Optional<DistributionList> insertorUpdateDistributionListConfig(List<DistributionList> existingDistributionLists, ListUpdate update) {
        DistributionList existingDistributionList = existingDistributionLists.getFirst();
        if (updateEnabled(update.actionType(), existingDistributionList)) {
            // The recipients of a user-managed list are never changed, so its owners are not needed.
            Set<String> owners = userManagedList(existingDistributionList) ? Set.of() : getTargetOwnerEmails(update.targetResourceCrn());
            ListChange change = computeChange(existingDistributionList, owners, update);
            if (!change.needed()) {
                return skipUpdate(existingDistributionList, update);
            }
            // Re-read right before writing: the whole list is sent back, so it must not be built from an outdated copy.
            DistributionList current = reloadDistributionList(update.listOwnerCrn(), existingDistributionList);
            ListChange freshChange = current == existingDistributionList ? change : computeChange(current, owners, update);
            return freshChange.needed() ? writeUpdate(current, freshChange, update) : skipUpdate(current, update);
        } else {
            LOGGER.warn("Distribution list with id {} and type {} already exists for resourceCrn: {}, nothing to do for action {}",
                    existingDistributionList.getExternalId(),
                    existingDistributionList.getType(),
                    update.parentResourceCrn(),
                    update.actionType());
        }
        return Optional.empty();
    }

    private ListChange computeChange(DistributionList list, Set<String> owners, ListUpdate update) {
        DistributionListPreferenceMerger.MergeResult merge =
                preferenceMerger.merge(list.getType(), list.getSubscribedEvents(), update.preferences());
        Set<String> recipients = recipients(list, owners, update);
        return new ListChange(merge, recipients, merge.changed() || !recipients.equals(list.getEmailAddresses()));
    }

    private Optional<DistributionList> skipUpdate(DistributionList list, ListUpdate update) {
        LOGGER.debug("Distribution list with id {} for resourceCrn {} already has the requested subscriptions and recipients, skipping update",
                list.getExternalId(), update.targetResourceCrn());
        return Optional.of(list);
    }

    private Optional<DistributionList> writeUpdate(DistributionList list, ListChange change, ListUpdate update) {
        LOGGER.info("Updating distribution list with id {} and type {} for resourceCrn: {}, action: {}, newly subscribed: {}",
                list.getExternalId(), list.getType(), update.targetResourceCrn(), update.actionType(), change.merge().changedEventTypes());
        DistributionList distributionList = updateDistributionList(
                update.parentResourceCrn(),
                update.targetResourceCrn(),
                update.targetResourceName(),
                list,
                change.recipients(),
                channelPreferenceConverter.convert(change.merge().preferences())
        );
        return Optional.ofNullable(distributionList);
    }

    private Set<String> getTargetOwnerEmails(String targetResourceCrn) {
        String accountId = Crn.safeFromString(targetResourceCrn).getAccountId();
        return getEmailList(accountId, getResourceOwners(accountId, targetResourceCrn));
    }

    /**
     * The recipients of a user-managed list belong to the customer, so they are never changed (an owner the customer removed stays
     * removed; a Data Hub notified through a user-managed environment list does not add its owners to it). A system-managed list of
     * the target itself is set to the target's owners, because Cloudbreak is its only editor. A system-managed environment list a Data
     * Hub without its own list notifies through keeps its recipients and also gets the Data Hub owners.
     */
    private Set<String> recipients(DistributionList list, Set<String> owners, ListUpdate update) {
        if (userManagedList(list)) {
            return list.getEmailAddresses();
        }
        if (update.listBelongsToTarget()) {
            return owners;
        }
        Set<String> recipients = new HashSet<>(list.getEmailAddresses());
        recipients.addAll(owners);
        return recipients;
    }

    private DistributionList reloadDistributionList(String listOwnerCrn, DistributionList snapshot) {
        return listDistributionListsForResource(listOwnerCrn).stream()
                .filter(list -> Objects.equals(list.getExternalId(), snapshot.getExternalId()))
                .findFirst()
                .orElseGet(() -> {
                    LOGGER.debug("Distribution list {} not found again for {}, using the snapshot", snapshot.getExternalId(), listOwnerCrn);
                    return snapshot;
                });
    }

    private boolean updateEnabled(DistributionListActionType actionType, DistributionList existingDistributionList) {
        boolean userManagedList = userManagedList(existingDistributionList);
        LOGGER.debug("User managed list: {}, action: {}", userManagedList, actionType);
        return !userManagedList || DistributionListActionType.REGISTRATION.equals(actionType);
    }

    private Optional<DistributionList> createDistributionList(String accountId, String parentResourceCrn,
            String resourceCrnAsString, String resourceName, List<EventChannelPreference> eventChannelPreferences) {
        // This is a security requirement of Notification Service
        Set<String> emailList = getEmailList(accountId, getResourceOwners(accountId, resourceCrnAsString));
        createAccountMetadataForResource(
                resourceCrnAsString,
                emailList);

        DistributionList distributionList = createDistributionList(
                parentResourceCrn,
                resourceCrnAsString,
                resourceName,
                emailList,
                channelPreferenceConverter.convert(eventChannelPreferences));
        return Optional.ofNullable(distributionList);
    }

    private boolean hasDistributionListForResource(List<DistributionList> existingDistributionLists) {
        return CollectionUtils.isNotEmpty(existingDistributionLists);
    }

    private boolean userManagedList(DistributionList existingDistributionList) {
        return DistributionListManagementType.USER_MANAGED.equals(existingDistributionList.getType());
    }

    private List<UserWithResourceRole> getResourceOwners(String accountId, String resourceCrnAsString) {
        // The Owner resource role is assigned to the creator of the resource, so only the creator is notified
        return grpcUmsClient.listUsersWithResourceRoles(
                Set.of(roleCrnGenerator.getBuiltInOwnerResourceRoleCrn(accountId)),
                resourceCrnAsString);
    }

    private Set<String> getEmailList(String accountId, List<UserWithResourceRole> userWithResourceRoles) {
        if (CollectionUtils.isEmpty(userWithResourceRoles)) {
            LOGGER.debug("No users with resource roles found");
            return Set.of();
        }

        List<String> userCrns = userWithResourceRoles.stream()
                .map(UserWithResourceRole::userCrn)
                .toList();

        LOGGER.debug("Fetching user details for {} user CRNs", userCrns.size());
        List<UserManagementProto.User> users = grpcUmsClient.listUsers(accountId, userCrns);

        Set<String> emailList = users.stream()
                .map(UserManagementProto.User::getEmail)
                .collect(Collectors.toSet());
        LOGGER.debug("Extracted email list contains {} emails", emailList.size());
        return emailList;
    }

    public void createAccountMetadataForResource(String resourceCrn, Set<String> emails) {
        if (CollectionUtils.isEmpty(emails)) {
            LOGGER.debug("Email list is empty, skipping account metadata creation for resourceCrn: {}", resourceCrn);
        } else {
            try {
                String accountId = Crn.safeFromString(resourceCrn).getAccountId();
                Set<String> allowedDomains = extractAllowedDomains(emails);
                LOGGER.debug("Ensuring account metadata for accountId: {} with allowed domains: {}", accountId, allowedDomains);
                createAccountMetadata(accountId, List.copyOf(allowedDomains));
            } catch (Exception e) {
                LOGGER.warn("Error during ensuring account metadata for resourceCrn: {}", resourceCrn, e);
            }
        }
    }

    private Set<String> extractAllowedDomains(Set<String> emails) {
        return Optional.ofNullable(emails).orElse(Set.of()).stream()
                .filter(StringUtils::isNotBlank)
                .map(String::trim)
                .map(email -> StringUtils.substringAfter(email, "@"))
                .filter(StringUtils::isNotBlank)
                .map(String::toLowerCase)
                .collect(Collectors.toSet());
    }

    private void createAccountMetadata(String accountId, List<String> allowedDomains) {
        grpcNotificationClient.createOrUpdateAccountMetadata(new CreateOrUpdateAccountMetadataDto(accountId, allowedDomains));
    }

    private DistributionList updateDistributionList(
            String parentResourceCrn,
            String targetResourceCrn,
            String targetResourceName,
            DistributionList existingDistributionList,
            Set<String> emailList,
            List<EventChannelPreferenceDto> eventChannelPreferences
    ) {
        LOGGER.debug("Updating existing distribution list id {} for resourceCrn {}",
                existingDistributionList.getExternalId(), existingDistributionList.getResourceCrn());
        CreateOrUpdateDistributionListRequestDto request = new CreateOrUpdateDistributionListRequestDto();
        request.setResourceCrn(targetResourceCrn);
        request.setResourceName(targetResourceName);
        request.setParentResourceCrn(parentResourceCrn);
        request.setEventChannelPreferences(eventChannelPreferences);
        request.setEmailAddresses(emailList);
        request.setDistributionListId(existingDistributionList.getExternalId());
        request.setDistributionListManagementType(existingDistributionList.getType().name());
        CreateOrUpdateDistributionListResponseDto response = grpcNotificationClient.createOrUpdateDistributionList(request);
        return getList(response, parentResourceCrn, targetResourceName);
    }

    private DistributionList createDistributionList(String parentResourceCrn, String resourceCrn, String resourceName,
                                                    Set<String> emailList, List<EventChannelPreferenceDto> eventChannelPreferences) {
        LOGGER.debug("Creating new distribution list for resourceCrn: {} with {} emails", resourceCrn, emailList.size());
        CreateOrUpdateDistributionListRequestDto request = new CreateOrUpdateDistributionListRequestDto();
        request.setResourceCrn(resourceCrn);
        request.setParentResourceCrn(parentResourceCrn);
        request.setResourceName(resourceName);
        request.setEventChannelPreferences(eventChannelPreferences);
        request.setEmailAddresses(emailList);
        request.setDistributionListManagementType(DistributionListManagementType.USER_MANAGED.name());
        CreateOrUpdateDistributionListResponseDto response = grpcNotificationClient.createOrUpdateDistributionList(request);
        return getList(response, parentResourceCrn, resourceName);
    }

    public void deleteDistributionList(String resourceCrn) {
        LOGGER.debug("Deleting distribution list(s) for resourceCrn: {} ", resourceCrn);
        List<DistributionList> distributionLists = listDistributionListsForResource(resourceCrn);
        for (DistributionList distributionList : distributionLists) {
            Crn crn = Crn.safeFromString(distributionList.getResourceCrn());
            grpcNotificationClient.deleteDistributionList(
                    new DeleteDistributionListRequestDto(distributionList.getExternalId(), crn.getAccountId()));
        }
        LOGGER.debug("Deleted distribution list(s) for resourceCrn: {} ", resourceCrn);
    }

    public List<DistributionList> listDistributionListsForResource(String resourceCrn) {
        List<DistributionList> lists = new ArrayList<>();
        ListDistributionListsRequestDto listRequest = new ListDistributionListsRequestDto(resourceCrn);
        ListDistributionListsResponseDto distributionListsResponse = grpcNotificationClient.listDistributionLists(listRequest);
        LOGGER.debug("Listed {} distribution lists for resourceCrn: {} ", distributionListsResponse.distributionLists().size(), resourceCrn);

        List<DistributionListDetailsDto> distributionLists = distributionListsResponse.distributionLists();
        if (CollectionUtils.isNotEmpty(distributionLists)) {
            for (DistributionListDetailsDto list : distributionLists) {
                DistributionListManagementType type = DistributionListManagementType.valueOf(list.distributionListManagementType());
                DistributionList distributionList = DistributionList.builder()
                        .externalDistributionListId(list.distributionListId())
                        .resourceCrn(list.resourceCrn())
                        .resourceName(list.resourceName())
                        .type(type)
                        .emailAddresses(list.emailAddresses() == null ? Set.of() : new HashSet<>(list.emailAddresses()))
                        .subscribedEvents(channelPreferenceConverter.convertToDomain(list.subscribedEvents()))
                        .build();
                lists.add(distributionList);
            }
        } else {
            LOGGER.debug("No distribution lists returned for resourceCrn {}", resourceCrn);
        }
        return lists;
    }

    private DistributionList getList(CreateOrUpdateDistributionListResponseDto response, String parentResourceName, String resourceName) {
        DistributionListDto details = null;
        if (response != null && CollectionUtils.isNotEmpty(response.distributionLists())) {
            details = Optional.ofNullable(response)
                    .map(CreateOrUpdateDistributionListResponseDto::distributionLists)
                    .map(List::getFirst)
                    .orElse(null);
        }
        if (details != null) {
            DistributionList distributionList = new DistributionList();
            distributionList.setExternalId(details.distributionListId());
            distributionList.setResourceCrn(details.resourceCrn());
            distributionList.setParentResourceCrn(parentResourceName);
            distributionList.setResourceName(resourceName);
            distributionList.setType(DistributionListManagementType.USER_MANAGED);
            return distributionList;
        } else {
            LOGGER.warn("No distribution list details found in the response");
            return null;
        }
    }

    /**
     * @param listOwnerCrn the resource CRN the existing distribution lists were listed for
     */
    private record ListUpdate(
            String listOwnerCrn,
            String parentResourceCrn,
            String targetResourceCrn,
            String targetResourceName,
            List<EventChannelPreference> preferences,
            DistributionListActionType actionType) {

        static ListUpdate of(CreateDistributionListRequest request, String listOwnerCrn, List<EventChannelPreference> preferences) {
            return new ListUpdate(listOwnerCrn, request.getParentResourceCrn(), request.getTargetResourceCrn(), request.getTargetResourceName(),
                    preferences, request.getActionType());
        }

        boolean listBelongsToTarget() {
            return Objects.equals(listOwnerCrn, targetResourceCrn);
        }
    }

    private record ListChange(DistributionListPreferenceMerger.MergeResult merge, Set<String> recipients, boolean needed) {
    }
}
