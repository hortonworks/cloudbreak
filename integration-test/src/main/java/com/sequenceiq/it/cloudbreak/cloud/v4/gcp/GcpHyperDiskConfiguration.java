package com.sequenceiq.it.cloudbreak.cloud.v4.gcp;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

import com.sequenceiq.cloudbreak.cloud.gcp.conf.GcpInstanceTypeHyperDiskConfig;
import com.sequenceiq.cloudbreak.spring.YamlPropertySourceFactory;

@Configuration
@EnableConfigurationProperties(GcpInstanceTypeHyperDiskConfig.class)
@PropertySource(value = "classpath:definitions/gcp-instancetype-hyperdisk-config.yaml", factory = YamlPropertySourceFactory.class)
public class GcpHyperDiskConfiguration {
}
