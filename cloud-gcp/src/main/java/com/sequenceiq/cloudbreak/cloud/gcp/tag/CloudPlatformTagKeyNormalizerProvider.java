package com.sequenceiq.cloudbreak.cloud.gcp.tag;

import java.util.Locale;

import jakarta.inject.Inject;

import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.cloud.TagKeyNormalizer;
import com.sequenceiq.cloudbreak.cloud.gcp.util.GcpLabelUtil;
import com.sequenceiq.cloudbreak.common.mappable.CloudPlatform;

@Service
public class CloudPlatformTagKeyNormalizerProvider {

    /**
     * Azure tag names are case-insensitive, so {@code Owner} and {@code owner} name the same tag.
     */
    private static final TagKeyNormalizer AZURE_TAG_KEY_NORMALIZER = tagKey -> tagKey.toLowerCase(Locale.ROOT);

    private final GcpLabelUtil gcpLabelUtil;

    @Inject
    public CloudPlatformTagKeyNormalizerProvider(GcpLabelUtil gcpLabelUtil) {
        this.gcpLabelUtil = gcpLabelUtil;
    }

    public TagKeyNormalizer forPlatform(String cloudPlatform) {
        if (CloudPlatform.GCP.name().equalsIgnoreCase(cloudPlatform)) {
            return gcpLabelUtil::transformLabelKeyOrValue;
        } else if (CloudPlatform.AZURE.name().equalsIgnoreCase(cloudPlatform)) {
            return AZURE_TAG_KEY_NORMALIZER;
        }
        return TagKeyNormalizer.IDENTITY;
    }
}
