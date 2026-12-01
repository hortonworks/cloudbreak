package com.sequenceiq.cloudbreak.cloud.gcp.tag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.cloud.TagKeyNormalizer;
import com.sequenceiq.cloudbreak.cloud.gcp.util.GcpLabelUtil;

class CloudPlatformTagKeyNormalizerProviderTest {

    private final GcpLabelUtil gcpLabelUtil = mock(GcpLabelUtil.class);

    private final CloudPlatformTagKeyNormalizerProvider underTest = new CloudPlatformTagKeyNormalizerProvider(gcpLabelUtil);

    @Test
    void azureNormalizerLowerCasesTagKeys() {
        assertThat(underTest.forPlatform("AZURE").normalize("Owner")).isEqualTo("owner");
    }

    @Test
    void azurePlatformNameIsMatchedCaseInsensitively() {
        assertThat(underTest.forPlatform("azure").normalize("Cloudera-Resource-Name")).isEqualTo("cloudera-resource-name");
    }

    @Test
    void gcpNormalizerDelegatesToGcpLabelUtil() {
        when(gcpLabelUtil.transformLabelKeyOrValue("My.Key")).thenReturn("my_key");

        assertThat(underTest.forPlatform("GCP").normalize("My.Key")).isEqualTo("my_key");
    }

    @Test
    void otherPlatformsKeepTagKeysUnchanged() {
        assertThat(underTest.forPlatform("AWS")).isSameAs(TagKeyNormalizer.IDENTITY);
        assertThat(underTest.forPlatform("AWS").normalize("Owner")).isEqualTo("Owner");
    }
}
