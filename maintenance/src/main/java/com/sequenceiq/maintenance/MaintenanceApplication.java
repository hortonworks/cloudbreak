package com.sequenceiq.maintenance;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.webmvc.autoconfigure.WebMvcObservationAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.error.ErrorMvcAutoConfiguration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

import com.sequenceiq.cloudbreak.util.BouncyCastleFipsProviderLoader;

@EnableScheduling
@EnableJpaRepositories(basePackages = { "com.sequenceiq.maintenance", "com.sequenceiq.notification" })
@EntityScan(basePackages = { "com.sequenceiq.maintenance", "com.sequenceiq.notification" })
@SpringBootApplication(scanBasePackages = "com.sequenceiq", exclude = { ErrorMvcAutoConfiguration.class, WebMvcObservationAutoConfiguration.class })
@EnableAspectJAutoProxy(proxyTargetClass = true)
public class MaintenanceApplication {

    public static void main(String[] args) {
        BouncyCastleFipsProviderLoader.load();
        SpringApplication.run(MaintenanceApplication.class, args);
    }

}
