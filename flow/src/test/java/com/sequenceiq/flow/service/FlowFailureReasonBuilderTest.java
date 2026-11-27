package com.sequenceiq.flow.service;

import static com.sequenceiq.flow.service.FlowFailureReasonBuilder.MAX_REASON_LENGTH;
import static org.assertj.core.api.Assertions.assertThat;

import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.Test;

import com.sequenceiq.flow.api.model.FlowCheckResponse;

class FlowFailureReasonBuilderTest {

    private static final String FLOW_TYPE = "com.sequenceiq.cloudbreak.core.flow2.cluster.sync.ClusterSyncFlowConfig";

    private static final String FAILED_STATE = "CLUSTER_SYNC_STATE";

    private static final String REASON = "java.net.SocketTimeoutException: Read timed out";

    private final FlowFailureReasonBuilder underTest = new FlowFailureReasonBuilder(new FlowNameFormatService());

    @Test
    void testBuildWithFlowTypeFailedStateAndReason() {
        FlowCheckResponse response = response(FLOW_TYPE, FAILED_STATE, REASON);

        String result = underTest.build(response);

        assertThat(result).isEqualTo("Flow 'cluster sync' failed in state CLUSTER_SYNC_STATE: "
                + "java.net.SocketTimeoutException: Read timed out");
    }

    @Test
    void testBuildWithoutFlowType() {
        FlowCheckResponse response = response(null, FAILED_STATE, REASON);

        String result = underTest.build(response);

        assertThat(result).isEqualTo("Flow failed in state CLUSTER_SYNC_STATE: java.net.SocketTimeoutException: Read timed out");
    }

    @Test
    void testBuildWithBlankFlowType() {
        FlowCheckResponse response = response(" ", FAILED_STATE, REASON);

        String result = underTest.build(response);

        assertThat(result).isEqualTo("Flow failed in state CLUSTER_SYNC_STATE: java.net.SocketTimeoutException: Read timed out");
    }

    @Test
    void testBuildWithoutFailedStateWhenCoreIsOlder() {
        FlowCheckResponse response = response(FLOW_TYPE, null, REASON);

        String result = underTest.build(response);

        assertThat(result).isEqualTo("Flow 'cluster sync' failed: java.net.SocketTimeoutException: Read timed out");
    }

    @Test
    void testBuildWithBlankFailedState() {
        FlowCheckResponse response = response(FLOW_TYPE, "", REASON);

        String result = underTest.build(response);

        assertThat(result).isEqualTo("Flow 'cluster sync' failed: java.net.SocketTimeoutException: Read timed out");
    }

    @Test
    void testBuildWithSimpleFlowTypeName() {
        FlowCheckResponse response = response("ClusterSyncFlowConfig", FAILED_STATE, REASON);

        String result = underTest.build(response);

        assertThat(result).isEqualTo("Flow 'cluster sync' failed in state CLUSTER_SYNC_STATE: "
                + "java.net.SocketTimeoutException: Read timed out");
    }

    @Test
    void testBuildUsesTheReadableFlowName() {
        FlowCheckResponse response = response("com.sequenceiq.datalake.flow.dr.backup.SdxBackupFlowConfig", null, REASON);

        String result = underTest.build(response);

        assertThat(result).isEqualTo("Flow 'datalake backup' failed: java.net.SocketTimeoutException: Read timed out");
    }

    @Test
    void testBuildUsesTheFlowDisplayNameVerbatim() {
        FlowCheckResponse response = response("com.sequenceiq.cloudbreak.core.flow2.cluster.cmsync.CmSyncFlowConfig", "CM_SYNC_STATE", REASON);
        response.setFlowDisplayName("Sync component versions from Cloudera Manager");

        String result = underTest.build(response);

        assertThat(result).isEqualTo("Flow 'Sync component versions from Cloudera Manager' failed in state CM_SYNC_STATE: " + REASON);
    }

    @Test
    void testBuildUsesTheFlowDisplayNameWithoutFlowType() {
        FlowCheckResponse response = response(null, FAILED_STATE, REASON);
        response.setFlowDisplayName("Sync component versions from Cloudera Manager");

        String result = underTest.build(response);

        assertThat(result).isEqualTo("Flow 'Sync component versions from Cloudera Manager' failed in state " + FAILED_STATE + ": " + REASON);
    }

    @Test
    void testBuildFallsBackToTheFlowTypeWhenFlowDisplayNameIsBlank() {
        FlowCheckResponse response = response("com.sequenceiq.datalake.flow.dr.backup.SdxBackupFlowConfig", null, REASON);
        response.setFlowDisplayName(" ");

        String result = underTest.build(response);

        assertThat(result).isEqualTo("Flow 'datalake backup' failed: java.net.SocketTimeoutException: Read timed out");
    }

    @Test
    void testBuildWithBlankFlowDisplayNameAndWithoutFlowType() {
        FlowCheckResponse response = response(null, FAILED_STATE, REASON);
        response.setFlowDisplayName("");

        String result = underTest.build(response);

        assertThat(result).isEqualTo("Flow failed in state CLUSTER_SYNC_STATE: java.net.SocketTimeoutException: Read timed out");
    }

    @Test
    void testFlowReasonWinsOverFallbackReason() {
        FlowCheckResponse response = response(FLOW_TYPE, FAILED_STATE, REASON);

        String result = underTest.build(response, "stack status reason");

        assertThat(result).isEqualTo("Flow 'cluster sync' failed in state CLUSTER_SYNC_STATE: "
                + "java.net.SocketTimeoutException: Read timed out");
    }

    @Test
    void testBlankFlowReasonUsesFallbackReason() {
        FlowCheckResponse response = response(FLOW_TYPE, FAILED_STATE, " ");

        String result = underTest.build(response, "stack status reason");

        assertThat(result).isEqualTo("Flow 'cluster sync' failed in state CLUSTER_SYNC_STATE: stack status reason");
    }

    @Test
    void testNullFlowReasonUsesFallbackReason() {
        FlowCheckResponse response = response(FLOW_TYPE, FAILED_STATE, null);

        String result = underTest.build(response, "stack status reason");

        assertThat(result).isEqualTo("Flow 'cluster sync' failed in state CLUSTER_SYNC_STATE: stack status reason");
    }

    @Test
    void testFallbackReasonWinsOverEarlierAttemptReason() {
        FlowCheckResponse response = response(FLOW_TYPE, FAILED_STATE, null);
        response.setEarlierAttemptReason("older reason");

        String result = underTest.build(response, "stack status reason");

        assertThat(result).isEqualTo("Flow 'cluster sync' failed in state CLUSTER_SYNC_STATE: stack status reason");
    }

    @Test
    void testFlowReasonWinsOverEarlierAttemptReason() {
        FlowCheckResponse response = response(FLOW_TYPE, FAILED_STATE, REASON);
        response.setEarlierAttemptReason("older reason");

        String result = underTest.build(response, null);

        assertThat(result).isEqualTo("Flow 'cluster sync' failed in state CLUSTER_SYNC_STATE: java.net.SocketTimeoutException: Read timed out");
    }

    @Test
    void testWithoutReasonOrFallbackTheEarlierAttemptReasonIsUsedAsSuch() {
        FlowCheckResponse response = response(FLOW_TYPE, FAILED_STATE, null);
        response.setEarlierAttemptReason("older reason");

        String result = underTest.build(response, " ");

        assertThat(result).isEqualTo("Flow 'cluster sync' failed in state CLUSTER_SYNC_STATE: "
                + "no failure reason was recorded for this attempt; an earlier attempt failed with: older reason");
    }

    @Test
    void testNoReasonAtAllWithFlowChainId() {
        FlowCheckResponse response = response(FLOW_TYPE, FAILED_STATE, null);
        response.setFlowChainId("chain-1");
        response.setFlowId("flow-1");

        String result = underTest.build(response, " ");

        assertThat(result).isEqualTo("Flow 'cluster sync' failed in state CLUSTER_SYNC_STATE: "
                + "no failure reason was recorded (flow chain id: chain-1)");
    }

    @Test
    void testNoReasonAtAllWithOnlyFlowId() {
        FlowCheckResponse response = response(FLOW_TYPE, FAILED_STATE, null);
        response.setFlowId("flow-1");

        String result = underTest.build(response);

        assertThat(result).isEqualTo("Flow 'cluster sync' failed in state CLUSTER_SYNC_STATE: "
                + "no failure reason was recorded (flow id: flow-1)");
    }

    @Test
    void testNoReasonAtAllWithoutAnyId() {
        FlowCheckResponse response = response(FLOW_TYPE, FAILED_STATE, null);

        String result = underTest.build(response);

        assertThat(result).isEqualTo("Flow 'cluster sync' failed in state CLUSTER_SYNC_STATE: no failure reason was recorded");
    }

    @Test
    void testNullResponseIsTreatedAsEmpty() {
        String result = underTest.build(null);

        assertThat(result).isEqualTo("Flow failed: no failure reason was recorded");
    }

    @Test
    void testNullResponseUsesFallbackReason() {
        String result = underTest.build(null, "stack status reason");

        assertThat(result).isEqualTo("Flow failed: stack status reason");
    }

    @Test
    void testTooLongMessageIsCapped() {
        FlowCheckResponse response = response(FLOW_TYPE, FAILED_STATE, StringUtils.repeat("x", MAX_REASON_LENGTH * 2));

        String result = underTest.build(response);

        assertThat(result).hasSize(MAX_REASON_LENGTH);
        assertThat(result).startsWith("Flow 'cluster sync' failed in state CLUSTER_SYNC_STATE: xxx");
        assertThat(result).endsWith("...");
    }

    @Test
    void testMessageOfExactlyMaxLengthIsNotCapped() {
        String prefix = "Flow 'cluster sync' failed in state CLUSTER_SYNC_STATE: ";
        String longReason = StringUtils.repeat("x", MAX_REASON_LENGTH - prefix.length());
        FlowCheckResponse response = response(FLOW_TYPE, FAILED_STATE, longReason);

        String result = underTest.build(response);

        assertThat(result).isEqualTo(prefix + longReason).hasSize(MAX_REASON_LENGTH);
    }

    private FlowCheckResponse response(String flowType, String failedState, String reason) {
        FlowCheckResponse response = new FlowCheckResponse();
        response.setFlowType(flowType);
        response.setFailedState(failedState);
        response.setReason(reason);
        return response;
    }
}
