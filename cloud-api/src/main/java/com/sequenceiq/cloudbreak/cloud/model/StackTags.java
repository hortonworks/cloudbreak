package com.sequenceiq.cloudbreak.cloud.model;

import static com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility.ANY;
import static com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility.NONE;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.collect.Maps;
import com.sequenceiq.cloudbreak.cloud.TagKeyNormalizer;

@JsonAutoDetect(fieldVisibility = ANY, getterVisibility = NONE, setterVisibility = NONE)
@JsonIgnoreProperties(ignoreUnknown = true)
public class StackTags {

    private final Map<String, String> userDefinedTags;

    private final Map<String, String> applicationTags;

    private final Map<String, String> defaultTags;

    public StackTags(@JsonProperty("userDefinedTags") Map<String, String> userDefinedTags,
            @JsonProperty("applicationTags") Map<String, String> applicationTags,
            @JsonProperty("defaultTags") Map<String, String> defaultTags) {
        this.defaultTags = defaultTags;
        this.applicationTags = applicationTags != null ? applicationTags : Maps.newHashMap();
        this.userDefinedTags = userDefinedTags != null ? userDefinedTags : Maps.newHashMap();
    }

    public Map<String, String> getUserDefinedTags() {
        return userDefinedTags;
    }

    public Map<String, String> getApplicationTags() {
        return applicationTags;
    }

    public Map<String, String> getDefaultTags() {
        return defaultTags;
    }

    public void updateUserDefinedTags(Map<String, String> tags) {
        if (tags != null) {
            userDefinedTags.putAll(tags);
        }
    }

    /**
     * Removes every user-defined tag whose key matches one of the given keys once both are normalized, the way the cloud provider
     * matches them (Azure tag names are case-insensitive, for example), so the stored tags follow what was removed from the resources.
     */
    public void removeUserDefinedTags(Collection<String> keys, TagKeyNormalizer tagKeyNormalizer) {
        if (keys != null) {
            Set<String> normalizedKeys = keys.stream().map(tagKeyNormalizer::normalize).collect(Collectors.toSet());
            userDefinedTags.keySet().removeIf(key -> normalizedKeys.contains(tagKeyNormalizer.normalize(key)));
        }
    }

    public Set<String> getUserDefinedTagKeysWithoutProtectedTags(Set<String> tagKeys, TagKeyNormalizer tagKeyNormalizer) {
        if (tagKeys == null || tagKeys.isEmpty()) {
            return Set.of();
        }
        Set<String> result = new HashSet<>(tagKeys);
        result.removeIf(key -> isProtectedTagKey(key, defaultTags, tagKeyNormalizer) || isProtectedTagKey(key, applicationTags, tagKeyNormalizer));
        return result;
    }

    private boolean isProtectedTagKey(String requestedKey, Map<String, String> protectedTags, TagKeyNormalizer tagKeyNormalizer) {
        if (protectedTags == null || protectedTags.isEmpty()) {
            return false;
        }
        String normalizedRequestedKey = tagKeyNormalizer.normalize(requestedKey);
        return protectedTags.keySet().stream()
                .anyMatch(protectedKey -> tagKeyNormalizer.normalize(protectedKey).equals(normalizedRequestedKey));
    }

    public Map<String, String> getUserDefinedTagsWithoutDefaultTags(Map<String, String> userDefinedTags, TagKeyNormalizer tagKeyNormalizer) {
        if (userDefinedTags == null) {
            return Map.of();
        }
        Map<String, String> result = new HashMap<>(userDefinedTags);
        result.keySet().removeIf(key -> isProtectedTagKey(key, defaultTags, tagKeyNormalizer));
        return result;
    }

    @Override
    public String toString() {
        return "StackTags{"
                + "userDefinedTags=" + userDefinedTags
                + ", applicationTags=" + applicationTags
                + ", defaultTags=" + defaultTags
                + '}';
    }
}
