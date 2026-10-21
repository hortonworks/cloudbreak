package com.sequenceiq.cloudbreak.job;

import static com.sequenceiq.cloudbreak.cloud.model.HostName.hostName;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.cluster.status.ExtendedHostStatuses;
import com.sequenceiq.cloudbreak.common.type.HealthCheck;
import com.sequenceiq.cloudbreak.common.type.HealthCheckResult;
import com.sequenceiq.cloudbreak.common.type.HealthCheckType;

@ExtendWith(MockitoExtension.class)
class HostHealthServiceTest {

    @InjectMocks
    private HostHealthService underTest;

    @Test
    void healthyHostNamesSkipTheUnhealthyHostsAndTheHostsWithSaltFailure() {
        ExtendedHostStatuses extendedHostStatuses = new ExtendedHostStatuses(Map.of(
                hostName("healthy"), Set.of(hostHealthCheck(HealthCheckResult.HEALTHY)),
                hostName("unhealthy"), Set.of(hostHealthCheck(HealthCheckResult.UNHEALTHY)),
                hostName("saltFailure"), Set.of(hostHealthCheck(HealthCheckResult.HEALTHY))));

        Set<String> result = underTest.getHealthyHostNames(extendedHostStatuses, Set.of("saltFailure"));

        assertEquals(Set.of("healthy"), result);
    }

    private HealthCheck hostHealthCheck(HealthCheckResult result) {
        return new HealthCheck(HealthCheckType.HOST, result, Optional.empty(), List.of());
    }
}
