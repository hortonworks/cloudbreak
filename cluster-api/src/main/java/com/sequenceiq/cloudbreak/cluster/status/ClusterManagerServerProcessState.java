package com.sequenceiq.cloudbreak.cluster.status;

import org.apache.commons.lang3.math.NumberUtils;

public record ClusterManagerServerProcessState(String activeState, String mainPid) {

    private static final String ACTIVE = "active";

    public boolean isRunning() {
        return ACTIVE.equals(activeState) && NumberUtils.toLong(mainPid) > 0;
    }
}
