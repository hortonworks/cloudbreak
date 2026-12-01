package com.sequenceiq.environment.environment.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.fasterxml.jackson.databind.JsonNode;
import com.sequenceiq.cloudbreak.auth.CrnUser;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.auth.security.CrnUserDetailsService;
import com.sequenceiq.cloudbreak.cloud.TagKeyNormalizer;
import com.sequenceiq.cloudbreak.cloud.gcp.tag.CloudPlatformTagKeyNormalizerProvider;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.common.json.JsonUtil;
import com.sequenceiq.cloudbreak.tag.AccountTagValidationFailed;
import com.sequenceiq.cloudbreak.tag.CostTagging;
import com.sequenceiq.cloudbreak.tag.UserDefinedTagValidator;
import com.sequenceiq.cloudbreak.tag.request.CDPTagGenerationRequest;
import com.sequenceiq.cloudbreak.validation.ValidationResult;
import com.sequenceiq.environment.api.v1.tags.model.response.AccountTagResponse;
import com.sequenceiq.environment.environment.domain.EnvironmentTags;
import com.sequenceiq.environment.tags.service.AccountTagService;
import com.sequenceiq.environment.tags.service.DefaultInternalAccountTagService;
import com.sequenceiq.environment.tags.v1.converter.AccountTagToAccountTagResponsesConverter;

@ExtendWith(MockitoExtension.class)
class EnvironmentTagsDtoConverterTest {

    private static final String RESOURCE_CRN = "resourceCrn";

    private static final String ACCOUNT_ID = "accountId";

    private static final String CLOUD_PLATFORM_AWS = "AWS";

    private static final String LOCATION = "location";

    private static final String LOCATION_DISPLAY_NAME = "locationDisplayName";

    private static final Double LONGITUDE = 12.34;

    private static final Double LATITUDE = -56.78;

    private static final String CREATOR = "creator";

    private static final Integer FREE_IPA_INSTANCE_COUNT_BY_GROUP = 2;

    private static final String USER_NAME = "userName";

    @Mock
    private EntitlementService entitlementService;

    @Mock
    private AccountTagService accountTagService;

    @Mock
    private DefaultInternalAccountTagService defaultInternalAccountTagService;

    @Mock
    private AccountTagToAccountTagResponsesConverter accountTagToAccountTagResponsesConverter;

    @Mock
    private CostTagging costTagging;

    @Mock
    private CrnUserDetailsService crnUserDetailsService;

    @Mock
    private UserDefinedTagValidator userDefinedTagValidator;

    @Mock
    private CloudPlatformTagKeyNormalizerProvider tagKeyNormalizerProvider;

    @InjectMocks
    private EnvironmentTagsDtoConverter underTest;

    @Test
    public void testGetTagsWithCreationDto() {
        EnvironmentCreationDto creationDto = createMockEnvironmentCreationDto();

        when(entitlementService.internalTenant(any())).thenReturn(true);
        when(accountTagService.get(any())).thenReturn(new HashSet<>());
        when(crnUserDetailsService.getUmsUser(any())).thenReturn(createMockUserDetails());
        when(costTagging.prepareDefaultTags(any())).thenReturn(new HashMap<>());

        Json tags = underTest.getTags(creationDto);

        verify(entitlementService).internalTenant(anyString());
        verify(accountTagService).get(anyString());
        verify(crnUserDetailsService).getUmsUser(anyString());
        verify(costTagging).prepareDefaultTags(any());

        Map<String, String> expectedUserDefinedTags = createMockUserDefinedTags();
        Map<String, String> expectedDefaultTags = new HashMap<>();
        EnvironmentTags expectedEnvironmentTags = new EnvironmentTags(expectedUserDefinedTags, expectedDefaultTags);

        assertEquals(new Json(expectedEnvironmentTags), tags);
    }

    @Test
    void creationDtoToEnvironmentTestWhenErrorAndOtherException() {
        LocationDto location = LocationDto.builder()
                .withLatitude(LATITUDE)
                .withLongitude(LONGITUDE)
                .withName(LOCATION)
                .withDisplayName(LOCATION_DISPLAY_NAME)
                .build();
        FreeIpaCreationDto freeIpaCreation = FreeIpaCreationDto.builder(FREE_IPA_INSTANCE_COUNT_BY_GROUP)
                .build();
        EnvironmentCreationDto creationDto = EnvironmentCreationDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withCreator(CREATOR)
                .withCloudPlatform(CLOUD_PLATFORM_AWS)
                .withLocation(location)
                .withFreeIpaCreation(freeIpaCreation)
                .withTags(null)
                .withCrn(RESOURCE_CRN)
                .build();

        when(crnUserDetailsService.getUmsUser(CREATOR)).thenReturn(new CrnUser(null, CREATOR, USER_NAME, null, ACCOUNT_ID, null));
        UnsupportedOperationException unsupportedOperationException = new UnsupportedOperationException("This operation is not supported");
        when(costTagging.prepareDefaultTags(any(CDPTagGenerationRequest.class))).thenThrow(unsupportedOperationException);

        BadRequestException badRequestException = assertThrows(BadRequestException.class,
                () -> underTest.getTags(creationDto));

        assertThat(badRequestException).hasMessage("Failed to convert dynamic userDefinedTags. This operation is not supported");
        assertThat(badRequestException).hasCauseReference(unsupportedOperationException);
    }

    @Test
    void creationDtoToEnvironmentTestWhenErrorAndAccountTagValidationFailed() {
        LocationDto location = LocationDto.builder()
                .withLatitude(LATITUDE)
                .withLongitude(LONGITUDE)
                .withName(LOCATION)
                .withDisplayName(LOCATION_DISPLAY_NAME)
                .build();
        FreeIpaCreationDto freeIpaCreation = FreeIpaCreationDto.builder(FREE_IPA_INSTANCE_COUNT_BY_GROUP)
                .build();
        EnvironmentCreationDto creationDto = EnvironmentCreationDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withCreator(CREATOR)
                .withCloudPlatform(CLOUD_PLATFORM_AWS)
                .withLocation(location)
                .withFreeIpaCreation(freeIpaCreation)
                .withTags(null)
                .withCrn(RESOURCE_CRN)
                .build();

        when(crnUserDetailsService.getUmsUser(CREATOR)).thenReturn(new CrnUser(null, CREATOR, USER_NAME, null, ACCOUNT_ID, null));
        when(costTagging.prepareDefaultTags(any(CDPTagGenerationRequest.class))).thenThrow(new AccountTagValidationFailed("Error validating tags"));

        BadRequestException badRequestException = assertThrows(BadRequestException.class,
                () -> underTest.getTags(creationDto));

        assertThat(badRequestException).hasMessage("Error validating tags");
    }

    @Test
    void getTagsWithEditDtoShouldPreserveExistingTags() throws Exception {
        EnvironmentTags existingTags = new EnvironmentTags(Map.of("existingKey", "existingValue"), Map.of());
        EnvironmentEditDto editDto = createMockEnvironmentEditDto(Map.of("newKey", "newValue"));

        Json result = underTest.getTags(editDto, existingTags);

        Map<String, String> userDefinedTags = extractUserDefinedTags(result);
        assertThat(userDefinedTags)
                .containsEntry("existingKey", "existingValue")
                .containsEntry("newKey", "newValue")
                .hasSize(2);
    }

    @Test
    void getTagsWithEditDtoRequestTagShouldOverwriteExistingTag() throws Exception {
        EnvironmentTags existingTags = new EnvironmentTags(Map.of("existingKey", "existingValue"), Map.of());
        EnvironmentEditDto editDto = createMockEnvironmentEditDto(Map.of("existingKey", "existingValue2"));

        Json result = underTest.getTags(editDto, existingTags);

        Map<String, String> userDefinedTags = extractUserDefinedTags(result);
        assertThat(userDefinedTags)
                .containsEntry("existingKey", "existingValue2")
                .hasSize(1);
    }

    @ParameterizedTest
    @MethodSource("environmentAndRequestTagsProvider")
    void getTagsWithEditDtoShouldHandleNullOrEmptyEnvironmentAndRequestTags(EnvironmentTags environmentTags, Map<String, String> requestTags,
            Map<String, String> expetedTags) throws Exception {
        EnvironmentEditDto editDto = createMockEnvironmentEditDto(requestTags);

        Json result = underTest.getTags(editDto, environmentTags);

        Map<String, String> userDefinedTags = extractUserDefinedTags(result);
        assertThat(userDefinedTags).containsExactlyInAnyOrderEntriesOf(expetedTags);
    }

    private static Stream<Arguments> environmentAndRequestTagsProvider() {
        Map<String, String> existingKeyMap = Map.of("existingKey", "existingValue");

        return Stream.of(
                Arguments.of(null, Map.of(), Map.of()),
                Arguments.of(null, existingKeyMap, existingKeyMap),
                Arguments.of(new EnvironmentTags(Map.of(), Map.of()), Map.of(), Map.of()),
                Arguments.of(new EnvironmentTags(Map.of(), Map.of()), existingKeyMap, existingKeyMap),

                Arguments.of(new EnvironmentTags(existingKeyMap, Map.of()), null, existingKeyMap),
                Arguments.of(new EnvironmentTags(existingKeyMap, Map.of()), Map.of(), existingKeyMap)
        );
    }

    private EnvironmentCreationDto createMockEnvironmentCreationDto() {
        return EnvironmentCreationDto.builder()
                .withAccountId("accountid")
                .withCreator("creator")
                .withCrn("crn")
                .withCloudPlatform("platform")
                .withTags(Map.of("user1", "value1"))
                .build();
    }

    private EnvironmentEditDto createMockEnvironmentEditDto(Map<String, String> userDefinedTags) {
        return EnvironmentEditDto.builder()
                .withAccountId(ACCOUNT_ID)
                .withCreator(CREATOR)
                .withCrn(RESOURCE_CRN)
                .withCloudPlatform(CLOUD_PLATFORM_AWS)
                .withUserDefinedTags(userDefinedTags)
                .build();
    }

    private Map<String, String> extractUserDefinedTags(Json json) throws Exception {
            JsonNode node = JsonUtil.readValue(json.getValue(), JsonNode.class);
            return JsonUtil.readValue(node.get("userDefinedTags").toString(), Map.class);
    }

    private Map<String, String> createMockUserDefinedTags() {
        return Map.of("user1", "value1");
    }

    private AccountTagResponse createMockAccountTagResponse() {
        return null;
    }

    private CrnUser createMockUserDetails() {
        return new CrnUser("userId", "userCrn", "username", "email", "tenant", "role");
    }

    @Test
    void getTagsWithEditDtoShouldPreserveExistingDefaultTagsAndNotCallUms() throws Exception {
        Map<String, String> existingDefaultTags = Map.of(
                "owner", "originalowner",
                "Cloudera-Creator-Resource-Name",
                "crn:cdp:iam:us-west-1:9d74eee4-1cad-45d7-b645-7ccf9edbb73d:user:f3b8ed82-e712-4f89-bda7-be07183720d3");
        EnvironmentTags existingTags = new EnvironmentTags(Map.of("existingKey", "existingValue"), existingDefaultTags);
        EnvironmentEditDto editDto = createMockEnvironmentEditDto(Map.of("newKey", "newValue"));

        Json result = underTest.getTags(editDto, existingTags);

        EnvironmentTags resultTags = JsonUtil.readValue(result.getValue(), EnvironmentTags.class);
        assertEquals(existingDefaultTags, resultTags.getDefaultTags(), "defaultTags must be preserved unchanged to stay in sync with cloud resources.");
        verifyNoInteractions(crnUserDetailsService, costTagging, entitlementService, accountTagService);
    }

    @Test
    void validateUserDefinedTagsAgainstDefaultTagsOnEditShouldFailWhenKeyConflictsWithDefaultTag() {
        Map<String, String> existingDefaultTags = Map.of("owner", "originalowner");
        EnvironmentTags existingTags = new EnvironmentTags(Map.of(), existingDefaultTags);
        EnvironmentEditDto editDto = createMockEnvironmentEditDto(Map.of("owner", "attackerowner"));
        when(userDefinedTagValidator.validateAgainstDefaultTags(editDto.getUserDefinedTags(), existingDefaultTags))
                .thenReturn(ValidationResult.builder().error("User-defined tag key(s) [owner] conflict with default tag key(s).").build());

        ValidationResult result = underTest.validateUserDefinedTagsAgainstDefaultTags(editDto, existingTags);

        assertThat(result.hasError()).isTrue();
        assertThat(result.getFormattedErrors()).contains("owner");
    }

    @Test
    void validateUserDefinedTagKeysToRemoveShouldDelegateToUserDefinedTagValidator() {
        EnvironmentTags existingTags = new EnvironmentTags(Map.of(), Map.of("owner", "originalowner"));
        when(tagKeyNormalizerProvider.forPlatform(CLOUD_PLATFORM_AWS)).thenReturn(TagKeyNormalizer.IDENTITY);
        when(userDefinedTagValidator.validateTagKeysToRemove(List.of("owner"), existingTags.getDefaultTags(), Map.of(), CLOUD_PLATFORM_AWS,
                TagKeyNormalizer.IDENTITY))
                .thenReturn(ValidationResult.builder().error("protected").build());

        ValidationResult result = underTest.validateUserDefinedTagKeysToRemove(List.of("owner"), existingTags, CLOUD_PLATFORM_AWS);

        assertThat(result.hasError()).isTrue();
        assertThat(result.getFormattedErrors()).contains("protected");
    }

    @Test
    void validateUserDefinedTagKeysToRemoveShouldTreatNullEnvironmentTagsAsEmptyDefaultTags() {
        when(tagKeyNormalizerProvider.forPlatform(CLOUD_PLATFORM_AWS)).thenReturn(TagKeyNormalizer.IDENTITY);
        when(userDefinedTagValidator.validateTagKeysToRemove(List.of("custom"), Map.of(), Map.of(), CLOUD_PLATFORM_AWS, TagKeyNormalizer.IDENTITY))
                .thenReturn(ValidationResult.builder().build());

        ValidationResult result = underTest.validateUserDefinedTagKeysToRemove(List.of("custom"), null, CLOUD_PLATFORM_AWS);

        assertThat(result.hasError()).isFalse();
    }

    @Test
    void getTagsAfterRemovingUserDefinedKeysShouldReturnUpdatedJson() {
        EnvironmentTags existingTags = new EnvironmentTags(
                new HashMap<>(Map.of("owner", "john doe", "project", "atlas")),
                new HashMap<>(Map.of("creation-timestamp", "1773042126")));

        when(tagKeyNormalizerProvider.forPlatform(CLOUD_PLATFORM_AWS)).thenReturn(TagKeyNormalizer.IDENTITY);

        Json result = underTest.getTagsAfterRemovingUserDefinedKeys(existingTags, List.of("owner"), CLOUD_PLATFORM_AWS);

        EnvironmentTags resultTags = JsonUtil.readValueOpt(result.getValue(), EnvironmentTags.class).orElseThrow();
        assertThat(resultTags.getUserDefinedTags()).containsExactly(Map.entry("project", "atlas"));
        assertThat(resultTags.getDefaultTags()).containsExactly(Map.entry("creation-timestamp", "1773042126"));
    }

    @Test
    void getTagsWithEditDtoShouldNotOverwriteDefaultTagWhenRequestUserDefinedTagCollidesWithReservedKey() throws Exception {
        Map<String, String> existingDefaultTags = Map.of("owner", "originalowner", "Cloudera-Resource-Name", "envName");
        EnvironmentTags existingTags = new EnvironmentTags(Map.of(), existingDefaultTags);
        EnvironmentEditDto editDto = createMockEnvironmentEditDto(Map.of("owner", "attackerowner", "newKey", "newValue"));

        Json result = underTest.getTags(editDto, existingTags);

        EnvironmentTags resultTags = JsonUtil.readValue(result.getValue(), EnvironmentTags.class);
        assertEquals(existingDefaultTags, resultTags.getDefaultTags(), "Default 'owner' must remain the original value.");
        assertEquals("newValue", resultTags.getUserDefinedTags().get("newKey"));
    }

}