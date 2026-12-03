package com.sequenceiq.cloudbreak.conclusion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.conclusion.step.CmResponsivenessConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.CmRoleFailureConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.CmStatusCheckerConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.InfoCollectorConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.NetworkCheckerConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.NodeServicesCheckerConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.SaltCheckerConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.UnresponsiveGatewayConclusionStep;
import com.sequenceiq.cloudbreak.conclusion.step.VmStatusCheckerConclusionStep;

class ConclusionStepTreeFactoryTest {

    @Test
    public void testGetConclusionStepTreeWhenDefaultConclusionCheckerType() {
        ConclusionStepNode rootNode = ConclusionStepTreeFactory.getConclusionStepTree(ConclusionCheckerType.DEFAULT);

        assertNotNull(rootNode);
        assertNull(rootNode.getFailureNode());
        assertEquals(InfoCollectorConclusionStep.class, rootNode.getStepClass());
        ConclusionStepNode saltCheckerStepNode = rootNode.getSuccessNode();
        assertNotNull(saltCheckerStepNode);
        assertEquals(SaltCheckerConclusionStep.class, saltCheckerStepNode.getStepClass());

        ConclusionStepNode cmStatusCheckerStepNode = saltCheckerStepNode.getFailureNode();
        assertNotNull(cmStatusCheckerStepNode);
        assertEquals(CmStatusCheckerConclusionStep.class, cmStatusCheckerStepNode.getStepClass());
        ConclusionStepNode vmStatusCheckerStepNode = cmStatusCheckerStepNode.getFailureNode();
        assertNotNull(vmStatusCheckerStepNode);
        assertEquals(VmStatusCheckerConclusionStep.class, vmStatusCheckerStepNode.getStepClass());
        assertNull(vmStatusCheckerStepNode.getFailureNode());
        ConclusionStepNode unresponsiveGatewayStepNode = vmStatusCheckerStepNode.getSuccessNode();
        assertNotNull(unresponsiveGatewayStepNode);
        assertEquals(UnresponsiveGatewayConclusionStep.class, unresponsiveGatewayStepNode.getStepClass());
        assertNull(unresponsiveGatewayStepNode.getSuccessNode());
        assertNull(unresponsiveGatewayStepNode.getFailureNode());
        ConclusionStepNode networkCheckerStepNode1 = cmStatusCheckerStepNode.getSuccessNode();
        assertNotNull(networkCheckerStepNode1);
        assertEquals(NetworkCheckerConclusionStep.class, networkCheckerStepNode1.getStepClass());
        assertNull(networkCheckerStepNode1.getFailureNode());
        assertNull(networkCheckerStepNode1.getSuccessNode());

        ConclusionStepNode cmResponsivenessStepNode = saltCheckerStepNode.getSuccessNode();
        assertNotNull(cmResponsivenessStepNode);
        assertEquals(CmResponsivenessConclusionStep.class, cmResponsivenessStepNode.getStepClass());
        ConclusionStepNode nodeServicesCheckerStepNode = cmResponsivenessStepNode.getSuccessNode();
        assertNotNull(nodeServicesCheckerStepNode);
        assertEquals(NodeServicesCheckerConclusionStep.class, nodeServicesCheckerStepNode.getStepClass());
        assertNull(nodeServicesCheckerStepNode.getFailureNode());
        ConclusionStepNode nodeServicesAfterUnresponsiveCmStepNode = cmResponsivenessStepNode.getFailureNode();
        assertNotNull(nodeServicesAfterUnresponsiveCmStepNode);
        assertEquals(NodeServicesCheckerConclusionStep.class, nodeServicesAfterUnresponsiveCmStepNode.getStepClass());
        assertNull(nodeServicesAfterUnresponsiveCmStepNode.getFailureNode());
        ConclusionStepNode networkAfterUnresponsiveCmStepNode = nodeServicesAfterUnresponsiveCmStepNode.getSuccessNode();
        assertNotNull(networkAfterUnresponsiveCmStepNode);
        assertEquals(NetworkCheckerConclusionStep.class, networkAfterUnresponsiveCmStepNode.getStepClass());
        assertNull(networkAfterUnresponsiveCmStepNode.getSuccessNode());
        assertNull(networkAfterUnresponsiveCmStepNode.getFailureNode());
        ConclusionStepNode cmRoleFailureStepNode = nodeServicesCheckerStepNode.getSuccessNode();
        assertNotNull(cmRoleFailureStepNode);
        assertEquals(CmRoleFailureConclusionStep.class, cmRoleFailureStepNode.getStepClass());
        ConclusionStepNode networkCheckerStopNode2 = cmRoleFailureStepNode.getSuccessNode();
        assertNotNull(networkCheckerStopNode2);
        assertEquals(NetworkCheckerConclusionStep.class, networkCheckerStopNode2.getStepClass());
        assertNull(networkCheckerStopNode2.getFailureNode());
        assertNull(networkCheckerStopNode2.getSuccessNode());
        ConclusionStepNode networkCheckerFailureNode = cmRoleFailureStepNode.getFailureNode();
        assertNotNull(networkCheckerFailureNode);
        assertEquals(NetworkCheckerConclusionStep.class, networkCheckerFailureNode.getStepClass());
        assertNull(networkCheckerFailureNode.getFailureNode());
        assertNull(networkCheckerFailureNode.getSuccessNode());
    }

    @Test
    public void testGetConclusionStepTreeWhenClusterStopConclusionCheckerType() {
        ConclusionStepNode rootNode = ConclusionStepTreeFactory.getConclusionStepTree(ConclusionCheckerType.CLUSTER_STOP);

        assertNotNull(rootNode);
        assertNull(rootNode.getFailureNode());
        assertEquals(InfoCollectorConclusionStep.class, rootNode.getStepClass());
        ConclusionStepNode saltCheckerStepNode = rootNode.getSuccessNode();
        assertNotNull(saltCheckerStepNode);
        assertEquals(SaltCheckerConclusionStep.class, saltCheckerStepNode.getStepClass());

        ConclusionStepNode cmStatusCheckerStepNode = saltCheckerStepNode.getFailureNode();
        assertNotNull(cmStatusCheckerStepNode);
        assertEquals(CmStatusCheckerConclusionStep.class, cmStatusCheckerStepNode.getStepClass());
        ConclusionStepNode vmStatusCheckerStepNode = cmStatusCheckerStepNode.getFailureNode();
        assertNotNull(vmStatusCheckerStepNode);
        assertEquals(VmStatusCheckerConclusionStep.class, vmStatusCheckerStepNode.getStepClass());
        assertNull(vmStatusCheckerStepNode.getFailureNode());
        ConclusionStepNode unresponsiveGatewayStepNode = vmStatusCheckerStepNode.getSuccessNode();
        assertNotNull(unresponsiveGatewayStepNode);
        assertEquals(UnresponsiveGatewayConclusionStep.class, unresponsiveGatewayStepNode.getStepClass());
        assertNull(unresponsiveGatewayStepNode.getSuccessNode());
        assertNull(unresponsiveGatewayStepNode.getFailureNode());
        ConclusionStepNode networkCheckerStepNode1 = cmStatusCheckerStepNode.getSuccessNode();
        assertNotNull(networkCheckerStepNode1);
        assertEquals(NetworkCheckerConclusionStep.class, networkCheckerStepNode1.getStepClass());
        assertNull(networkCheckerStepNode1.getFailureNode());
        assertNull(networkCheckerStepNode1.getSuccessNode());

        ConclusionStepNode cmResponsivenessStepNode = saltCheckerStepNode.getSuccessNode();
        assertNotNull(cmResponsivenessStepNode);
        assertEquals(CmResponsivenessConclusionStep.class, cmResponsivenessStepNode.getStepClass());
        ConclusionStepNode nodeServicesCheckerStepNode = cmResponsivenessStepNode.getSuccessNode();
        assertNotNull(nodeServicesCheckerStepNode);
        assertEquals(NodeServicesCheckerConclusionStep.class, nodeServicesCheckerStepNode.getStepClass());
        assertNull(nodeServicesCheckerStepNode.getFailureNode());
        ConclusionStepNode nodeServicesAfterUnresponsiveCmStepNode = cmResponsivenessStepNode.getFailureNode();
        assertNotNull(nodeServicesAfterUnresponsiveCmStepNode);
        assertEquals(NodeServicesCheckerConclusionStep.class, nodeServicesAfterUnresponsiveCmStepNode.getStepClass());
        assertNull(nodeServicesAfterUnresponsiveCmStepNode.getFailureNode());
        ConclusionStepNode networkAfterUnresponsiveCmStepNode = nodeServicesAfterUnresponsiveCmStepNode.getSuccessNode();
        assertNotNull(networkAfterUnresponsiveCmStepNode);
        assertEquals(NetworkCheckerConclusionStep.class, networkAfterUnresponsiveCmStepNode.getStepClass());
        assertNull(networkAfterUnresponsiveCmStepNode.getSuccessNode());
        assertNull(networkAfterUnresponsiveCmStepNode.getFailureNode());
        // The failed-role step is intentionally absent for stop flows, so NodeServicesChecker goes straight to the network checker.
        ConclusionStepNode networkCheckerStepNode2 = nodeServicesCheckerStepNode.getSuccessNode();
        assertNotNull(networkCheckerStepNode2);
        assertEquals(NetworkCheckerConclusionStep.class, networkCheckerStepNode2.getStepClass());
        assertNull(networkCheckerStepNode2.getFailureNode());
        assertNull(networkCheckerStepNode2.getSuccessNode());
    }

    @Test
    public void testGetConclusionStepTreeWhenClusterProvisionBeforeSaltBootstrapConclusionCheckerType() {
        ConclusionStepNode rootNode = ConclusionStepTreeFactory.getConclusionStepTree(ConclusionCheckerType.CLUSTER_PROVISION_BEFORE_SALT_BOOTSTRAP);

        assertNotNull(rootNode);
        assertEquals(InfoCollectorConclusionStep.class, rootNode.getStepClass());
        assertNull(rootNode.getFailureNode());
        ConclusionStepNode cmStatusCheckerStepNode = rootNode.getSuccessNode();
        assertNotNull(cmStatusCheckerStepNode);
        assertEquals(CmStatusCheckerConclusionStep.class, cmStatusCheckerStepNode.getStepClass());
        ConclusionStepNode vmStatusCheckerStepNode = cmStatusCheckerStepNode.getFailureNode();
        assertNotNull(vmStatusCheckerStepNode);
        assertEquals(VmStatusCheckerConclusionStep.class, vmStatusCheckerStepNode.getStepClass());
        assertNull(vmStatusCheckerStepNode.getSuccessNode());
        assertNull(vmStatusCheckerStepNode.getFailureNode());

        assertNull(cmStatusCheckerStepNode.getSuccessNode());
    }

    @Test
    public void testGetConclusionStepTreeWhenClusterProvisionAfterSaltBootstrapConclusionCheckerType() {
        ConclusionStepNode rootNode = ConclusionStepTreeFactory.getConclusionStepTree(ConclusionCheckerType.CLUSTER_PROVISION_AFTER_SALT_BOOTSTRAP);

        assertNotNull(rootNode);
        assertEquals(InfoCollectorConclusionStep.class, rootNode.getStepClass());
        assertNull(rootNode.getFailureNode());
        ConclusionStepNode saltCheckerStepNode = rootNode.getSuccessNode();
        assertNotNull(saltCheckerStepNode);
        assertEquals(SaltCheckerConclusionStep.class, saltCheckerStepNode.getStepClass());
        assertNull(saltCheckerStepNode.getSuccessNode());
        ConclusionStepNode cmStatusCheckerStepNode = saltCheckerStepNode.getFailureNode();
        assertNotNull(cmStatusCheckerStepNode);
        assertEquals(CmStatusCheckerConclusionStep.class, cmStatusCheckerStepNode.getStepClass());
        ConclusionStepNode vmStatusCheckerStepNode = cmStatusCheckerStepNode.getFailureNode();
        assertNotNull(vmStatusCheckerStepNode);
        assertEquals(VmStatusCheckerConclusionStep.class, vmStatusCheckerStepNode.getStepClass());
        assertNull(vmStatusCheckerStepNode.getSuccessNode());
        assertNull(vmStatusCheckerStepNode.getFailureNode());

        assertNull(cmStatusCheckerStepNode.getSuccessNode());
    }

    @Test
    public void testGetConclusionStepTreeWhenStackProvisionConclusionCheckerType() {
        ConclusionStepNode rootNode = ConclusionStepTreeFactory.getConclusionStepTree(ConclusionCheckerType.STACK_PROVISION);

        assertNotNull(rootNode);
        assertEquals(InfoCollectorConclusionStep.class, rootNode.getStepClass());
        assertNull(rootNode.getFailureNode());
        ConclusionStepNode vmStatusCheckerStepNode = rootNode.getSuccessNode();
        assertNotNull(vmStatusCheckerStepNode);
        assertEquals(VmStatusCheckerConclusionStep.class, vmStatusCheckerStepNode.getStepClass());
        assertNull(vmStatusCheckerStepNode.getSuccessNode());
        assertNull(vmStatusCheckerStepNode.getFailureNode());
    }
}