package com.sequenceiq.cloudbreak.util;

import static com.sequenceiq.cloudbreak.constant.AzureConstants.AZURE_VM_UTILS_PACKAGE;
import static com.sequenceiq.cloudbreak.constant.AzureConstants.HYPER_V_GENERATION_TAG;
import static com.sequenceiq.cloudbreak.constant.AzureConstants.HYPER_V_GENERATION_V1;
import static com.sequenceiq.cloudbreak.constant.AzureConstants.HYPER_V_GENERATION_V2;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AzureHyperVGenerationUtilTest {

    @Test
    void testToGenerationWhenGen1Tag() {
        assertEquals(Optional.of(HYPER_V_GENERATION_V1), AzureHyperVGenerationUtil.toGeneration(Map.of(HYPER_V_GENERATION_TAG, "1")));
    }

    @Test
    void testToGenerationWhenGen2Tag() {
        assertEquals(Optional.of(HYPER_V_GENERATION_V2), AzureHyperVGenerationUtil.toGeneration(Map.of(HYPER_V_GENERATION_TAG, "2")));
    }

    @Test
    void testToGenerationWhenTagAbsent() {
        assertTrue(AzureHyperVGenerationUtil.toGeneration(Map.of("release-version", "7.3.1")).isEmpty());
    }

    @Test
    void testToGenerationWhenNoTagsAtAll() {
        assertTrue(AzureHyperVGenerationUtil.toGeneration(null).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "3", "V2", "gen2", "two"})
    void testToGenerationWhenTagValueUnrecognised(String tagValue) {
        assertTrue(AzureHyperVGenerationUtil.toGeneration(Map.of(HYPER_V_GENERATION_TAG, tagValue)).isEmpty());
    }

    @Test
    void testToGenerationOrDefaultWhenUntagged() {
        assertEquals(HYPER_V_GENERATION_V1, AzureHyperVGenerationUtil.toGenerationOrDefault(Map.of("release-version", "7.3.1")));
    }

    @Test
    void testToGenerationOrDefaultWhenGen2Tag() {
        assertEquals(HYPER_V_GENERATION_V2, AzureHyperVGenerationUtil.toGenerationOrDefault(Map.of(HYPER_V_GENERATION_TAG, "2")));
    }

    @Test
    void testToGenerationOrDefaultWhenGen1Tag() {
        assertEquals(HYPER_V_GENERATION_V1, AzureHyperVGenerationUtil.toGenerationOrDefault(Map.of(HYPER_V_GENERATION_TAG, "1")));
    }

    @Test
    void testToGenerationOrDefaultWhenTagValueUnrecognised() {
        assertEquals(HYPER_V_GENERATION_V1, AzureHyperVGenerationUtil.toGenerationOrDefault(Map.of(HYPER_V_GENERATION_TAG, "gen2")));
    }

    @Test
    void testIsAzureVmUtilsInstalledWhenVersionPresent() {
        assertTrue(AzureHyperVGenerationUtil.isAzureVmUtilsInstalled(Map.of(AZURE_VM_UTILS_PACKAGE, "0.6.0-1.el9")));
    }

    @Test
    void testIsAzureVmUtilsInstalledWhenKeyAbsent() {
        assertFalse(AzureHyperVGenerationUtil.isAzureVmUtilsInstalled(Map.of("salt", "3006")));
    }

    @Test
    void testIsAzureVmUtilsInstalledWhenNoPackageVersions() {
        assertFalse(AzureHyperVGenerationUtil.isAzureVmUtilsInstalled(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void testIsAzureVmUtilsInstalledWhenVersionBlank(String version) {
        assertFalse(AzureHyperVGenerationUtil.isAzureVmUtilsInstalled(Map.of(AZURE_VM_UTILS_PACKAGE, version)));
    }
}
