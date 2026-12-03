package com.sequenceiq.cloudbreak.cluster.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

class RoleStderrSuffixTest {

    @Test
    void stripRemovesCurrentFormatSuffix() {
        String message = "Failed to start cluster. Command failed." + RoleStderrSuffix.HEADER + "\nhdfs/hdfs-NAMENODE-1:\nCaused by: Address already in use";

        assertEquals("Failed to start cluster. Command failed.", RoleStderrSuffix.strip(message));
    }

    @Test
    void stripRemovesLegacyFormatSuffix() {
        String message = "Failed to start cluster. Role stderr: [hdfs/hdfs-NAMENODE-1: Address already in use]";

        assertEquals("Failed to start cluster.", RoleStderrSuffix.strip(message));
    }

    @Test
    void stripKeepsMessageWithoutSuffix() {
        String message = "Failed to start cluster. Command failed.";

        assertSame(message, RoleStderrSuffix.strip(message));
    }

    @Test
    void stripHandlesNull() {
        assertNull(RoleStderrSuffix.strip(null));
    }
}
