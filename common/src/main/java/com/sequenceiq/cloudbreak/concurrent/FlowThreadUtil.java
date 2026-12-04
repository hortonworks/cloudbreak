package com.sequenceiq.cloudbreak.concurrent;

public class FlowThreadUtil {

    public static final String FLOW_THREAD_NAME_PREFIX = "reactorDispatcher";

    private FlowThreadUtil() {
    }

    public static boolean isCurrentFlowThread() {
        return Thread.currentThread().getName().startsWith(FLOW_THREAD_NAME_PREFIX);
    }
}
