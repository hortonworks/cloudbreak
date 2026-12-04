package com.sequenceiq.cloudbreak.structuredevent.service.telemetry.converter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

import com.cloudera.thunderhead.service.common.usage.UsageProto;
import com.sequenceiq.cloudbreak.structuredevent.event.ClusterDetails;
import com.sequenceiq.cloudbreak.structuredevent.event.StackDetails;
import com.sequenceiq.cloudbreak.structuredevent.event.StructuredFlowEvent;
import com.sequenceiq.cloudbreak.structuredevent.event.StructuredSyncEvent;

public class StructuredEventToCDPStatusDetailsConverterTest {

    private static final int MAX_STRING_LENGTH = 1500;

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(StructuredEventToCDPStatusDetailsConverter.class);

    private StructuredEventToCDPStatusDetailsConverter underTest;

    @BeforeEach
    public void setUp() {
        underTest = new StructuredEventToCDPStatusDetailsConverter();
        ReflectionTestUtils.setField(underTest, "maxStringLength", MAX_STRING_LENGTH);
    }

    @Test
    public void testConvertWithNull() {
        assertNotNull(underTest.convert((StructuredFlowEvent) null), "We should return empty object for not null");
        assertNotNull(underTest.convert((StructuredSyncEvent) null), "We should return empty object for not null");
    }

    @Test
    public void testConversionWithEmptyStructuredEvent() {
        StructuredFlowEvent structuredFlowEvent = new StructuredFlowEvent();

        UsageProto.CDPStatusDetails flowStatusDetails = underTest.convert(structuredFlowEvent);

        assertEquals("", flowStatusDetails.getStackStatus());
        assertEquals("", flowStatusDetails.getStackDetailedStatus());
        assertEquals("", flowStatusDetails.getStackStatusReason());
        assertEquals("", flowStatusDetails.getClusterStatus());
        assertEquals("", flowStatusDetails.getClusterStatusReason());

        StructuredSyncEvent structuredSyncEvent = new StructuredSyncEvent();

        UsageProto.CDPStatusDetails syncStatusDetails = underTest.convert(structuredSyncEvent);

        assertEquals("", syncStatusDetails.getStackStatus());
        assertEquals("", syncStatusDetails.getStackDetailedStatus());
        assertEquals("", syncStatusDetails.getStackStatusReason());
        assertEquals("", syncStatusDetails.getClusterStatus());
        assertEquals("", syncStatusDetails.getClusterStatusReason());
    }

    @Test
    public void testConversionFilledOutValues() {
        StructuredFlowEvent structuredFlowEvent = new StructuredFlowEvent();
        structuredFlowEvent.setStack(createStackDetails());
        structuredFlowEvent.setCluster(createClusterDetails());

        UsageProto.CDPStatusDetails flowStatusDetails = underTest.convert(structuredFlowEvent);

        assertEquals("AVAILABLE", flowStatusDetails.getStackStatus());
        assertEquals("AVAILABLE", flowStatusDetails.getStackDetailedStatus());
        assertEquals("statusreason", flowStatusDetails.getStackStatusReason());
        assertEquals("AVAILABLE", flowStatusDetails.getClusterStatus());
        assertEquals("statusreason", flowStatusDetails.getClusterStatusReason());

        StructuredSyncEvent structuredSyncEvent = new StructuredSyncEvent();
        structuredSyncEvent.setStack(createStackDetails());
        structuredSyncEvent.setCluster(createClusterDetails());

        UsageProto.CDPStatusDetails syncStatusDetails = underTest.convert(structuredSyncEvent);

        assertEquals("AVAILABLE", syncStatusDetails.getStackStatus());
        assertEquals("AVAILABLE", syncStatusDetails.getStackDetailedStatus());
        assertEquals("statusreason", syncStatusDetails.getStackStatusReason());
        assertEquals("AVAILABLE", syncStatusDetails.getClusterStatus());
        assertEquals("statusreason", syncStatusDetails.getClusterStatusReason());
    }

    @Test
    public void testStatusReasonStringTrimming() {
        StructuredFlowEvent structuredFlowEvent = new StructuredFlowEvent();
        StackDetails stackDetails = new StackDetails();
        ClusterDetails clusterDetails = new ClusterDetails();
        structuredFlowEvent.setStack(stackDetails);
        structuredFlowEvent.setCluster(clusterDetails);

        UsageProto.CDPStatusDetails flowStatusDetails = underTest.convert(structuredFlowEvent);

        assertEquals("", flowStatusDetails.getStackStatusReason());
        assertEquals("", flowStatusDetails.getClusterStatusReason());

        stackDetails.setStatusReason("");
        clusterDetails.setStatusReason("");
        flowStatusDetails = underTest.convert(structuredFlowEvent);

        assertEquals("", flowStatusDetails.getStackStatusReason());
        assertEquals("", flowStatusDetails.getClusterStatusReason());

        stackDetails.setStatusReason(StringUtils.repeat("*", 10));
        clusterDetails.setStatusReason(StringUtils.repeat("*", 10));
        flowStatusDetails = underTest.convert(structuredFlowEvent);

        assertEquals(StringUtils.repeat("*", 10), flowStatusDetails.getStackStatusReason());
        assertEquals(StringUtils.repeat("*", 10), flowStatusDetails.getClusterStatusReason());

        stackDetails.setStatusReason(StringUtils.repeat("*", 1500));
        clusterDetails.setStatusReason(StringUtils.repeat("*", 1500));
        flowStatusDetails = underTest.convert(structuredFlowEvent);

        assertEquals(StringUtils.repeat("*", 1500), flowStatusDetails.getStackStatusReason());
        assertEquals(StringUtils.repeat("*", 1500), flowStatusDetails.getClusterStatusReason());

        stackDetails.setStatusReason(StringUtils.repeat("*", 3000));
        clusterDetails.setStatusReason(StringUtils.repeat("*", 3000));
        flowStatusDetails = underTest.convert(structuredFlowEvent);

        assertEquals(StringUtils.repeat("*", MAX_STRING_LENGTH), flowStatusDetails.getStackStatusReason());
        assertEquals(StringUtils.repeat("*", MAX_STRING_LENGTH), flowStatusDetails.getClusterStatusReason());
    }

    @Test
    public void testSyncEventStatusReasonStringTrimming() {
        StructuredSyncEvent structuredSyncEvent = new StructuredSyncEvent();
        StackDetails stackDetails = new StackDetails();
        stackDetails.setStatusReason(StringUtils.repeat("*", 3000));
        ClusterDetails clusterDetails = new ClusterDetails();
        clusterDetails.setStatusReason(StringUtils.repeat("*", 3000));
        structuredSyncEvent.setStack(stackDetails);
        structuredSyncEvent.setCluster(clusterDetails);

        UsageProto.CDPStatusDetails syncStatusDetails = underTest.convert(structuredSyncEvent);

        assertEquals(StringUtils.repeat("*", MAX_STRING_LENGTH), syncStatusDetails.getStackStatusReason());
        assertEquals(StringUtils.repeat("*", MAX_STRING_LENGTH), syncStatusDetails.getClusterStatusReason());
    }

    @Test
    public void testStatusReasonIsTrimmedToConfiguredMaxLength() {
        ReflectionTestUtils.setField(underTest, "maxStringLength", 20);
        StructuredFlowEvent structuredFlowEvent = new StructuredFlowEvent();
        StackDetails stackDetails = createStackDetails();
        stackDetails.setStatusReason(StringUtils.repeat("s", 21));
        ClusterDetails clusterDetails = createClusterDetails();
        clusterDetails.setStatusReason(StringUtils.repeat("c", 20));
        structuredFlowEvent.setStack(stackDetails);
        structuredFlowEvent.setCluster(clusterDetails);

        UsageProto.CDPStatusDetails flowStatusDetails = underTest.convert(structuredFlowEvent);

        assertEquals(StringUtils.repeat("s", 20), flowStatusDetails.getStackStatusReason());
        assertEquals(StringUtils.repeat("c", 20), flowStatusDetails.getClusterStatusReason());
        assertEquals("AVAILABLE", flowStatusDetails.getStackStatus());
        assertEquals("AVAILABLE", flowStatusDetails.getStackDetailedStatus());
        assertEquals("AVAILABLE", flowStatusDetails.getClusterStatus());
    }

    @Test
    public void testRoleStderrSuffixOfStatusReasonIsCutAtMaxLength() {
        ReflectionTestUtils.setField(underTest, "maxStringLength", 40);
        String failure = "Cluster start failed.";
        String statusReason = failure + "\n\nRole stderr:\nhdfs/hdfs-NAMENODE-1:\n" + StringUtils.repeat("Address already in use\n", 100);
        StructuredFlowEvent structuredFlowEvent = new StructuredFlowEvent();
        StackDetails stackDetails = new StackDetails();
        stackDetails.setStatusReason(statusReason);
        ClusterDetails clusterDetails = new ClusterDetails();
        clusterDetails.setStatusReason(statusReason);
        structuredFlowEvent.setStack(stackDetails);
        structuredFlowEvent.setCluster(clusterDetails);

        UsageProto.CDPStatusDetails flowStatusDetails = underTest.convert(structuredFlowEvent);

        assertEquals(statusReason.substring(0, 40), flowStatusDetails.getStackStatusReason());
        assertEquals(statusReason.substring(0, 40), flowStatusDetails.getClusterStatusReason());
    }

    @Test
    public void testConversionWithStackDetailsOnly() {
        StructuredSyncEvent structuredSyncEvent = new StructuredSyncEvent();
        structuredSyncEvent.setStack(createStackDetails());

        UsageProto.CDPStatusDetails syncStatusDetails = underTest.convert(structuredSyncEvent);

        assertEquals("AVAILABLE", syncStatusDetails.getStackStatus());
        assertEquals("AVAILABLE", syncStatusDetails.getStackDetailedStatus());
        assertEquals("statusreason", syncStatusDetails.getStackStatusReason());
        assertEquals("", syncStatusDetails.getClusterStatus());
        assertEquals("", syncStatusDetails.getClusterStatusReason());
    }

    @Test
    public void testConversionWithClusterDetailsOnly() {
        StructuredFlowEvent structuredFlowEvent = new StructuredFlowEvent();
        structuredFlowEvent.setCluster(createClusterDetails());

        UsageProto.CDPStatusDetails flowStatusDetails = underTest.convert(structuredFlowEvent);

        assertEquals("", flowStatusDetails.getStackStatus());
        assertEquals("", flowStatusDetails.getStackDetailedStatus());
        assertEquals("", flowStatusDetails.getStackStatusReason());
        assertEquals("AVAILABLE", flowStatusDetails.getClusterStatus());
        assertEquals("statusreason", flowStatusDetails.getClusterStatusReason());
    }

    @Test
    public void testConversionWithEmptyStackAndClusterDetails() {
        StructuredSyncEvent structuredSyncEvent = new StructuredSyncEvent();
        StackDetails stackDetails = new StackDetails();
        stackDetails.setStatus("");
        stackDetails.setDetailedStatus("");
        structuredSyncEvent.setStack(stackDetails);
        ClusterDetails clusterDetails = new ClusterDetails();
        clusterDetails.setStatus("");
        structuredSyncEvent.setCluster(clusterDetails);

        UsageProto.CDPStatusDetails syncStatusDetails = underTest.convert(structuredSyncEvent);

        assertEquals("", syncStatusDetails.getStackStatus());
        assertEquals("", syncStatusDetails.getStackDetailedStatus());
        assertEquals("", syncStatusDetails.getStackStatusReason());
        assertEquals("", syncStatusDetails.getClusterStatus());
        assertEquals("", syncStatusDetails.getClusterStatusReason());
    }

    @Test
    public void testMaxLengthDefaultsTo1500WhenPropertyIsUnset() {
        contextRunner.run(context -> {
            StructuredEventToCDPStatusDetailsConverter converter = context.getBean(StructuredEventToCDPStatusDetailsConverter.class);

            UsageProto.CDPStatusDetails flowStatusDetails = converter.convert(createFlowEventWithStatusReason(StringUtils.repeat("*", 3000)));

            assertThat(flowStatusDetails.getStackStatusReason()).hasSize(MAX_STRING_LENGTH);
            assertThat(flowStatusDetails.getClusterStatusReason()).hasSize(MAX_STRING_LENGTH);
        });
    }

    @Test
    public void testMaxLengthIsReadFromProperty() {
        contextRunner
                .withPropertyValues("cb.structuredevent.rest.reason.max.char=10")
                .run(context -> {
                    StructuredEventToCDPStatusDetailsConverter converter = context.getBean(StructuredEventToCDPStatusDetailsConverter.class);

                    UsageProto.CDPStatusDetails flowStatusDetails = converter.convert(createFlowEventWithStatusReason(StringUtils.repeat("*", 3000)));

                    assertEquals(StringUtils.repeat("*", 10), flowStatusDetails.getStackStatusReason());
                    assertEquals(StringUtils.repeat("*", 10), flowStatusDetails.getClusterStatusReason());
                });
    }

    private StructuredFlowEvent createFlowEventWithStatusReason(String statusReason) {
        StructuredFlowEvent structuredFlowEvent = new StructuredFlowEvent();
        StackDetails stackDetails = new StackDetails();
        stackDetails.setStatusReason(statusReason);
        ClusterDetails clusterDetails = new ClusterDetails();
        clusterDetails.setStatusReason(statusReason);
        structuredFlowEvent.setStack(stackDetails);
        structuredFlowEvent.setCluster(clusterDetails);
        return structuredFlowEvent;
    }

    private StackDetails createStackDetails() {
        StackDetails stackDetails = new StackDetails();
        stackDetails.setStatus("AVAILABLE");
        stackDetails.setDetailedStatus("AVAILABLE");
        stackDetails.setStatusReason("statusreason");

        return stackDetails;
    }

    private ClusterDetails createClusterDetails() {
        ClusterDetails clusterDetails = new ClusterDetails();
        clusterDetails.setStatus("AVAILABLE");
        clusterDetails.setStatusReason("statusreason");

        return clusterDetails;
    }
}
