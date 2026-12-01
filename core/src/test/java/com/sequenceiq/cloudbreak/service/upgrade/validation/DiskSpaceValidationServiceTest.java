package com.sequenceiq.cloudbreak.service.upgrade.validation;

import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.ORCHESTRATION_FAILED;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.REQUESTED;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.SERVICES_HEALTHY;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.STOPPED;
import static java.util.Collections.emptyList;
import static java.util.Collections.emptySet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus;
import com.sequenceiq.cloudbreak.common.exception.CloudbreakServiceException;
import com.sequenceiq.cloudbreak.common.exception.UpgradeValidationFailedException;
import com.sequenceiq.cloudbreak.common.orchestration.Node;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceGroup;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceMetaData;
import com.sequenceiq.cloudbreak.orchestrator.host.HostOrchestrator;
import com.sequenceiq.cloudbreak.orchestrator.host.OrchestratorRunParams;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.service.GatewayConfigService;
import com.sequenceiq.cloudbreak.service.resource.ResourceService;
import com.sequenceiq.cloudbreak.service.retry.Retry;
import com.sequenceiq.cloudbreak.service.stack.InstanceMetaDataService;
import com.sequenceiq.cloudbreak.util.StackUtil;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;
import com.sequenceiq.common.api.type.InstanceGroupType;

@ExtendWith(MockitoExtension.class)
class DiskSpaceValidationServiceTest {

    private static final long STACK_ID = 1L;

    @Mock
    private GatewayConfigService gatewayConfigService;

    @Mock
    private StackUtil stackUtil;

    @Mock
    private HostOrchestrator hostOrchestrator;

    @Mock
    private ResourceService resourceService;

    @Mock
    private InstanceMetaDataService mockInstanceMetaDataService;

    @Mock
    private Retry retry;

    @InjectMocks
    private DiskSpaceValidationService underTest;

    private Stack stack;

    private List<GatewayConfig> gatewayConfigs;

    private Set<Node> nodes;

    private Map<String, String> freeSpaceByNodes;

    @BeforeEach
    void before() {
        stack = createStack();
        gatewayConfigs = emptyList();
        nodes = Set.of(createNode("host1"), createNode("host2"));
        freeSpaceByNodes = createFreeSpaceByNodesMap("91000", "170000");

        when(resourceService.getAllByStackId(STACK_ID)).thenReturn(emptySet());
        when(stackUtil.collectNodesWithDiskData(stack)).thenReturn(nodes);
        when(gatewayConfigService.getAllGatewayConfigs(stack)).thenReturn(gatewayConfigs);
        lenient().when(hostOrchestrator.runShellCommandOnNodes(any(OrchestratorRunParams.class))).thenReturn(freeSpaceByNodes);
        lenient().when(mockInstanceMetaDataService.getAllNotTerminatedInstanceMetadataViewsByStackId(STACK_ID)).thenReturn(emptyList());
        lenient().doAnswer(invocation -> {
            Supplier<?> supplier = invocation.getArgument(0, Supplier.class);
            RuntimeException lastFailure = null;
            for (int attempt = 0; attempt < 5; attempt++) {
                try {
                    return supplier.get();
                } catch (RuntimeException e) {
                    if (!hasActionFailedExceptionInCauseChain(e)) {
                        throw e;
                    }
                    lastFailure = e;
                }
            }
            throw lastFailure;
        }).when(retry).testWith2SecDelayMax5Times(any(Supplier.class));
    }

    private boolean hasActionFailedExceptionInCauseChain(Throwable throwable) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            if (current instanceof Retry.ActionFailedException) {
                return true;
            }
        }
        return false;
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldNotRetryWhenOrchestratorFailureHasActionFailedExceptionCause() {
        CloudbreakServiceException failure = new CloudbreakServiceException("Failed to get free disk space on hosts. Reason: salt error",
                new Retry.ActionFailedException("Salt run command on hosts failed"));
        when(hostOrchestrator.runShellCommandOnNodes(any(OrchestratorRunParams.class))).thenThrow(failure);

        CloudbreakServiceException thrown = assertThrows(CloudbreakServiceException.class, () -> underTest.validateFreeSpaceForUpgrade(stack, 100L));

        assertSame(failure, thrown);
        verify(hostOrchestrator, times(1)).runShellCommandOnNodes(any(OrchestratorRunParams.class));
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldNotThrowExceptionWhenThereAreEnoughFreeSpaceForUpgrade() {
        underTest.validateFreeSpaceForUpgrade(stack, 9000L);
        verifyMocks();
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldThrowExceptionWhenThereAreNoEnoughFreeSpaceAndTheRequiredSpaceIsReturnedInMb() {
        Exception exception = assertThrows(UpgradeValidationFailedException.class, () -> underTest.validateFreeSpaceForUpgrade(stack, 92000L));
        assertEquals("There is not enough free space on the nodes to perform upgrade operation. The required and the available free space by nodes: host1: "
                        + "required free space is: 225 MB and the available free space is: 89 MB, "
                        + "host2: required free space is: 314 MB and the available free space is: 166 MB",
                exception.getMessage());
        verifyMocks();
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldThrowExceptionWhenThereAreNoEnoughFreeSpaceAndTheRequiredSpaceIsReturnedInGb() {
        Exception exception = assertThrows(UpgradeValidationFailedException.class, () -> underTest.validateFreeSpaceForUpgrade(stack, 1750000L));
        assertEquals("There is not enough free space on the nodes to perform upgrade operation. The required and the available free space by nodes: host1: "
                        + "required free space is: 4.2 GB and the available free space is: 89 MB, "
                        + "host2: required free space is: 5.8 GB and the available free space is: 166 MB",
                exception.getMessage());
        verifyMocks();
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldRetryOnlyTheFailedNodesAndPassWhenTheyRecover() {
        when(hostOrchestrator.runShellCommandOnNodes(any(OrchestratorRunParams.class)))
                .thenReturn(createFreeSpaceByNodesMap("23423423", "false"))
                .thenReturn(Map.of("host2", "170000"));

        underTest.validateFreeSpaceForUpgrade(stack, 100L);

        ArgumentCaptor<OrchestratorRunParams> paramCaptor = ArgumentCaptor.forClass(OrchestratorRunParams.class);
        verify(hostOrchestrator, times(2)).runShellCommandOnNodes(paramCaptor.capture());
        assertThat(hostnames(paramCaptor.getAllValues().get(0).nodes())).containsExactlyInAnyOrder("host1", "host2");
        assertThat(hostnames(paramCaptor.getAllValues().get(1).nodes())).containsExactly("host2");
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldThrowExceptionWhenMinionIsNotRespondingAfterRetries() {
        when(hostOrchestrator.runShellCommandOnNodes(any(OrchestratorRunParams.class))).thenReturn(createFreeSpaceByNodesMap("23423423", "false"));

        Exception exception = assertThrows(UpgradeValidationFailedException.class, () -> underTest.validateFreeSpaceForUpgrade(stack, 100L));

        assertEquals("Failed to get free disk space from nodes because their Salt minion is not responding: [host2]. " +
                "Please make sure these nodes are running and the salt-minion service is healthy on them, " +
                "or repair the nodes, then retry the operation.", exception.getMessage());
        ArgumentCaptor<OrchestratorRunParams> paramCaptor = ArgumentCaptor.forClass(OrchestratorRunParams.class);
        verify(hostOrchestrator, times(5)).runShellCommandOnNodes(paramCaptor.capture());
        assertThat(hostnames(paramCaptor.getAllValues().get(4).nodes())).containsExactly("host2");
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldThrowExceptionWithOutputWhenMinionIsRespondingButTheOutputIsUnexpected() {
        when(hostOrchestrator.runShellCommandOnNodes(any(OrchestratorRunParams.class))).thenReturn(createFreeSpaceByNodesMap("23423423", "df: something"));

        Exception exception = assertThrows(UpgradeValidationFailedException.class, () -> underTest.validateFreeSpaceForUpgrade(stack, 100L));

        assertEquals("Failed to get free disk space from nodes due to unexpected command output: {host2=df: something}", exception.getMessage());
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldTruncateTheUnexpectedCommandOutput() {
        String longOutput = "x".repeat(300);
        when(hostOrchestrator.runShellCommandOnNodes(any(OrchestratorRunParams.class))).thenReturn(createFreeSpaceByNodesMap("23423423", longOutput));

        Exception exception = assertThrows(UpgradeValidationFailedException.class, () -> underTest.validateFreeSpaceForUpgrade(stack, 100L));

        assertEquals("Failed to get free disk space from nodes due to unexpected command output: {host2=" + "x".repeat(97) + "...}",
                exception.getMessage());
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldTreatHostMissingFromTheResultAsFailed() {
        when(hostOrchestrator.runShellCommandOnNodes(any(OrchestratorRunParams.class))).thenReturn(Map.of("host1", "23423423"));

        Exception exception = assertThrows(UpgradeValidationFailedException.class, () -> underTest.validateFreeSpaceForUpgrade(stack, 100L));

        assertEquals("Failed to get free disk space from nodes because their Salt minion is not responding: [host2]. " +
                "Please make sure these nodes are running and the salt-minion service is healthy on them, " +
                "or repair the nodes, then retry the operation.", exception.getMessage());
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldReportBothUnresponsiveAndBadOutputNodes() {
        when(hostOrchestrator.runShellCommandOnNodes(any(OrchestratorRunParams.class))).thenReturn(createFreeSpaceByNodesMap("false", "df: something"));

        Exception exception = assertThrows(UpgradeValidationFailedException.class, () -> underTest.validateFreeSpaceForUpgrade(stack, 100L));

        assertEquals("Failed to get free disk space from nodes because their Salt minion is not responding: [host1]. " +
                "Please make sure these nodes are running and the salt-minion service is healthy on them, " +
                "or repair the nodes, then retry the operation. " +
                "Failed to get free disk space from nodes due to unexpected command output: {host2=df: something}", exception.getMessage());
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldPropagateOrchestratorException() {
        when(hostOrchestrator.runShellCommandOnNodes(any(OrchestratorRunParams.class))).thenThrow(new CloudbreakServiceException("salt error"));

        assertThrows(CloudbreakServiceException.class, () -> underTest.validateFreeSpaceForUpgrade(stack, 100L));

        verify(hostOrchestrator).runShellCommandOnNodes(any(OrchestratorRunParams.class));
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldThrowExceptionWhenThereAreStoppedInstances() {
        String stoppedInstanceId = "some-instance-id";
        InstanceMetadataView stoppedInstance = mock(InstanceMetadataView.class);
        when(stoppedInstance.getInstanceStatus()).thenReturn(STOPPED);
        when(stoppedInstance.getInstanceId()).thenReturn(stoppedInstanceId);
        when(mockInstanceMetaDataService.getAllNotTerminatedInstanceMetadataViewsByStackId(STACK_ID)).thenReturn(List.of(stoppedInstance));
        Exception exception = assertThrows(UpgradeValidationFailedException.class, () -> underTest.validateFreeSpaceForUpgrade(stack, 100L));
        assertEquals("Failed to get free disk space from nodes due to their stopped state: [" + stoppedInstanceId + "]. " +
                "Please start these instances and retry this operation.", exception.getMessage());
        verifyMocks();
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldReportStoppedAndUnresponsiveInstancesTogetherAndSkipTheStoppedNode() {
        when(mockInstanceMetaDataService.getAllNotTerminatedInstanceMetadataViewsByStackId(STACK_ID))
                .thenReturn(List.of(createMetadata("instance-host1", STOPPED), createMetadata("instance-host2", SERVICES_HEALTHY)));
        when(hostOrchestrator.runShellCommandOnNodes(any(OrchestratorRunParams.class))).thenReturn(Map.of("host2", "false"));

        Exception exception = assertThrows(UpgradeValidationFailedException.class, () -> underTest.validateFreeSpaceForUpgrade(stack, 100L));

        assertEquals("Failed to get free disk space from nodes due to their stopped state: [instance-host1]. " +
                "Please start these instances and retry this operation. " +
                "Failed to get free disk space from nodes because their Salt minion is not responding: [host2]. " +
                "Please make sure these nodes are running and the salt-minion service is healthy on them, " +
                "or repair the nodes, then retry the operation.", exception.getMessage());
        ArgumentCaptor<OrchestratorRunParams> paramCaptor = ArgumentCaptor.forClass(OrchestratorRunParams.class);
        verify(hostOrchestrator, times(5)).runShellCommandOnNodes(paramCaptor.capture());
        paramCaptor.getAllValues().forEach(params -> assertThat(hostnames(params.nodes())).containsExactly("host2"));
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldNotCallSaltWhenAllNodesBelongToStoppedInstances() {
        when(mockInstanceMetaDataService.getAllNotTerminatedInstanceMetadataViewsByStackId(STACK_ID))
                .thenReturn(List.of(createMetadata("instance-host1", STOPPED), createMetadata("instance-host2", STOPPED)));

        Exception exception = assertThrows(UpgradeValidationFailedException.class, () -> underTest.validateFreeSpaceForUpgrade(stack, 100L));

        assertThat(exception.getMessage()).startsWith("Failed to get free disk space from nodes due to their stopped state: [instance-host1, instance-host2]. ");
        verify(hostOrchestrator, never()).runShellCommandOnNodes(any(OrchestratorRunParams.class));
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldSkipOrchestrationFailedInstances() {
        when(mockInstanceMetaDataService.getAllNotTerminatedInstanceMetadataViewsByStackId(STACK_ID))
                .thenReturn(List.of(createMetadata("instance-host1", ORCHESTRATION_FAILED), createMetadata("instance-host2", SERVICES_HEALTHY)));
        when(hostOrchestrator.runShellCommandOnNodes(any(OrchestratorRunParams.class))).thenReturn(Map.of("host2", "170000"));

        underTest.validateFreeSpaceForUpgrade(stack, 100L);

        ArgumentCaptor<OrchestratorRunParams> paramCaptor = ArgumentCaptor.forClass(OrchestratorRunParams.class);
        verify(hostOrchestrator, times(1)).runShellCommandOnNodes(paramCaptor.capture());
        assertThat(hostnames(paramCaptor.getValue().nodes())).containsExactly("host2");
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldReportFailedNodesWhenOrchestratorFailsAfterANodeAlreadyFailed() {
        when(hostOrchestrator.runShellCommandOnNodes(any(OrchestratorRunParams.class)))
                .thenReturn(createFreeSpaceByNodesMap("23423423", "false"))
                .thenThrow(new CloudbreakServiceException("salt error"));

        Exception exception = assertThrows(UpgradeValidationFailedException.class, () -> underTest.validateFreeSpaceForUpgrade(stack, 100L));

        assertEquals("Failed to get free disk space from nodes because their Salt minion is not responding: [host2]. " +
                "Please make sure these nodes are running and the salt-minion service is healthy on them, " +
                "or repair the nodes, then retry the operation.", exception.getMessage());
        verify(hostOrchestrator, times(2)).runShellCommandOnNodes(any(OrchestratorRunParams.class));
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldReportStoppedInstancesWhenOrchestratorFails() {
        when(mockInstanceMetaDataService.getAllNotTerminatedInstanceMetadataViewsByStackId(STACK_ID))
                .thenReturn(List.of(createMetadata("instance-host1", STOPPED), createMetadata("instance-host2", SERVICES_HEALTHY)));
        when(hostOrchestrator.runShellCommandOnNodes(any(OrchestratorRunParams.class))).thenThrow(new CloudbreakServiceException("salt error"));

        Exception exception = assertThrows(UpgradeValidationFailedException.class, () -> underTest.validateFreeSpaceForUpgrade(stack, 100L));

        assertEquals("Failed to get free disk space from nodes due to their stopped state: [instance-host1]. " +
                "Please start these instances and retry this operation.", exception.getMessage());
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldSkipOrchestrationFailedInstancesWithoutInstanceId() {
        when(mockInstanceMetaDataService.getAllNotTerminatedInstanceMetadataViewsByStackId(STACK_ID))
                .thenReturn(List.of(createMetadata(null, "host1", ORCHESTRATION_FAILED), createMetadata("instance-host2", SERVICES_HEALTHY)));
        when(hostOrchestrator.runShellCommandOnNodes(any(OrchestratorRunParams.class))).thenReturn(Map.of("host2", "170000"));

        underTest.validateFreeSpaceForUpgrade(stack, 100L);

        ArgumentCaptor<OrchestratorRunParams> paramCaptor = ArgumentCaptor.forClass(OrchestratorRunParams.class);
        verify(hostOrchestrator, times(1)).runShellCommandOnNodes(paramCaptor.capture());
        assertThat(hostnames(paramCaptor.getValue().nodes())).containsExactly("host2");
    }

    @Test
    void testValidateFreeSpaceForUpgradeShouldSkipRequestedInstancesWithoutInstanceId() {
        when(mockInstanceMetaDataService.getAllNotTerminatedInstanceMetadataViewsByStackId(STACK_ID))
                .thenReturn(List.of(createMetadata(null, "host1", REQUESTED), createMetadata("instance-host2", SERVICES_HEALTHY)));
        when(hostOrchestrator.runShellCommandOnNodes(any(OrchestratorRunParams.class))).thenReturn(Map.of("host2", "170000"));

        underTest.validateFreeSpaceForUpgrade(stack, 100L);

        ArgumentCaptor<OrchestratorRunParams> paramCaptor = ArgumentCaptor.forClass(OrchestratorRunParams.class);
        verify(hostOrchestrator, times(1)).runShellCommandOnNodes(paramCaptor.capture());
        assertThat(hostnames(paramCaptor.getValue().nodes())).containsExactly("host2");
    }

    private InstanceMetadataView createMetadata(String instanceId, InstanceStatus status) {
        return createMetadata(instanceId, instanceId == null ? null : instanceId.replace("instance-", ""), status);
    }

    private InstanceMetadataView createMetadata(String instanceId, String fqdn, InstanceStatus status) {
        InstanceMetaData metaData = new InstanceMetaData();
        metaData.setInstanceId(instanceId);
        metaData.setDiscoveryFQDN(fqdn);
        metaData.setInstanceStatus(status);
        return metaData;
    }

    private void verifyMocks() {
        verify(resourceService).getAllByStackId(STACK_ID);
        verify(stackUtil).collectNodesWithDiskData(stack);
        verify(gatewayConfigService).getAllGatewayConfigs(stack);
        ArgumentCaptor<OrchestratorRunParams> paramCaptor = ArgumentCaptor.forClass(OrchestratorRunParams.class);
        verify(hostOrchestrator).runShellCommandOnNodes(paramCaptor.capture());
        OrchestratorRunParams params = paramCaptor.getValue();
        assertThat(params.nodes()).isEqualTo(nodes);
        assertThat(params.gatewayConfigs()).isEqualTo(gatewayConfigs);
        assertThat(params.command()).contains("df -k");
    }

    private Set<String> hostnames(Set<Node> nodeSet) {
        return nodeSet.stream().map(Node::getHostname).collect(Collectors.toSet());
    }

    private Node createNode(String hostname) {
        return new Node("10.0.0.1", "1.1.1.1", "instance-" + hostname, "m5.large", hostname, "hg");
    }

    private Map<String, String> createFreeSpaceByNodesMap(String freeSpaceOnHost1, String freeSpaceOnHost2) {
        return Map.of(
                "host1", freeSpaceOnHost1,
                "host2", freeSpaceOnHost2);
    }

    private Stack createStack() {
        Stack stack = new Stack();
        stack.setId(STACK_ID);
        stack.setInstanceGroups(createInstanceGroups());
        return stack;
    }

    private Set<InstanceGroup> createInstanceGroups() {
        return Set.of(
                createInstanceGroup(InstanceGroupType.CORE, "host1"),
                createInstanceGroup(InstanceGroupType.GATEWAY, "host2")
        );
    }

    private InstanceGroup createInstanceGroup(InstanceGroupType instanceGroupType, String hostname) {
        InstanceGroup instanceGroup = new InstanceGroup();
        instanceGroup.setInstanceGroupType(instanceGroupType);
        instanceGroup.setInstanceMetaData(Collections.singleton(createInstanceMetaData(hostname)));
        return instanceGroup;
    }

    private InstanceMetaData createInstanceMetaData(String hostname) {
        InstanceMetaData instanceMetaData = new InstanceMetaData();
        instanceMetaData.setDiscoveryFQDN(hostname);
        return instanceMetaData;
    }
}
