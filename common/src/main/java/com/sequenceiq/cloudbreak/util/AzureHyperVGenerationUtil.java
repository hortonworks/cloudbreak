package com.sequenceiq.cloudbreak.util;

import static com.sequenceiq.cloudbreak.constant.AzureConstants.AZURE_VM_UTILS_PACKAGE;
import static com.sequenceiq.cloudbreak.constant.AzureConstants.HYPER_V_GENERATION_TAG;
import static com.sequenceiq.cloudbreak.constant.AzureConstants.HYPER_V_GENERATION_V1;
import static com.sequenceiq.cloudbreak.constant.AzureConstants.HYPER_V_GENERATION_V2;

import java.util.Map;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AzureHyperVGenerationUtil {

    private static final Logger LOGGER = LoggerFactory.getLogger(AzureHyperVGenerationUtil.class);

    private AzureHyperVGenerationUtil() {
    }

    /**
     * @return "V1"/"V2" when the image catalog tags declare the Hyper-V generation of an Azure image, empty when they do not. An empty result means
     * the image has no recognised tag and Azure creates the VM as Generation 1. Generation compatibility checks should use
     * {@link #toGenerationOrDefault(Map)} instead.
     */
    public static Optional<String> toGeneration(Map<String, String> tags) {
        String tag = tags == null ? null : tags.get(HYPER_V_GENERATION_TAG);
        if (tag == null) {
            return Optional.empty();
        }
        if ("2".equals(tag)) {
            return Optional.of(HYPER_V_GENERATION_V2);
        }
        if ("1".equals(tag)) {
            return Optional.of(HYPER_V_GENERATION_V1);
        }
        LOGGER.warn("Unrecognised '{}' image tag value: '{}' - skipping Hyper-V generation validation.", HYPER_V_GENERATION_TAG, tag);
        return Optional.empty();
    }

    /**
     * @return "V1"/"V2" when the image catalog tags declare the Hyper-V generation of an Azure image, "V1" when they do not, as Azure creates the VM as
     * Generation 1 for an image without a recognised tag.
     */
    public static String toGenerationOrDefault(Map<String, String> tags) {
        return toGeneration(tags).orElse(HYPER_V_GENERATION_V1);
    }

    /**
     * @return true when the image catalog package versions record the {@code azure-vm-utils} rpm with a non-blank version. The image build adds the key only
     * when the rpm is installed, and NVMe-only Azure instance types need it for stable data disk device names.
     */
    public static boolean isAzureVmUtilsInstalled(Map<String, String> packageVersions) {
        return packageVersions != null && StringUtils.isNotBlank(packageVersions.get(AZURE_VM_UTILS_PACKAGE));
    }
}
