package com.sequenceiq.datalake.service.sdx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.StackV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.instancegroup.InstanceGroupV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.instancegroup.instancemetadata.InstanceMetaDataV4Response;
import com.sequenceiq.cloudbreak.common.exception.CloudbreakServiceException;
import com.sequenceiq.datalake.entity.SdxCluster;

@ExtendWith(MockitoExtension.class)
class UnhealthyInstancesMessageBuilderTest {

    private static final int MAX_LISTED_INSTANCES = 10;

    private static final int MAX_REASON_LENGTH = 200;

    private static final String HEADER_PREFIX = "Unhealthy instances (";

    @Mock
    private CloudbreakStackService cloudbreakStackService;

    @InjectMocks
    private UnhealthyInstancesMessageBuilder underTest;

    private SdxCluster sdxCluster;

    @BeforeEach
    void setUp() {
        sdxCluster = new SdxCluster();
        sdxCluster.setClusterName("clusterName");
        ReflectionTestUtils.setField(underTest, "maxListedInstances", MAX_LISTED_INSTANCES);
        ReflectionTestUtils.setField(underTest, "maxReasonLength", MAX_REASON_LENGTH);
    }

    @Test
    void describeListsUnhealthyAndStoppedInstancesSortedAndOmitsHealthyOnesAndBlankReasons() {
        StackV4Response stack = stack(
                group("master",
                        instance(fqdn("dl-master1"), "i-2", InstanceStatus.SERVICES_HEALTHY, null),
                        instance(fqdn("dl-master0"), "i-1", InstanceStatus.SERVICES_UNHEALTHY, "Cloudera Manager reports the host as bad")),
                group("idbroker",
                        instance(fqdn("dl-idbroker0"), "i-3", InstanceStatus.STOPPED, null)));
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(stack);

        Optional<String> result = underTest.describe(sdxCluster);

        assertThat(result).contains("Unhealthy instances (2): dl-idbroker0: STOPPED, "
                + "dl-master0: SERVICES_UNHEALTHY (Cloudera Manager reports the host as bad)");
    }

    @Test
    void describeSortsInstancesByShortHostnameAcrossGroups() {
        StackV4Response stack = stack(
                group("master", instance(fqdn("dl-master0"), "i-1", InstanceStatus.FAILED, "master failed")),
                group("idbroker", instance(fqdn("dl-idbroker0"), "i-2", InstanceStatus.FAILED, "idbroker failed")),
                group("gateway", instance(fqdn("dl-gateway0"), "i-3", InstanceStatus.FAILED, "gateway failed")));
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(stack);

        Optional<String> result = underTest.describe(sdxCluster);

        assertThat(result).contains("Unhealthy instances (3): dl-gateway0: FAILED (gateway failed), dl-idbroker0: FAILED (idbroker failed), "
                + "dl-master0: FAILED (master failed)");
    }

    @Test
    void describeSortsInstancesOfTheSameGroupByShortHostname() {
        StackV4Response stack = stack(group("worker",
                instance(fqdn("dl-worker1"), "i-1", InstanceStatus.FAILED, "worker1 failed"),
                instance(fqdn("dl-worker0"), "i-2", InstanceStatus.FAILED, "worker0 failed")));
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(stack);

        Optional<String> result = underTest.describe(sdxCluster);

        assertThat(result).contains("Unhealthy instances (2): dl-worker0: FAILED (worker0 failed), dl-worker1: FAILED (worker1 failed)");
    }

    @Test
    void describeOmitsBlankStatusReason() {
        StackV4Response stack = stack(group("master", instance(fqdn("dl-master0"), "i-1", InstanceStatus.FAILED, "  ")));
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(stack);

        Optional<String> result = underTest.describe(sdxCluster);

        assertThat(result).contains("Unhealthy instances (1): dl-master0: FAILED");
    }

    @Test
    void describeReturnsEmptyWhenTheStackCannotBeFetched() {
        when(cloudbreakStackService.getStack(sdxCluster)).thenThrow(new CloudbreakServiceException("boom"));

        assertThat(underTest.describe(sdxCluster)).isEmpty();
    }

    @Test
    void describeReturnsEmptyWhenNoInstanceIsUnhealthy() {
        StackV4Response stack = stack(group("master",
                instance(fqdn("dl-master0"), "i-1", InstanceStatus.SERVICES_HEALTHY, null),
                instance(fqdn("dl-master1"), "i-2", InstanceStatus.SERVICES_RUNNING, null),
                instance(fqdn("dl-master2"), "i-3", InstanceStatus.TERMINATED, "terminated"),
                instance(fqdn("dl-master3"), "i-4", null, "no status")));
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(stack);

        assertThat(underTest.describe(sdxCluster)).isEmpty();
    }

    @Test
    void describeDoesNotListInstancesThatAreOnlyCreatedOrRequested() {
        StackV4Response stack = stack(group("master",
                instance(fqdn("dl-master0"), "i-1", InstanceStatus.CREATED, null),
                instance(fqdn("dl-master1"), "i-2", InstanceStatus.REQUESTED, null)));
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(stack);

        assertThat(underTest.describe(sdxCluster)).isEmpty();
    }

    @Test
    void describeReturnsEmptyWhenTheStackIsNull() {
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(null);

        assertThat(underTest.describe(sdxCluster)).isEmpty();
    }

    @Test
    void describeReturnsEmptyWhenTheStackHasNoInstanceGroups() {
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(new StackV4Response());

        assertThat(underTest.describe(sdxCluster)).isEmpty();
    }

    @Test
    void describeUsesTheInstanceIdWhenTheFqdnIsMissing() {
        StackV4Response stack = stack(group("master", instance(null, "i-1234", InstanceStatus.FAILED, "no fqdn yet")));
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(stack);

        Optional<String> result = underTest.describe(sdxCluster);

        assertThat(result).contains("Unhealthy instances (1): i-1234: FAILED (no fqdn yet)");
    }

    @Test
    void describeUsesTheInstanceIdWhenTheFqdnIsBlank() {
        StackV4Response stack = stack(group("master", instance("  ", "i-1234", InstanceStatus.FAILED, null)));
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(stack);

        Optional<String> result = underTest.describe(sdxCluster);

        assertThat(result).contains("Unhealthy instances (1): i-1234: FAILED");
    }

    @Test
    void describeShortensTheFqdnToTheHostnameBeforeTheFirstDot() {
        StackV4Response stack = stack(group("idbroker",
                instance("dl-idbroker0.dl.xcu2-8y8x.wl.cloudera.site", "i-1", InstanceStatus.STOPPED, null)));
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(stack);

        Optional<String> result = underTest.describe(sdxCluster);

        assertThat(result).contains("Unhealthy instances (1): dl-idbroker0: STOPPED");
    }

    @Test
    void describeKeepsAnFqdnWithoutDotWhole() {
        StackV4Response stack = stack(group("idbroker", instance("dl-idbroker0", "i-1", InstanceStatus.STOPPED, null)));
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(stack);

        Optional<String> result = underTest.describe(sdxCluster);

        assertThat(result).contains("Unhealthy instances (1): dl-idbroker0: STOPPED");
    }

    @Test
    void describeListsAtMostTenInstancesAndCountsTheRest() {
        StackV4Response stack = stack(group("worker", workers(15, null)));
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(stack);

        String result = underTest.describe(sdxCluster).orElseThrow();

        assertThat(result).isEqualTo("Unhealthy instances (15): " + workerEntries(10) + " and 5 more");
    }

    @Test
    void describeListsExactlyTenInstancesWithoutSuffix() {
        StackV4Response stack = stack(group("worker", workers(10, null)));
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(stack);

        String result = underTest.describe(sdxCluster).orElseThrow();

        assertThat(result).isEqualTo("Unhealthy instances (10): " + workerEntries(10));
        assertThat(result).doesNotContain(" more");
    }

    @Test
    void describeAbbreviatesAReasonLongerThanTheMaximumReasonLength() {
        StackV4Response stack = stack(group("master",
                instance(fqdn("dl-master0"), "i-1", InstanceStatus.FAILED, StringUtils.repeat("z", MAX_REASON_LENGTH + 100))));
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(stack);

        String result = underTest.describe(sdxCluster).orElseThrow();

        String abbreviatedReason = StringUtils.repeat("z", MAX_REASON_LENGTH - 3) + "...";
        assertThat(abbreviatedReason).hasSize(MAX_REASON_LENGTH);
        assertThat(result).isEqualTo("Unhealthy instances (1): dl-master0: FAILED (" + abbreviatedReason + ")");
    }

    @Test
    void describeDoesNotAbbreviateAReasonOfExactlyTheMaximumReasonLength() {
        String reason = StringUtils.repeat("y", MAX_REASON_LENGTH);
        StackV4Response stack = stack(group("master", instance(fqdn("dl-master0"), "i-1", InstanceStatus.FAILED, reason)));
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(stack);

        String result = underTest.describe(sdxCluster).orElseThrow();

        assertThat(result).isEqualTo("Unhealthy instances (1): dl-master0: FAILED (" + reason + ")");
        assertThat(result).doesNotContain("...");
    }

    @Test
    void describePrintsNotAvailableForAMissingHost() {
        StackV4Response stack = stack(group("master", instance(null, null, InstanceStatus.FAILED, null)));
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(stack);

        Optional<String> result = underTest.describe(sdxCluster);

        assertThat(result).contains("Unhealthy instances (1): N/A: FAILED");
    }

    @Test
    void describeRespectsTheConfiguredMaximumOfListedInstances() {
        ReflectionTestUtils.setField(underTest, "maxListedInstances", 2);
        StackV4Response stack = stack(group("worker",
                instance(fqdn("dl-worker0"), "i-1", InstanceStatus.FAILED, null),
                instance(fqdn("dl-worker1"), "i-2", InstanceStatus.FAILED, null),
                instance(fqdn("dl-worker2"), "i-3", InstanceStatus.FAILED, null),
                instance(fqdn("dl-worker3"), "i-4", InstanceStatus.FAILED, null),
                instance(fqdn("dl-worker4"), "i-5", InstanceStatus.FAILED, null)));
        when(cloudbreakStackService.getStack(sdxCluster)).thenReturn(stack);

        Optional<String> result = underTest.describe(sdxCluster);

        assertThat(result).contains("Unhealthy instances (5): dl-worker0: FAILED, dl-worker1: FAILED and 3 more");
    }

    private InstanceMetaDataV4Response[] workers(int count, String reason) {
        return IntStream.range(0, count)
                .mapToObj(i -> instance(fqdn(String.format("dl-worker%02d", i)), "i-" + i, InstanceStatus.SERVICES_UNHEALTHY, reason))
                .toArray(InstanceMetaDataV4Response[]::new);
    }

    private String workerEntries(int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> String.format("dl-worker%02d: SERVICES_UNHEALTHY", i))
                .collect(Collectors.joining(", "));
    }

    private String fqdn(String shortHostname) {
        return shortHostname + ".dl.xcu2-8y8x.wl.cloudera.site";
    }

    private StackV4Response stack(InstanceGroupV4Response... groups) {
        StackV4Response stack = new StackV4Response();
        stack.setInstanceGroups(List.of(groups));
        return stack;
    }

    private InstanceGroupV4Response group(String name, InstanceMetaDataV4Response... instances) {
        InstanceGroupV4Response group = new InstanceGroupV4Response();
        group.setName(name);
        group.setMetadata(new LinkedHashSet<>(List.of(instances)));
        return group;
    }

    private InstanceMetaDataV4Response instance(String fqdn, String instanceId, InstanceStatus status, String statusReason) {
        InstanceMetaDataV4Response instance = new InstanceMetaDataV4Response();
        instance.setDiscoveryFQDN(fqdn);
        instance.setInstanceId(instanceId);
        instance.setInstanceStatus(status);
        instance.setStatusReason(statusReason);
        return instance;
    }
}
