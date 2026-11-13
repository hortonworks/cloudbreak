package com.sequenceiq.environment.service.integration.testconfiguration;

import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;

import com.sequenceiq.cloudbreak.service.secret.service.SecretService;
import com.sequenceiq.environment.service.integration.DummySecretService;

@TestConfiguration
@EntityScan(basePackages = {"com.sequenceiq.flow.domain",
        "com.sequenceiq.cloudbreak.rotation",
        "com.sequenceiq.environment",
        "com.sequenceiq.cloudbreak.ha.domain",
        "com.sequenceiq.cloudbreak.structuredevent.domain",
        "com.sequenceiq.notification.domain",
        "com.sequenceiq.stackpatcher.domain",
        "com.sequenceiq.cloudbreak.database"})
@Profile("test")
public class TestConfigurationForServiceIntegration {

    @Bean
    public SecretService secretService() {
        return new DummySecretService();
    }
}