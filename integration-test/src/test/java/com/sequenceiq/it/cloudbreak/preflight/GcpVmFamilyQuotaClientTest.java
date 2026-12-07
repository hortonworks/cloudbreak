package com.sequenceiq.it.cloudbreak.preflight;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.sequenceiq.cloudbreak.common.json.JsonUtil;

class GcpVmFamilyQuotaClientTest {

    private static final String QUOTA_INFO = """
            {
                "dimensionsInfos": [
                    {"dimensions": {"vm_family": "C3D", "region": "us-west1"}, "details": {"value": "500"}},
                    {"dimensions": {"vm_family": "C3D"}, "details": {"value": "100"}},
                    {"dimensions": {"region": "us-west1", "vm_family": "N4"}, "details": {"value": "3000"}},
                    {"dimensions": {"vm_family": "N4"}, "details": {"value": "500"}},
                    {"dimensions": {"vm_family": "C4"}, "details": {"value": "500"}},
                    {"dimensions": {"vm_family": "C3A"}, "details": {"value": "-1"}},
                    {"dimensions": {"vm_family": "N5D"}, "details": {}},
                    {"dimensions": {"region": "us-east1", "vm_family": "C4D"}, "details": {"value": "900"}},
                    {"dimensions": {}, "details": {}}
                ]
            }
            """;

    @Test
    void testFindLimitPrefersRegionalOverGlobalValue() throws IOException {
        JsonNode quotaInfo = JsonUtil.readTree(QUOTA_INFO);

        assertThat(GcpVmFamilyQuotaClient.findLimit(quotaInfo, "us-west1", "c3d")).contains(500.0);
        assertThat(GcpVmFamilyQuotaClient.findLimit(quotaInfo, "us-west1", "n4")).contains(3000.0);
    }

    @Test
    void testFindLimitFallsBackToGlobalValueWithoutRegionalOverride() throws IOException {
        JsonNode quotaInfo = JsonUtil.readTree(QUOTA_INFO);

        assertThat(GcpVmFamilyQuotaClient.findLimit(quotaInfo, "us-west1", "c4")).contains(500.0);
    }

    @Test
    void testFindLimitTreatsNegativeValueAsUnlimited() throws IOException {
        JsonNode quotaInfo = JsonUtil.readTree(QUOTA_INFO);

        assertThat(GcpVmFamilyQuotaClient.findLimit(quotaInfo, "us-west1", "c3a")).contains(Double.MAX_VALUE);
    }

    @Test
    void testFindLimitIsEmptyWhenNoValueOrOtherRegionOnly() throws IOException {
        JsonNode quotaInfo = JsonUtil.readTree(QUOTA_INFO);

        assertThat(GcpVmFamilyQuotaClient.findLimit(quotaInfo, "us-west1", "n5d")).isEmpty();
        assertThat(GcpVmFamilyQuotaClient.findLimit(quotaInfo, "us-west1", "c4d")).isEmpty();
        assertThat(GcpVmFamilyQuotaClient.findLimit(quotaInfo, "us-west1", "z9")).isEmpty();
    }

    @Test
    void testMachineFamilyAndNameAreParsedFromMachineTypeUrl() {
        String name = GcpVmFamilyQuotaClient.machineTypeName("https://www.googleapis.com/compute/v1/projects/p/zones/us-west1-a/machineTypes/c3d-highcpu-8");

        assertThat(name).isEqualTo("c3d-highcpu-8");
        assertThat(GcpVmFamilyQuotaClient.machineFamily(name)).isEqualTo("c3d");
        assertThat(GcpVmFamilyQuotaClient.machineFamily("n2d-custom-4-8192")).isEqualTo("n2d");
    }

    @Test
    void testOnlyRunningLikeStatusesCountAgainstQuota() {
        assertThat(GcpVmFamilyQuotaClient.isCountedAgainstQuota("RUNNING")).isTrue();
        assertThat(GcpVmFamilyQuotaClient.isCountedAgainstQuota("STAGING")).isTrue();
        assertThat(GcpVmFamilyQuotaClient.isCountedAgainstQuota("TERMINATED")).isFalse();
        assertThat(GcpVmFamilyQuotaClient.isCountedAgainstQuota("SUSPENDED")).isFalse();
    }
}
