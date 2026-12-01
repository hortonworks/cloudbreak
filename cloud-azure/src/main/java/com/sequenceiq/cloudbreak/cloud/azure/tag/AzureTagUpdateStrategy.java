package com.sequenceiq.cloudbreak.cloud.azure.tag;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.slf4j.Logger;

import com.sequenceiq.cloudbreak.cloud.TagUpdateStrategy;

/**
 * Azure tag names are case-insensitive: {@code Owner} and {@code owner} name the same tag, and a resource cannot hold both. Every Azure
 * strategy reads the current tags, changes them and writes the whole set back, so this overrides the exact-match defaults of
 * {@link TagUpdateStrategy} to match the existing tag names regardless of their casing.
 */
interface AzureTagUpdateStrategy extends TagUpdateStrategy {

    @Override
    default boolean tagsAlreadyUpToDate(Map<String, String> existingTags, Map<String, String> newTags) {
        return newTags.entrySet().stream()
                .allMatch(newTag -> findTagValue(existingTags, newTag.getKey()).filter(newTag.getValue()::equals).isPresent());
    }

    /**
     * An existing tag whose name differs from a new one only in casing is replaced, so the merged set holds a single tag of that name.
     */
    @Override
    default Map<String, String> mergeTags(Map<String, String> existingTags, Map<String, String> newTags) {
        Map<String, String> merged = removeTagKeys(existingTags, newTags.keySet());
        merged.putAll(newTags);
        return merged;
    }

    @Override
    default Map<String, String> removeTagKeys(Map<String, String> existingTags, Set<String> tagKeys) {
        Map<String, String> updated = existingTags != null ? new HashMap<>(existingTags) : new HashMap<>();
        updated.keySet().removeAll(matchingTagKeys(existingTags, tagKeys));
        return updated;
    }

    @Override
    default boolean hasTagKeysToDelete(Map<String, String> existingTags, Set<String> tagKeys) {
        return !matchingTagKeys(existingTags, tagKeys).isEmpty();
    }

    @Override
    default void logTagDeletion(Logger logger, String resourceIdentifier, Set<String> requestedTagKeys,
            Map<String, String> existingTags, Set<String> remainingKeys) {
        logger.info("Deleting tag keys {} from {}, remaining tag keys: {}", matchingTagKeys(existingTags, requestedTagKeys), resourceIdentifier,
                remainingKeys);
    }

    default void mergeAndWriteTags(Logger logger, String resourceLabel, String resourceId, Map<String, String> existingTags,
            Map<String, String> tags, Consumer<Map<String, String>> tagWriter) {
        if (tagsAlreadyUpToDate(existingTags, tags)) {
            logger.debug("Tags for {} {} are already up to date, skipping update.", resourceLabel, resourceId);
        } else {
            Map<String, String> mergedTags = mergeTags(existingTags, tags);
            logTagUpdate(logger, resourceId, mergedTags);
            tagWriter.accept(mergedTags);
        }
    }

    default void removeAndWriteTags(Logger logger, String resourceLabel, String resourceId, Map<String, String> existingTags,
            Set<String> tagKeys, Consumer<Map<String, String>> tagWriter) {
        if (hasTagKeysToDelete(existingTags, tagKeys)) {
            Map<String, String> remainingTags = removeTagKeys(existingTags, tagKeys);
            logTagDeletion(logger, resourceId, tagKeys, existingTags, remainingTags.keySet());
            tagWriter.accept(remainingTags);
        } else {
            logger.debug("No tags to delete for {} {}, skipping.", resourceLabel, resourceId);
        }
    }

    default Optional<String> findTagValue(Map<String, String> existingTags, String tagKey) {
        Map<String, String> existing = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (existingTags != null) {
            existing.putAll(existingTags);
        }
        return Optional.ofNullable(existing.get(tagKey));
    }

    /**
     * Returns the existing tag names, in their stored casing, that match one of the given keys.
     */
    private static Set<String> matchingTagKeys(Map<String, String> existingTags, Set<String> tagKeys) {
        Set<String> requestedKeys = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        requestedKeys.addAll(tagKeys);
        Set<String> existingKeys = existingTags != null ? existingTags.keySet() : Set.of();
        return existingKeys.stream()
                .filter(requestedKeys::contains)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
