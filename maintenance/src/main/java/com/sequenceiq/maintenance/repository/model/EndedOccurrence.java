package com.sequenceiq.maintenance.repository.model;

/**
 * One ended occurrence of a schedule that has run rows: {@code [windowStart, windowEnd)} in epoch millis.
 */
public record EndedOccurrence(long scheduleId, long windowStart, long windowEnd) {
}
