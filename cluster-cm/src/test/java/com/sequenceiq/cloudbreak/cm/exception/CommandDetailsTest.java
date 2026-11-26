package com.sequenceiq.cloudbreak.cm.exception;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.cloudera.api.swagger.model.ApiClusterRef;
import com.cloudera.api.swagger.model.ApiCommand;
import com.cloudera.api.swagger.model.ApiRoleRef;
import com.cloudera.api.swagger.model.ApiServiceRef;

class CommandDetailsTest {

    @Test
    void fromApiCommandTakesClusterNameFromRoleRefWhenClusterRefIsMissing() {
        ApiCommand roleCommand = failedCommand()
                .serviceRef(new ApiServiceRef().clusterName("service-cluster").serviceName("impala"))
                .roleRef(new ApiRoleRef().clusterName("role-cluster").serviceName("impala").roleName("impala-IMPALAD-1"));

        CommandDetails commandDetails = CommandDetails.fromApiCommand(roleCommand);

        assertEquals(Optional.of("role-cluster"), commandDetails.getClusterName());
        assertEquals(Optional.of("impala"), commandDetails.getServiceName());
        assertEquals(Optional.of("impala-IMPALAD-1"), commandDetails.getRoleName());
        assertEquals(CommandDetails.CommandStatus.FAILED, commandDetails.getCommandStatus());
    }

    @Test
    void fromApiCommandTakesClusterNameFromServiceRefWhenClusterRefAndRoleRefAreMissing() {
        ApiCommand serviceCommand = failedCommand()
                .serviceRef(new ApiServiceRef().clusterName("service-cluster").serviceName("impala"));

        CommandDetails commandDetails = CommandDetails.fromApiCommand(serviceCommand);

        assertEquals(Optional.of("service-cluster"), commandDetails.getClusterName());
        assertTrue(commandDetails.getRoleName().isEmpty());
    }

    @Test
    void fromApiCommandPrefersClusterRef() {
        ApiCommand command = failedCommand()
                .clusterRef(new ApiClusterRef().clusterName("cluster"))
                .roleRef(new ApiRoleRef().clusterName("role-cluster").serviceName("impala").roleName("impala-IMPALAD-1"));

        CommandDetails commandDetails = CommandDetails.fromApiCommand(command);

        assertEquals(Optional.of("cluster"), commandDetails.getClusterName());
    }

    @Test
    void fromApiCommandHasNoClusterNameWithoutAnyRef() {
        CommandDetails commandDetails = CommandDetails.fromApiCommand(failedCommand());

        assertTrue(commandDetails.getClusterName().isEmpty());
    }

    private ApiCommand failedCommand() {
        return new ApiCommand().id(1L).name("Start").active(false).success(false).resultMessage("Failed to start role");
    }
}
