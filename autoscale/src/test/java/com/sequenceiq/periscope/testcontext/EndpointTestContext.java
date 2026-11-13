package com.sequenceiq.periscope.testcontext;

import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Profile;

@TestConfiguration
@EntityScan(basePackages = {"com.sequenceiq.periscope"})
@Profile("test")
public class EndpointTestContext {
}
