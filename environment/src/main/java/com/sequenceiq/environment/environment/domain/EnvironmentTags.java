package com.sequenceiq.environment.environment.domain;

import static com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility.ANY;
import static com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility.NONE;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.sequenceiq.cloudbreak.cloud.TagKeyNormalizer;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.common.json.JsonUtil;

@JsonAutoDetect(fieldVisibility = ANY, getterVisibility = NONE, setterVisibility = NONE)
@JsonIgnoreProperties(ignoreUnknown = true)
public class EnvironmentTags {

    private final Map<String, String> userDefinedTags;

    private final Map<String, String> defaultTags;

    @JsonCreator
    public EnvironmentTags(@JsonProperty("userDefinedTags") Map<String, String> userDefinedTags,
        @JsonProperty("defaultTags") Map<String, String> defaultTags) {
        this.defaultTags = defaultTags;
        this.userDefinedTags = userDefinedTags;
    }

    public Map<String, String> getUserDefinedTags() {
        return userDefinedTags;
    }

    public Map<String, String> getDefaultTags() {
        return defaultTags;
    }

    /**
     * Keys are matched after normalization, so on a platform with case-insensitive tag names {@code Owner} removes the stored {@code owner} tag too.
     */
    public EnvironmentTags removeUserDefinedTags(Collection<String> keys, TagKeyNormalizer tagKeyNormalizer) {
        Map<String, String> remainingUserDefinedTags = userDefinedTags != null ? new HashMap<>(userDefinedTags) : new HashMap<>();
        if (keys != null) {
            Set<String> normalizedKeys = keys.stream().map(tagKeyNormalizer::normalize).collect(Collectors.toSet());
            remainingUserDefinedTags.keySet().removeIf(key -> normalizedKeys.contains(tagKeyNormalizer.normalize(key)));
        }
        return new EnvironmentTags(remainingUserDefinedTags, defaultTags != null ? new HashMap<>(defaultTags) : new HashMap<>());
    }

    @Override
    public String toString() {
        return "StackTags{"
                + "userDefinedTags=" + userDefinedTags
                + ", defaultTags=" + defaultTags
                + '}';
    }

    static EnvironmentTags fromJson(Json tags) {
        if (tags != null && tags.getValue() != null) {
            return JsonUtil.readValueOpt(tags.getValue(), EnvironmentTags.class)
                    .orElse(new EnvironmentTags(new HashMap<>(), new HashMap<>()));
        }
        return new EnvironmentTags(new HashMap<>(), new HashMap<>());
    }

}
