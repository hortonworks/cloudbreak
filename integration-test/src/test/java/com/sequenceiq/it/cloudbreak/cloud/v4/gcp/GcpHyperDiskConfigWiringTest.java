package com.sequenceiq.it.cloudbreak.cloud.v4.gcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.cloud.gcp.conf.GcpInstanceTypeHyperDiskConfig;

class GcpHyperDiskConfigWiringTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner().withUserConfiguration(WiringConfig.class);

    @Test
    void testHyperDiskConfigIsInjectableAndBoundFromYaml() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            GcpInstanceTypeHyperDiskConfig config = context.getBean(Consumer.class).hyperDiskConfig;

            assertThat(config.isHyperdiskBalancedSupportedForAllInstanceType(List.of("n4-standard-2")).getLeft()).isTrue();
            assertThat(config.isHyperdiskBalancedSupportedForAllInstanceType(List.of("n4-standard-2")).getRight()).isFalse();
            assertThat(config.isHyperdiskBalancedSupportedForAllInstanceType(List.of("e2-standard-2")).getLeft()).isFalse();
            assertThat(config.isHyperdiskBalancedSupportedForAllInstanceType(List.of("e2-standard-2")).getRight()).isTrue();
        });
    }

    @Configuration
    @Import({GcpHyperDiskConfiguration.class, Consumer.class})
    static class WiringConfig {
    }

    @Component
    static class Consumer {

        @Inject
        private GcpInstanceTypeHyperDiskConfig hyperDiskConfig;
    }
}
