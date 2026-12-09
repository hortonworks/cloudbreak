package com.sequenceiq.notification.sender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.cloudera.thunderhead.service.usermanagement.UserManagementProto;
import com.sequenceiq.cloudbreak.auth.altus.GrpcUmsClient;
import com.sequenceiq.cloudbreak.auth.altus.model.UserWithResourceRole;
import com.sequenceiq.cloudbreak.auth.altus.service.RoleCrnGenerator;
import com.sequenceiq.cloudbreak.auth.crn.Crn;
import com.sequenceiq.cloudbreak.notification.client.GrpcNotificationClient;
import com.sequenceiq.cloudbreak.notification.client.dto.ChannelTypeDto;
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
import com.sequenceiq.notification.sender.converter.NotificationSeverityConverter;
import com.sequenceiq.notification.sender.dto.CreateDistributionListRequest;

@ExtendWith(MockitoExtension.class)
class DistributionListManagementServiceTest {

    private static final String ACCOUNT_ID = "acc123";

    private static final String RESOURCE_CRN = "crn:cdp:environments:us-west-1:" + ACCOUNT_ID + ":environment:env123";

    private static final String RESOURCE_CRN_A = "crn:cdp:environments:us-west-1:" + ACCOUNT_ID + ":environment:envA";

    private static final String RESOURCE_CRN_B = "crn:cdp:environments:us-west-1:" + ACCOUNT_ID + ":environment:envB";

    private static final String RESOURCE_NAME = "envName";

    @Mock
    private NotificationConfig notificationConfig;

    @Mock
    private GrpcNotificationClient grpcNotificationClient;

    @Mock
    private GrpcUmsClient grpcUmsClient;

    @Mock
    private RoleCrnGenerator roleCrnGenerator;

    @Mock
    private EventChannelPreferenceToEventChannelPreferenceDtoConverter channelPreferenceConverter;

    private DistributionListManagementService underTest;

    private EventChannelPreferenceDto samplePreferenceDto;

    private EventChannelPreference samplePreference;

    @BeforeEach
    void setUp() {
        underTest = new DistributionListManagementService(grpcNotificationClient, grpcUmsClient, roleCrnGenerator, notificationConfig,
                channelPreferenceConverter, new DistributionListPreferenceMerger());
        // convertToDomain runs for real on the mocked converter, so it needs its severity parser
        ReflectionTestUtils.setField(channelPreferenceConverter, "notificationSeverityConverter", new NotificationSeverityConverter());
        samplePreferenceDto = new EventChannelPreferenceDto("EVENT_TYPE", Set.of(), Set.of(NotificationSeverity.INFO.name()));
        samplePreference = new EventChannelPreference("EVENT_TYPE", Set.of(ChannelType.EMAIL), Set.of(NotificationSeverity.INFO));
    }

    private UserWithResourceRole userWithEmail(String email) {
        String userCrn = "crn:cdp:iam:us-west-1:" + ACCOUNT_ID + ":user:user1";
        return new UserWithResourceRole(userCrn, "roleCrn");
    }

    private UserManagementProto.User userProtoWithEmail(String email) {
        return UserManagementProto.User.newBuilder()
                .setEmail(email)
                .setCrn("crn:cdp:iam:us-west-1:" + ACCOUNT_ID + ":user:user1")
                .build();
    }

    @Test
    void createOrUpdateListWhenNotificationsDisabledReturnsNull() {
        when(notificationConfig.isEnabled(Crn.fromString(RESOURCE_CRN))).thenReturn(false);
        CreateDistributionListRequest request = new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(RESOURCE_CRN)
                .withTargetResourceCrn(RESOURCE_CRN)
                .withTargetResourceName(RESOURCE_NAME)
                .withEventChannelPreferences(List.of(samplePreference))
                .build();
        Optional<DistributionList> result = underTest.createOrUpdateList(request);
        assertTrue(result.isEmpty());
        verify(notificationConfig).isEnabled(any(Crn.class));
        verifyNoMoreInteractions(grpcNotificationClient, grpcUmsClient, roleCrnGenerator);
    }

    @Test
    void createOrUpdateListWhenExistingNonUserManagedUpdatesAndReturnsDistributionList() {
        when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        when(roleCrnGenerator.getBuiltInOwnerResourceRoleCrn(ACCOUNT_ID)).thenReturn("ownerRoleCrn");
        when(grpcUmsClient.listUsersWithResourceRoles(eq(Set.of("ownerRoleCrn")), eq(RESOURCE_CRN))).thenReturn(List.of(userWithEmail("user1@example.com")));
        when(grpcUmsClient.listUsers(eq(ACCOUNT_ID), any())).thenReturn(List.of(userProtoWithEmail("user1@example.com")));
        when(channelPreferenceConverter.convert(List.of(samplePreference))).thenReturn(List.of(samplePreferenceDto));
        DistributionListDetailsDto existingDto = new DistributionListDetailsDto(
                "dl-1",
                RESOURCE_CRN,
                RESOURCE_NAME,
                null,
                Set.of("slack-1"),
                DistributionListManagementType.SYSTEM_MANAGED.name(),
                List.of(),
                List.of()
        );
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of(existingDto)));
        DistributionListDto responseDto = new DistributionListDto("dl-1", RESOURCE_CRN);
        when(grpcNotificationClient.createOrUpdateDistributionList(any(CreateOrUpdateDistributionListRequestDto.class)))
                .thenReturn(new CreateOrUpdateDistributionListResponseDto(List.of(responseDto)));

        CreateDistributionListRequest request = new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(RESOURCE_CRN)
                .withTargetResourceCrn(RESOURCE_CRN)
                .withTargetResourceName(RESOURCE_NAME)
                .withEventChannelPreferences(List.of(samplePreference))
                .build();
        Optional<DistributionList> result = underTest.createOrUpdateList(request);

        assertTrue(result.isPresent());
        assertEquals("dl-1", result.get().getExternalId());
        assertEquals(RESOURCE_CRN, result.get().getResourceCrn());
        verify(grpcNotificationClient).createOrUpdateDistributionList(any(CreateOrUpdateDistributionListRequestDto.class));
    }

    @Test
    void createOrUpdateListWhenExistingUserManagedWithRegistrationUpdates() {
        when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        when(channelPreferenceConverter.convert(List.of(samplePreference))).thenReturn(List.of(samplePreferenceDto));
        DistributionListDetailsDto existingDto = new DistributionListDetailsDto(
                "dl-2",
                RESOURCE_CRN,
                RESOURCE_NAME,
                null,
                Set.of("slack-1"),
                DistributionListManagementType.USER_MANAGED.name(),
                List.of(),
                List.of()
        );
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of(existingDto)));
        DistributionListDto responseDto = new DistributionListDto("dl-2", RESOURCE_CRN);
        when(grpcNotificationClient.createOrUpdateDistributionList(any(CreateOrUpdateDistributionListRequestDto.class)))
                .thenReturn(new CreateOrUpdateDistributionListResponseDto(List.of(responseDto)));

        CreateDistributionListRequest request = new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(RESOURCE_CRN)
                .withTargetResourceCrn(RESOURCE_CRN)
                .withTargetResourceName(RESOURCE_NAME)
                .withEventChannelPreferences(List.of(samplePreference))
                .build();
        Optional<DistributionList> result = underTest.createOrUpdateList(request);
        assertTrue(result.isPresent());
        assertEquals("dl-2", result.get().getExternalId());
        verify(grpcNotificationClient).createOrUpdateDistributionList(any(CreateOrUpdateDistributionListRequestDto.class));
    }

    @Test
    void createOrUpdateListWhenNoExistingCreatesAndReturnsDistributionList() {
        when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        when(roleCrnGenerator.getBuiltInOwnerResourceRoleCrn(ACCOUNT_ID)).thenReturn("ownerRoleCrn");
        when(grpcUmsClient.listUsersWithResourceRoles(eq(Set.of("ownerRoleCrn")), eq(RESOURCE_CRN))).thenReturn(List.of(userWithEmail("user1@example.com"),
                userWithEmail("user1@example.com")));
        when(grpcUmsClient.listUsers(eq(ACCOUNT_ID), any())).thenReturn(List.of(userProtoWithEmail("user1@example.com")));
        when(channelPreferenceConverter.convert(any(List.class))).thenReturn(List.of(samplePreferenceDto));
        // First call: list for target (empty), second call: list for parent (also empty)
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of()));
        DistributionListDto responseDto = new DistributionListDto("dl-new", RESOURCE_CRN);
        // First call: create parent distribution list, second call: insertDistributionListConfig
        when(grpcNotificationClient.createOrUpdateDistributionList(any(CreateOrUpdateDistributionListRequestDto.class)))
                .thenReturn(new CreateOrUpdateDistributionListResponseDto(List.of(responseDto)));

        CreateDistributionListRequest request = new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(RESOURCE_CRN)
                .withParentResourceName(RESOURCE_NAME)
                .withTargetResourceCrn(RESOURCE_CRN)
                .withTargetResourceName(RESOURCE_NAME)
                .withEventChannelPreferences(List.of(samplePreference))
                .build();
        Optional<DistributionList> result = underTest.createOrUpdateList(request);
        assertTrue(result.isPresent());
        assertEquals("dl-new", result.get().getExternalId());
    }

    @Test
    void createOrUpdateListWhenExceptionReturnsNull() {
        when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of()));
        doThrow(new RuntimeException("boom")).when(roleCrnGenerator).getBuiltInOwnerResourceRoleCrn(ACCOUNT_ID);
        CreateDistributionListRequest request = new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(RESOURCE_CRN)
                .withTargetResourceCrn(RESOURCE_CRN)
                .withTargetResourceName(RESOURCE_NAME)
                .withEventChannelPreferences(List.of(samplePreference))
                .build();
        Optional<DistributionList> result = underTest.createOrUpdateList(request);
        assertTrue(result.isEmpty());
    }

    @Test
    void createOrUpdateListUpdateResponseEmptyReturnsNull() {
        when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        when(roleCrnGenerator.getBuiltInOwnerResourceRoleCrn(ACCOUNT_ID)).thenReturn("ownerRoleCrn");
        when(grpcUmsClient.listUsersWithResourceRoles(eq(Set.of("ownerRoleCrn")), eq(RESOURCE_CRN))).thenReturn(List.of(userWithEmail("user1@example.com")));
        when(grpcUmsClient.listUsers(eq(ACCOUNT_ID), any())).thenReturn(List.of(userProtoWithEmail("user1@example.com")));
        when(channelPreferenceConverter.convert(List.of(samplePreference))).thenReturn(List.of(samplePreferenceDto));
        DistributionListDetailsDto existingDto = new DistributionListDetailsDto(
                "dl-x",
                RESOURCE_CRN,
                RESOURCE_NAME,
                null,
                Set.of("slack-1"),
                DistributionListManagementType.SYSTEM_MANAGED.name(),
                List.of(),
                List.of()
        );
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of(existingDto)));
        when(grpcNotificationClient.createOrUpdateDistributionList(any(CreateOrUpdateDistributionListRequestDto.class)))
                .thenReturn(new CreateOrUpdateDistributionListResponseDto(List.of()));

        CreateDistributionListRequest request = new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(RESOURCE_CRN)
                .withTargetResourceCrn(RESOURCE_CRN)
                .withTargetResourceName(RESOURCE_NAME)
                .withEventChannelPreferences(List.of(samplePreference))
                .build();
        Optional<DistributionList> result = underTest.createOrUpdateList(request);
        assertTrue(result.isEmpty());
    }

    @Test
    void createOrUpdateListCreateResponseEmptyReturnsNull() {
        when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        when(roleCrnGenerator.getBuiltInOwnerResourceRoleCrn(ACCOUNT_ID)).thenReturn("ownerRoleCrn");
        when(grpcUmsClient.listUsersWithResourceRoles(eq(Set.of("ownerRoleCrn")), eq(RESOURCE_CRN))).thenReturn(List.of(userWithEmail("user1@example.com")));
        when(grpcUmsClient.listUsers(eq(ACCOUNT_ID), any())).thenReturn(List.of(userProtoWithEmail("user1@example.com")));
        when(channelPreferenceConverter.convert(List.of(samplePreference))).thenReturn(List.of(samplePreferenceDto));
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of()));
        when(grpcNotificationClient.createOrUpdateDistributionList(any(CreateOrUpdateDistributionListRequestDto.class)))
                .thenReturn(new CreateOrUpdateDistributionListResponseDto(List.of()));

        CreateDistributionListRequest request = new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(RESOURCE_CRN)
                .withTargetResourceCrn(RESOURCE_CRN)
                .withTargetResourceName(RESOURCE_NAME)
                .withEventChannelPreferences(List.of(samplePreference))
                .build();
        Optional<DistributionList> result = underTest.createOrUpdateList(request);
        assertTrue(result.isEmpty());
    }

    @Test
    void createOrUpdateListUpdateResponseNullReturnsNull() {
        when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        when(roleCrnGenerator.getBuiltInOwnerResourceRoleCrn(ACCOUNT_ID)).thenReturn("ownerRoleCrn");
        when(grpcUmsClient.listUsersWithResourceRoles(eq(Set.of("ownerRoleCrn")), eq(RESOURCE_CRN))).thenReturn(List.of(userWithEmail("user1@example.com")));
        when(grpcUmsClient.listUsers(eq(ACCOUNT_ID), any())).thenReturn(List.of(userProtoWithEmail("user1@example.com")));
        when(channelPreferenceConverter.convert(List.of(samplePreference))).thenReturn(List.of(samplePreferenceDto));
        DistributionListDetailsDto existingDto = new DistributionListDetailsDto(
                "dl-null",
                RESOURCE_CRN,
                RESOURCE_NAME,
                null,
                Set.of("slack-1"),
                DistributionListManagementType.SYSTEM_MANAGED.name(),
                List.of(),
                List.of()
        );
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of(existingDto)));
        // response null
        when(grpcNotificationClient.createOrUpdateDistributionList(any(CreateOrUpdateDistributionListRequestDto.class))).thenReturn(null);

        CreateDistributionListRequest request = new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(RESOURCE_CRN)
                .withTargetResourceCrn(RESOURCE_CRN)
                .withTargetResourceName(RESOURCE_NAME)
                .withEventChannelPreferences(List.of(samplePreference))
                .build();
        Optional<DistributionList> result = underTest.createOrUpdateList(request);
        assertTrue(result.isEmpty());
    }

    @Test
    void createOrUpdateListCreateResponseNullListReturnsNull() {
        when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        when(roleCrnGenerator.getBuiltInOwnerResourceRoleCrn(ACCOUNT_ID)).thenReturn("ownerRoleCrn");
        when(grpcUmsClient.listUsersWithResourceRoles(eq(Set.of("ownerRoleCrn")), eq(RESOURCE_CRN))).thenReturn(List.of(userWithEmail("user1@example.com")));
        when(grpcUmsClient.listUsers(eq(ACCOUNT_ID), any())).thenReturn(List.of(userProtoWithEmail("user1@example.com")));
        when(channelPreferenceConverter.convert(List.of(samplePreference))).thenReturn(List.of(samplePreferenceDto));
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of()));
        // distributionLists null
        CreateOrUpdateDistributionListResponseDto response = new CreateOrUpdateDistributionListResponseDto(null);
        when(grpcNotificationClient.createOrUpdateDistributionList(any(CreateOrUpdateDistributionListRequestDto.class))).thenReturn(response);

        CreateDistributionListRequest request = new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(RESOURCE_CRN)
                .withTargetResourceCrn(RESOURCE_CRN)
                .withTargetResourceName(RESOURCE_NAME)
                .withEventChannelPreferences(List.of(samplePreference))
                .build();
        Optional<DistributionList> result = underTest.createOrUpdateList(request);
        assertTrue(result.isEmpty());
    }

    @Test
    void createOrUpdateListsAggregatesResultsNotIncludingNull() {
        // Two parent==target requests with distinct env CRNs: CRN_A yields a present environment list,
        // CRN_B's parent create returns nothing so its result is absent and must be filtered out.
        when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        when(roleCrnGenerator.getBuiltInOwnerResourceRoleCrn(ACCOUNT_ID)).thenReturn("ownerRoleCrn");
        when(grpcUmsClient.listUsersWithResourceRoles(eq(Set.of("ownerRoleCrn")), any())).thenReturn(List.of(userWithEmail("user1@example.com")));
        when(grpcUmsClient.listUsers(eq(ACCOUNT_ID), any())).thenReturn(List.of(userProtoWithEmail("user1@example.com")));
        when(channelPreferenceConverter.convert(any(List.class))).thenReturn(List.of(samplePreferenceDto));
        // All list calls return empty (no existing distribution lists)
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of()));
        // CRN_A parent create succeeds, CRN_B parent create returns an empty list -> absent result
        when(grpcNotificationClient.createOrUpdateDistributionList(argThat(req -> req != null && RESOURCE_CRN_A.equals(req.getResourceCrn()))))
                .thenReturn(new CreateOrUpdateDistributionListResponseDto(List.of(new DistributionListDto("dl-a", RESOURCE_CRN_A))));
        when(grpcNotificationClient.createOrUpdateDistributionList(argThat(req -> req != null && RESOURCE_CRN_B.equals(req.getResourceCrn()))))
                .thenReturn(new CreateOrUpdateDistributionListResponseDto(List.of()));

        CreateDistributionListRequest req1 = new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(RESOURCE_CRN_A)
                .withParentResourceName(RESOURCE_NAME)
                .withTargetResourceCrn(RESOURCE_CRN_A)
                .withTargetResourceName(RESOURCE_NAME + "1")
                .withEventChannelPreferences(List.of(samplePreference))
                .build();
        CreateDistributionListRequest req2 = new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(RESOURCE_CRN_B)
                .withParentResourceName(RESOURCE_NAME)
                .withTargetResourceCrn(RESOURCE_CRN_B)
                .withTargetResourceName(RESOURCE_NAME + "2")
                .withEventChannelPreferences(List.of(samplePreference))
                .build();
        List<DistributionList> results = underTest.createOrUpdateLists(Set.of(req1, req2));
        assertEquals(1, results.size());
        assertTrue(results.stream().anyMatch(dl -> dl != null && "dl-a".equals(dl.getExternalId())));
    }

    @Test
    void createOrUpdateListWhenParentEqualsTargetAndParentListExistsReturnsEnvironmentListWithoutUpsert() {
        // No distribution list for the target, but the parent list already exists and parent == target:
        // the redundant target upsert must be skipped and the existing environment list returned.
        when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        DistributionListDetailsDto parentDto = new DistributionListDetailsDto(
                "parent-dl",
                RESOURCE_CRN,
                RESOURCE_NAME,
                null,
                Set.of("slack-1"),
                DistributionListManagementType.SYSTEM_MANAGED.name(),
                List.of(),
                List.of()
        );
        // First list call (target) empty, second list call (parent) returns the existing environment list
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of()))
                .thenReturn(new ListDistributionListsResponseDto(List.of(parentDto)));

        CreateDistributionListRequest request = new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(RESOURCE_CRN)
                .withParentResourceName(RESOURCE_NAME)
                .withTargetResourceCrn(RESOURCE_CRN)
                .withTargetResourceName(RESOURCE_NAME)
                .withEventChannelPreferences(List.of(samplePreference))
                .build();
        Optional<DistributionList> result = underTest.createOrUpdateList(request);

        assertTrue(result.isPresent());
        assertEquals("parent-dl", result.get().getExternalId());
        assertEquals(RESOURCE_CRN, result.get().getResourceCrn());
        verify(grpcNotificationClient, never()).createOrUpdateDistributionList(any(CreateOrUpdateDistributionListRequestDto.class));
    }

    @Test
    void createOrUpdateListWhenParentDiffersFromTargetRunsTargetUpsert() {
        // Distinct parent and target CRNs: the parent list already exists, so the target upsert path runs.
        when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        when(roleCrnGenerator.getBuiltInOwnerResourceRoleCrn(ACCOUNT_ID)).thenReturn("ownerRoleCrn");
        when(grpcUmsClient.listUsersWithResourceRoles(eq(Set.of("ownerRoleCrn")), eq(RESOURCE_CRN_B))).thenReturn(List.of(userWithEmail("user1@example.com")));
        when(grpcUmsClient.listUsers(eq(ACCOUNT_ID), any())).thenReturn(List.of(userProtoWithEmail("user1@example.com")));
        when(channelPreferenceConverter.convert(List.of(samplePreference))).thenReturn(List.of(samplePreferenceDto));
        DistributionListDetailsDto parentDto = new DistributionListDetailsDto(
                "parent-dl",
                RESOURCE_CRN_A,
                RESOURCE_NAME,
                null,
                Set.of("slack-1"),
                DistributionListManagementType.SYSTEM_MANAGED.name(),
                List.of(),
                List.of()
        );
        // First list call (target CRN_B) empty, second (parent CRN_A) returns the existing environment list
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of()))
                .thenReturn(new ListDistributionListsResponseDto(List.of(parentDto)));
        when(grpcNotificationClient.createOrUpdateDistributionList(any(CreateOrUpdateDistributionListRequestDto.class)))
                .thenReturn(new CreateOrUpdateDistributionListResponseDto(List.of(new DistributionListDto("dl-target", RESOURCE_CRN_A))));

        CreateDistributionListRequest request = new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(RESOURCE_CRN_A)
                .withParentResourceName(RESOURCE_NAME)
                .withTargetResourceCrn(RESOURCE_CRN_B)
                .withTargetResourceName(RESOURCE_NAME)
                .withEventChannelPreferences(List.of(samplePreference))
                .build();
        Optional<DistributionList> result = underTest.createOrUpdateList(request);

        assertTrue(result.isPresent());
        verify(grpcNotificationClient).createOrUpdateDistributionList(any(CreateOrUpdateDistributionListRequestDto.class));
    }

    @Test
    void createAccountMetadataForResourceWithEmailsCallsClientWithAllowedDomains() {
        Set<String> emails = new LinkedHashSet<>();
        emails.add("User1@Example.com");
        emails.add(null);
        emails.add("invalidEmail");
        emails.add(" user2@Other.com ");
        emails.add("noAt@");
        emails.add("x@y");
        ArgumentCaptor<CreateOrUpdateAccountMetadataDto> captor = ArgumentCaptor.forClass(CreateOrUpdateAccountMetadataDto.class);

        underTest.createAccountMetadataForResource(RESOURCE_CRN, emails);

        verify(grpcNotificationClient).createOrUpdateAccountMetadata(captor.capture());
        CreateOrUpdateAccountMetadataDto dto = captor.getValue();
        assertEquals(ACCOUNT_ID, dto.accountId());
        assertEquals(Set.of("example.com", "other.com", "y"), Set.copyOf(dto.allowedDomains()));
    }

    @Test
    void createAccountMetadataForResourceWithEmptyEmailsSkipsClient() {
        underTest.createAccountMetadataForResource(RESOURCE_CRN, Set.of());
        verify(grpcNotificationClient, never()).createOrUpdateAccountMetadata(any());
    }

    @Test
    void createAccountMetadataForResourceExceptionIsCaught() {
        Set<String> emails = Set.of("user@example.com");
        doThrow(new RuntimeException("failure")).when(grpcNotificationClient).createOrUpdateAccountMetadata(any(CreateOrUpdateAccountMetadataDto.class));
        // Should swallow exception
        underTest.createAccountMetadataForResource(RESOURCE_CRN, emails);
        verify(grpcNotificationClient).createOrUpdateAccountMetadata(any());
    }

    @Test
    void listDistributionListsForResourceReturnsMappedDomainObjects() {
        DistributionListDetailsDto d1 = new DistributionListDetailsDto(
                "id1",
                RESOURCE_CRN,
                RESOURCE_NAME,
                null,
                Set.of("slack-1"),
                DistributionListManagementType.USER_MANAGED.name(),
                List.of(),
                List.of()
        );
        DistributionListDetailsDto d2 = new DistributionListDetailsDto(
                "id2",
                RESOURCE_CRN,
                RESOURCE_NAME,
                null,
                Set.of("slack-1"),
                DistributionListManagementType.SYSTEM_MANAGED.name(),
                List.of(),
                List.of()
        );
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of(d1, d2)));

        List<DistributionList> result = underTest.listDistributionListsForResource(RESOURCE_CRN);
        assertEquals(2, result.size());
        assertTrue(result.stream().anyMatch(dl -> "id1".equals(dl.getExternalId())
                && dl.getType() == DistributionListManagementType.USER_MANAGED));
        assertTrue(result.stream().anyMatch(dl -> "id2".equals(dl.getExternalId())
                && dl.getType() == DistributionListManagementType.SYSTEM_MANAGED));
    }

    @Test
    void listDistributionListsForResourceReturnsEmptyListWhenNoDistributionLists() {
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of()));
        List<DistributionList> result = underTest.listDistributionListsForResource(RESOURCE_CRN);
        assertTrue(result.isEmpty());
    }

    @Test
    void deleteDistributionListDeletesEach() {
        DistributionListDetailsDto d1 = new DistributionListDetailsDto(
                "del1",
                RESOURCE_CRN,
                RESOURCE_NAME,
                null,
                Set.of("slack-1"),
                DistributionListManagementType.USER_MANAGED.name(),
                List.of(),
                List.of()
        );
        DistributionListDetailsDto d2 = new DistributionListDetailsDto(
                "del2",
                RESOURCE_CRN,
                RESOURCE_NAME,
                null,
                Set.of("slack-1"),
                DistributionListManagementType.SYSTEM_MANAGED.name(),
                List.of(),
                List.of()
        );
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of(d1, d2)));
        doNothing().when(grpcNotificationClient).deleteDistributionList(any(DeleteDistributionListRequestDto.class));

        underTest.deleteDistributionList(RESOURCE_CRN);

        verify(grpcNotificationClient, times(2)).deleteDistributionList(any(DeleteDistributionListRequestDto.class));
        verify(grpcNotificationClient).deleteDistributionList(argThat(req -> "del1".equals(req.distributionListId())));
        verify(grpcNotificationClient).deleteDistributionList(argThat(req -> "del2".equals(req.distributionListId())));
    }

    @Test
    void registeringErrorAfterInfoOnSystemManagedListKeepsBothSeverities() {
        stubOwnerEmails(RESOURCE_CRN, "user1@example.com");
        stubExistingList("dl-sys", DistributionListManagementType.SYSTEM_MANAGED, List.of("user1@example.com"),
                new EventChannelPreferenceDto("EVENT_TYPE", Set.of(ChannelTypeDto.EMAIL), Set.of("INFO")));
        stubUpdateResponse("dl-sys");

        underTest.createOrUpdateList(request(preference("EVENT_TYPE", NotificationSeverity.ERROR), DistributionListActionType.REGISTRATION));

        assertEquals(List.of(preference("EVENT_TYPE", NotificationSeverity.INFO, NotificationSeverity.ERROR)), sentPreferences());
    }

    @Test
    void registrationAddsNewEventToUserManagedListAndKeepsItsSubscriptions() {
        stubExistingList("dl-user", DistributionListManagementType.USER_MANAGED, List.of("user1@example.com"),
                new EventChannelPreferenceDto("STACK_EVENT", Set.of(ChannelTypeDto.EMAIL), Set.of("ERROR")));
        stubUpdateResponse("dl-user");

        underTest.createOrUpdateList(request(preference("MAINTENANCE_EVENT", NotificationSeverity.INFO), DistributionListActionType.REGISTRATION));

        assertEquals(List.of(preference("STACK_EVENT", NotificationSeverity.ERROR), preference("MAINTENANCE_EVENT", NotificationSeverity.INFO)),
                sentPreferences());
    }

    @Test
    void userManagedListRecipientsAreNeverChangedAndOwnersAreNotLookedUp() {
        stubExistingList("dl-user", DistributionListManagementType.USER_MANAGED, List.of("customer@example.com"),
                new EventChannelPreferenceDto("STACK_EVENT", Set.of(ChannelTypeDto.EMAIL), Set.of("ERROR")));

        underTest.createOrUpdateList(request(preference("STACK_EVENT", NotificationSeverity.ERROR), DistributionListActionType.REGISTRATION));

        verify(grpcNotificationClient, never()).createOrUpdateDistributionList(any());
        verifyNoInteractions(grpcUmsClient);
    }

    @Test
    void systemManagedListRecipientsAreTheResourceOwners() {
        stubOwnerEmails(RESOURCE_CRN, "new-owner@example.com");
        stubExistingList("dl-sys", DistributionListManagementType.SYSTEM_MANAGED, List.of("old-owner@example.com"),
                new EventChannelPreferenceDto("STACK_EVENT", Set.of(ChannelTypeDto.EMAIL), Set.of("ERROR")));
        stubUpdateResponse("dl-sys");

        underTest.createOrUpdateList(request(preference("STACK_EVENT", NotificationSeverity.ERROR), DistributionListActionType.REGISTRATION));

        ArgumentCaptor<CreateOrUpdateDistributionListRequestDto> captor = ArgumentCaptor.forClass(CreateOrUpdateDistributionListRequestDto.class);
        verify(grpcNotificationClient).createOrUpdateDistributionList(captor.capture());
        assertEquals(Set.of("new-owner@example.com"), captor.getValue().getEmailAddresses());
    }

    @Test
    void userManagedListKeepsTheCustomersSeveritiesForAKnownEventType() {
        stubExistingList("dl-user", DistributionListManagementType.USER_MANAGED, List.of("customer@example.com"),
                new EventChannelPreferenceDto("STACK_EVENT", Set.of(ChannelTypeDto.EMAIL), Set.of("ERROR")));

        underTest.createOrUpdateList(request(preference("STACK_EVENT", NotificationSeverity.INFO), DistributionListActionType.REGISTRATION));

        verify(grpcNotificationClient, never()).createOrUpdateDistributionList(any());
    }

    @Test
    void writeMergesIntoTheListReReadBeforeWriting() {
        when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        when(channelPreferenceConverter.convertToDomain(any(List.class))).thenCallRealMethod();
        when(channelPreferenceConverter.convertToDomain(any(EventChannelPreferenceDto.class))).thenCallRealMethod();
        when(channelPreferenceConverter.convert(any(List.class))).thenReturn(List.of(samplePreferenceDto));
        DistributionListDetailsDto fresh = new DistributionListDetailsDto("dl-user", RESOURCE_CRN, RESOURCE_NAME, null, Set.of(),
                DistributionListManagementType.USER_MANAGED.name(), List.of("user1@example.com"),
                List.of(new EventChannelPreferenceDto("ADDED_CONCURRENTLY", Set.of(ChannelTypeDto.EMAIL), Set.of("INFO"))));
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of(existingDto("dl-user"))))
                .thenReturn(new ListDistributionListsResponseDto(List.of(fresh)));
        stubUpdateResponse("dl-user");

        underTest.createOrUpdateList(request(preference("MAINTENANCE_EVENT", NotificationSeverity.INFO), DistributionListActionType.REGISTRATION));

        verify(grpcNotificationClient, times(2)).listDistributionLists(any());
        assertEquals(List.of(preference("ADDED_CONCURRENTLY", NotificationSeverity.INFO), preference("MAINTENANCE_EVENT", NotificationSeverity.INFO)),
                sentPreferences());
    }

    @Test
    void recipientOnlyUpdateOfSystemManagedListReReadsTheListBeforeWriting() {
        stubOwnerEmails(RESOURCE_CRN, "new-owner@example.com");
        when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        when(channelPreferenceConverter.convertToDomain(any(List.class))).thenCallRealMethod();
        when(channelPreferenceConverter.convertToDomain(any(EventChannelPreferenceDto.class))).thenCallRealMethod();
        when(channelPreferenceConverter.convert(any(List.class))).thenReturn(List.of(samplePreferenceDto));
        DistributionListDetailsDto snapshot = new DistributionListDetailsDto("dl-sys", RESOURCE_CRN, RESOURCE_NAME, null, Set.of(),
                DistributionListManagementType.SYSTEM_MANAGED.name(), List.of("old-owner@example.com"),
                List.of(new EventChannelPreferenceDto("EVENT_TYPE", Set.of(ChannelTypeDto.EMAIL), Set.of("INFO"))));
        DistributionListDetailsDto fresh = new DistributionListDetailsDto("dl-sys", RESOURCE_CRN, RESOURCE_NAME, null, Set.of(),
                DistributionListManagementType.SYSTEM_MANAGED.name(), List.of("old-owner@example.com"),
                List.of(new EventChannelPreferenceDto("EVENT_TYPE", Set.of(ChannelTypeDto.EMAIL), Set.of("INFO")),
                        new EventChannelPreferenceDto("ADDED_CONCURRENTLY", Set.of(ChannelTypeDto.EMAIL), Set.of("INFO"))));
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of(snapshot)))
                .thenReturn(new ListDistributionListsResponseDto(List.of(fresh)));
        stubUpdateResponse("dl-sys");

        underTest.createOrUpdateList(request(preference("EVENT_TYPE", NotificationSeverity.INFO), DistributionListActionType.REGISTRATION));

        assertEquals(List.of(preference("EVENT_TYPE", NotificationSeverity.INFO), preference("ADDED_CONCURRENTLY", NotificationSeverity.INFO)),
                sentPreferences());
        ArgumentCaptor<CreateOrUpdateDistributionListRequestDto> captor = ArgumentCaptor.forClass(CreateOrUpdateDistributionListRequestDto.class);
        verify(grpcNotificationClient).createOrUpdateDistributionList(captor.capture());
        assertEquals(Set.of("new-owner@example.com"), captor.getValue().getEmailAddresses());
    }

    @Test
    void unchangedListIsNotReRead() {
        stubExistingList("dl-user", DistributionListManagementType.USER_MANAGED, List.of("user1@example.com"),
                new EventChannelPreferenceDto("EVENT_TYPE", Set.of(ChannelTypeDto.EMAIL), Set.of("INFO")));

        underTest.createOrUpdateList(request(preference("EVENT_TYPE", NotificationSeverity.INFO), DistributionListActionType.REGISTRATION));

        verify(grpcNotificationClient, times(1)).listDistributionLists(any());
        verify(grpcNotificationClient, never()).createOrUpdateDistributionList(any());
    }

    @Test
    void userManagedEnvironmentListReachedThroughDataHubGainsTheNewEventTypeButKeepsItsRecipients() {
        String datahubCrn = "crn:cdp:datahub:us-west-1:" + ACCOUNT_ID + ":cluster:dh1";
        when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        when(channelPreferenceConverter.convertToDomain(any(List.class))).thenCallRealMethod();
        when(channelPreferenceConverter.convert(any(List.class))).thenReturn(List.of(samplePreferenceDto));
        DistributionListDetailsDto envList = new DistributionListDetailsDto("env-dl", RESOURCE_CRN, RESOURCE_NAME, null, Set.of(),
                DistributionListManagementType.USER_MANAGED.name(), List.of("env-owner@example.com"), List.of());
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of()))
                .thenReturn(new ListDistributionListsResponseDto(List.of(envList)));
        stubUpdateResponse("env-dl");

        underTest.createOrUpdateList(new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(RESOURCE_CRN)
                .withParentResourceName(RESOURCE_NAME)
                .withTargetResourceCrn(datahubCrn)
                .withTargetResourceName("dh1")
                .withEventChannelPreferences(List.of(samplePreference))
                .build());

        ArgumentCaptor<CreateOrUpdateDistributionListRequestDto> captor = ArgumentCaptor.forClass(CreateOrUpdateDistributionListRequestDto.class);
        verify(grpcNotificationClient).createOrUpdateDistributionList(captor.capture());
        assertEquals(Set.of("env-owner@example.com"), captor.getValue().getEmailAddresses());
        verifyNoInteractions(grpcUmsClient);
    }

    @Test
    void systemManagedEnvironmentListReachedThroughDataHubKeepsItsRecipients() {
        String datahubCrn = "crn:cdp:datahub:us-west-1:" + ACCOUNT_ID + ":cluster:dh1";
        stubOwnerEmails(datahubCrn, "dh-owner@example.com");
        when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        when(channelPreferenceConverter.convertToDomain(any(List.class))).thenCallRealMethod();
        when(channelPreferenceConverter.convert(any(List.class))).thenReturn(List.of(samplePreferenceDto));
        DistributionListDetailsDto envList = new DistributionListDetailsDto("env-dl", RESOURCE_CRN, RESOURCE_NAME, null, Set.of(),
                DistributionListManagementType.SYSTEM_MANAGED.name(), List.of("env-owner@example.com"), List.of());
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of()))
                .thenReturn(new ListDistributionListsResponseDto(List.of(envList)));
        stubUpdateResponse("env-dl");

        underTest.createOrUpdateList(new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(RESOURCE_CRN)
                .withParentResourceName(RESOURCE_NAME)
                .withTargetResourceCrn(datahubCrn)
                .withTargetResourceName("dh1")
                .withEventChannelPreferences(List.of(samplePreference))
                .build());

        ArgumentCaptor<CreateOrUpdateDistributionListRequestDto> captor = ArgumentCaptor.forClass(CreateOrUpdateDistributionListRequestDto.class);
        verify(grpcNotificationClient).createOrUpdateDistributionList(captor.capture());
        assertEquals(Set.of("env-owner@example.com", "dh-owner@example.com"), captor.getValue().getEmailAddresses());
    }

    @Test
    void registrationSubscribesEnvironmentTypesAtTheirDeclaredSeverities() {
        stubExistingList("dl-user", DistributionListManagementType.USER_MANAGED, List.of("user1@example.com"));
        stubUpdateResponse("dl-user");

        underTest.createOrUpdateList(RESOURCE_CRN, RESOURCE_NAME, RESOURCE_NAME, RESOURCE_CRN, NotificationGroupType.ENVIRONMENT,
                DistributionListActionType.REGISTRATION);

        assertThat(sentPreferences()).containsExactlyInAnyOrder(
                preference(NotificationType.AZURE_DEFAULT_OUTBOUND.getEventTypeId(),
                        NotificationSeverity.INFO, NotificationSeverity.WARNING, NotificationSeverity.ERROR),
                preference(NotificationType.MAINTENANCE_WINDOW_UPCOMING.getEventTypeId(), NotificationSeverity.INFO),
                preference(NotificationType.MAINTENANCE_WINDOW_DIGEST.getEventTypeId(), NotificationSeverity.INFO, NotificationSeverity.ERROR));
    }

    @Test
    void registrationSubscribesStackTypesAtTheirDeclaredSeverities() {
        String datahubCrn = "crn:cdp:datahub:us-west-1:" + ACCOUNT_ID + ":cluster:dh1";
        lenient().when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        lenient().when(channelPreferenceConverter.convertToDomain(any(List.class))).thenCallRealMethod();
        lenient().when(channelPreferenceConverter.convert(any(List.class))).thenReturn(List.of(samplePreferenceDto));
        DistributionListDetailsDto dhList = new DistributionListDetailsDto("dh-dl", datahubCrn, "dh1", null, Set.of(),
                DistributionListManagementType.USER_MANAGED.name(), List.of("user1@example.com"), List.of());
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of(dhList)));
        stubUpdateResponse("dh-dl");

        underTest.createOrUpdateList(RESOURCE_CRN, RESOURCE_NAME, "dh1", datahubCrn, NotificationGroupType.DATAHUB,
                DistributionListActionType.REGISTRATION);

        List<EventChannelPreference> sent = sentPreferences();
        assertThat(sent).contains(
                preference(NotificationType.STACK_HEALTH.getEventTypeId(),
                        NotificationSeverity.INFO, NotificationSeverity.WARNING, NotificationSeverity.ERROR),
                preference(NotificationType.STACK_PROVISIONING.getEventTypeId(),
                        NotificationSeverity.INFO, NotificationSeverity.WARNING, NotificationSeverity.ERROR),
                preference(NotificationType.MAINTENANCE_WINDOW_UPCOMING.getEventTypeId(), NotificationSeverity.INFO),
                preference(NotificationType.MAINTENANCE_WINDOW_DIGEST.getEventTypeId(), NotificationSeverity.INFO, NotificationSeverity.ERROR));
        assertThat(sent).hasSize(NotificationType.getByGroupType(NotificationGroupType.DATAHUB).size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void newEnvironmentListIsSeededAtTheDeclaredSeveritiesIncludingAzureWarning() {
        String datahubCrn = "crn:cdp:datahub:us-west-1:" + ACCOUNT_ID + ":cluster:dh1";
        stubOwnerEmails(RESOURCE_CRN, "env-owner@example.com");
        when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        when(channelPreferenceConverter.convert(any(List.class))).thenReturn(List.of(samplePreferenceDto));
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of()));
        stubUpdateResponse("env-dl");

        underTest.createOrUpdateList(RESOURCE_CRN, RESOURCE_NAME, "dh1", datahubCrn, NotificationGroupType.DATAHUB,
                DistributionListActionType.REGISTRATION);

        ArgumentCaptor<List<EventChannelPreference>> captor = ArgumentCaptor.forClass(List.class);
        verify(channelPreferenceConverter, atLeastOnce()).convert(captor.capture());
        assertThat(captor.getAllValues().getFirst()).containsExactlyInAnyOrder(
                preference(NotificationType.AZURE_DEFAULT_OUTBOUND.getEventTypeId(),
                        NotificationSeverity.INFO, NotificationSeverity.WARNING, NotificationSeverity.ERROR),
                preference(NotificationType.MAINTENANCE_WINDOW_UPCOMING.getEventTypeId(), NotificationSeverity.INFO),
                preference(NotificationType.MAINTENANCE_WINDOW_DIGEST.getEventTypeId(), NotificationSeverity.INFO, NotificationSeverity.ERROR));
    }

    private DistributionListDetailsDto existingDto(String id) {
        return new DistributionListDetailsDto(id, RESOURCE_CRN, RESOURCE_NAME, null, Set.of(), DistributionListManagementType.USER_MANAGED.name(),
                List.of("user1@example.com"), List.of());
    }

    private void stubOwnerEmails(String resourceCrn, String email) {
        when(roleCrnGenerator.getBuiltInOwnerResourceRoleCrn(ACCOUNT_ID)).thenReturn("ownerRoleCrn");
        when(grpcUmsClient.listUsersWithResourceRoles(eq(Set.of("ownerRoleCrn")), eq(resourceCrn))).thenReturn(List.of(userWithEmail(email)));
        when(grpcUmsClient.listUsers(eq(ACCOUNT_ID), any())).thenReturn(List.of(userProtoWithEmail(email)));
    }

    private void stubExistingList(String id, DistributionListManagementType type, List<String> emails, EventChannelPreferenceDto... subscribed) {
        lenient().when(notificationConfig.isEnabled(any(Crn.class))).thenReturn(true);
        lenient().when(channelPreferenceConverter.convertToDomain(any(List.class))).thenCallRealMethod();
        lenient().when(channelPreferenceConverter.convertToDomain(any(EventChannelPreferenceDto.class))).thenCallRealMethod();
        lenient().when(channelPreferenceConverter.convert(any(List.class))).thenReturn(List.of(samplePreferenceDto));
        DistributionListDetailsDto dto = new DistributionListDetailsDto(id, RESOURCE_CRN, RESOURCE_NAME, null, Set.of(), type.name(), emails,
                List.of(subscribed));
        when(grpcNotificationClient.listDistributionLists(any(ListDistributionListsRequestDto.class)))
                .thenReturn(new ListDistributionListsResponseDto(List.of(dto)));
    }

    private void stubUpdateResponse(String id) {
        when(grpcNotificationClient.createOrUpdateDistributionList(any(CreateOrUpdateDistributionListRequestDto.class)))
                .thenReturn(new CreateOrUpdateDistributionListResponseDto(List.of(new DistributionListDto(id, RESOURCE_CRN))));
    }

    private CreateDistributionListRequest request(EventChannelPreference preference, DistributionListActionType actionType) {
        return new CreateDistributionListRequest.Builder()
                .withParentResourceCrn(RESOURCE_CRN)
                .withParentResourceName(RESOURCE_NAME)
                .withTargetResourceCrn(RESOURCE_CRN)
                .withTargetResourceName(RESOURCE_NAME)
                .withEventChannelPreferences(List.of(preference))
                .withActionType(actionType)
                .build();
    }

    private static EventChannelPreference preference(String eventType, NotificationSeverity... severities) {
        return new EventChannelPreference(eventType, Set.of(ChannelType.EMAIL), Set.of(severities));
    }

    @SuppressWarnings("unchecked")
    private List<EventChannelPreference> sentPreferences() {
        ArgumentCaptor<List<EventChannelPreference>> captor = ArgumentCaptor.forClass(List.class);
        verify(channelPreferenceConverter).convert(captor.capture());
        return captor.getValue();
    }
}
