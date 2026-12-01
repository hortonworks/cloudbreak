package com.sequenceiq.cloudbreak.cloud.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.cloud.TagKeyNormalizer;

class StackTagsTest {

    private static final Map<String, String> USER_DEFINED_TAGS = new HashMap<>(Map.of("custom", "value"));

    private static final Map<String, String> APPLICATION_TAGS = new HashMap<>(Map.of("application", "app"));

    private static final Map<String, String> DEFAULT_TAGS = new HashMap<>(Map.of("owner", "john doe", "creation-timestamp", "1773042126"));

    private static final Map<String, String> UPDATED_USER_DEFINED_TAGS = Map.of("custom", "value2", "application", "app");

    private static final TagKeyNormalizer LOWER_CASE = key -> key.toLowerCase(Locale.ROOT);

    private StackTags stackTags;

    @BeforeEach
    void setUp() {
        stackTags = new StackTags(USER_DEFINED_TAGS, APPLICATION_TAGS, DEFAULT_TAGS);
    }

    @Test
    void testUpdateUserDefinedTags() {
        stackTags.updateUserDefinedTags(UPDATED_USER_DEFINED_TAGS);

        assertEquals(APPLICATION_TAGS, stackTags.getApplicationTags());
        assertEquals(DEFAULT_TAGS, stackTags.getDefaultTags());
        assertEquals(UPDATED_USER_DEFINED_TAGS, stackTags.getUserDefinedTags());
    }

    @Test
    void testUpdateUserDefinedTagsWithNullMap() {
        stackTags.updateUserDefinedTags(null);

        assertEquals(APPLICATION_TAGS, stackTags.getApplicationTags());
        assertEquals(DEFAULT_TAGS, stackTags.getDefaultTags());
        assertEquals(USER_DEFINED_TAGS, stackTags.getUserDefinedTags());
    }

    @Test
    void getUserDefinedTagsWithoutDefaultTags() {
        assertEquals(Map.of("custom", "value"), stackTags.getUserDefinedTagsWithoutDefaultTags(Map.of("custom", "value", "owner", "jane doe"),
                TagKeyNormalizer.IDENTITY));
    }

    @Test
    void getUserDefinedTagsWithoutDefaultTagsKeepsDifferentlyCasedKeysWithIdentityNormalizer() {
        assertEquals(Map.of("custom", "value", "Owner", "jane doe"),
                stackTags.getUserDefinedTagsWithoutDefaultTags(Map.of("custom", "value", "Owner", "jane doe"), TagKeyNormalizer.IDENTITY));
    }

    @Test
    void getUserDefinedTagsWithoutDefaultTagsFiltersDefaultTagsCaseInsensitively() {
        assertEquals(Map.of("custom", "value"),
                stackTags.getUserDefinedTagsWithoutDefaultTags(Map.of("custom", "value", "Owner", "jane doe"), LOWER_CASE));
    }

    @Test
    void testRemoveUserDefinedTags() {
        stackTags.removeUserDefinedTags(Set.of("custom"), TagKeyNormalizer.IDENTITY);

        assertEquals(Map.of(), stackTags.getUserDefinedTags());
        assertEquals(APPLICATION_TAGS, stackTags.getApplicationTags());
        assertEquals(DEFAULT_TAGS, stackTags.getDefaultTags());
    }

    @Test
    void testRemoveUserDefinedTagsRemovesDifferentlyCasedKeyWithCaseInsensitiveNormalizer() {
        StackTags tags = new StackTags(new HashMap<>(Map.of("Custom", "value", "other", "value")), APPLICATION_TAGS, DEFAULT_TAGS);

        tags.removeUserDefinedTags(Set.of("custom"), LOWER_CASE);

        assertEquals(Map.of("other", "value"), tags.getUserDefinedTags());
    }

    @Test
    void testRemoveUserDefinedTagsKeepsDifferentlyCasedKeyWithIdentityNormalizer() {
        StackTags tags = new StackTags(new HashMap<>(Map.of("Custom", "value")), APPLICATION_TAGS, DEFAULT_TAGS);

        tags.removeUserDefinedTags(Set.of("custom"), TagKeyNormalizer.IDENTITY);

        assertEquals(Map.of("Custom", "value"), tags.getUserDefinedTags());
    }

    @Test
    void getUserDefinedTagKeysWithoutProtectedTags() {
        assertEquals(Set.of("custom"), stackTags.getUserDefinedTagKeysWithoutProtectedTags(
                Set.of("custom", "owner", "application"), TagKeyNormalizer.IDENTITY));
    }

    @Test
    void getUserDefinedTagKeysWithoutProtectedTagsReturnsEmptyForNullOrEmptyInput() {
        assertTrue(stackTags.getUserDefinedTagKeysWithoutProtectedTags(null, TagKeyNormalizer.IDENTITY).isEmpty());
        assertTrue(stackTags.getUserDefinedTagKeysWithoutProtectedTags(Set.of(), TagKeyNormalizer.IDENTITY).isEmpty());
    }

    @Test
    void getUserDefinedTagKeysWithoutProtectedTagsFiltersNormalizedProtectedKeys() {
        StackTags tagsWithProtectedName = new StackTags(USER_DEFINED_TAGS, APPLICATION_TAGS,
                Map.of("Cloudera-Resource-Name", "resourceName"));

        assertTrue(tagsWithProtectedName.getUserDefinedTagKeysWithoutProtectedTags(
                Set.of("cloudera-resource-name"), key -> key.toLowerCase()).isEmpty());
    }
}