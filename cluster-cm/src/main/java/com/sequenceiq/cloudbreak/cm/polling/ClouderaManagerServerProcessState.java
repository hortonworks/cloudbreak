package com.sequenceiq.cloudbreak.cm.polling;

import org.apache.commons.lang3.math.NumberUtils;

public record ClouderaManagerServerProcessState(String activeState, String mainPid) {

    private static final String ACTIVE = "active";

    public boolean isRunning() {
        return ACTIVE.equals(activeState) && NumberUtils.toLong(mainPid) > 0;
    }
}
