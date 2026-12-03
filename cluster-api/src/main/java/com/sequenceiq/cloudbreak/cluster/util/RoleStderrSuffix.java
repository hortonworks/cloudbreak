package com.sequenceiq.cloudbreak.cluster.util;

import org.apache.commons.lang3.StringUtils;

/**
 * The "Role stderr:" suffix the Cloudera Manager pollers append to a CM command failure message (CB-35612), and how to
 * cut it off again where the stderr must not be shown, e.g. the user-facing event history.
 */
public final class RoleStderrSuffix {

    /**
     * Marker shared by the current ({@code "\n\nRole stderr:\nsvc/role:\n..."}) and the legacy
     * ({@code " Role stderr: [svc/role: ...]"}) suffix formats.
     */
    public static final String MARKER = "Role stderr:";

    /**
     * Header the suffix starts with: a blank line, then the marker.
     */
    public static final String HEADER = "\n\n" + MARKER;

    private RoleStderrSuffix() {
    }

    /**
     * Removes the role stderr suffix: everything from the marker to the end, plus the whitespace before the marker.
     *
     * @return the text without the suffix; the text unchanged when it has no suffix or is {@code null}
     */
    public static String strip(String text) {
        int markerIndex = StringUtils.indexOf(text, MARKER);
        if (markerIndex < 0) {
            return text;
        }
        return text.substring(0, markerIndex).stripTrailing();
    }
}
