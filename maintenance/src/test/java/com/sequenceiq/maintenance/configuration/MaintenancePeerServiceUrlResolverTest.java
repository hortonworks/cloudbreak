package com.sequenceiq.maintenance.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;

import java.util.stream.Stream;

import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.registry.ServiceAddressResolver;
import com.sequenceiq.maintenance.api.model.MaintenanceSubmitterService;

@ExtendWith(MockitoExtension.class)
class MaintenancePeerServiceUrlResolverTest {

    @Mock
    private ServiceAddressResolver serviceAddressResolver;

    @InjectMocks
    private MaintenancePeerServiceUrlResolver underTest;

    @BeforeEach
    void setUp() {
        // Mirrors DNSServiceAddressResolver: an explicit URL wins, otherwise the service id is looked up
        lenient().when(serviceAddressResolver.resolveUrl(anyString(), eq("http"), anyString())).thenAnswer(invocation -> {
            String url = invocation.getArgument(0);
            return StringUtils.isEmpty(url) ? "http://" + invocation.getArgument(2) + ".service.consul:8080" : url;
        });
        configure("cloudbreak", "/cb");
        configure("datalake", "/dl");
        configure("freeipa", "/freeipa");
        configure("environment", "/environmentservice");
    }

    @Test
    void environmentUrlIsDiscoveredFromTheServiceIdWhenTheUrlIsBlank() {
        ReflectionTestUtils.setField(underTest, "environmentServiceId", "environmentservice");

        assertThat(underTest.resolveEnvironmentBaseUrl()).isEqualTo("http://environmentservice.service.consul:8080/environmentservice");
    }

    @Test
    void explicitEnvironmentUrlIsUsedWithTheContextPath() {
        ReflectionTestUtils.setField(underTest, "environmentUrl", "http://localhost:8088");

        assertThat(underTest.resolveEnvironmentBaseUrl()).isEqualTo("http://localhost:8088/environmentservice");
    }

    @ParameterizedTest
    @MethodSource("submitters")
    void submitterUrlIsDiscoveredFromTheServiceIdWhenTheUrlIsBlank(MaintenanceSubmitterService submitter, String prefix, String contextPath) {
        ReflectionTestUtils.setField(underTest, prefix + "ServiceId", prefix + "-service");

        assertThat(underTest.resolveBaseUrl(submitter)).isEqualTo("http://" + prefix + "-service.service.consul:8080" + contextPath);
    }

    @ParameterizedTest
    @MethodSource("submitters")
    void explicitSubmitterUrlIsUsedWithTheContextPath(MaintenanceSubmitterService submitter, String prefix, String contextPath) {
        ReflectionTestUtils.setField(underTest, prefix + "Url", "http://localhost:9999");

        assertThat(underTest.resolveBaseUrl(submitter)).isEqualTo("http://localhost:9999" + contextPath);
    }

    private static Stream<Arguments> submitters() {
        return Stream.of(
                Arguments.of(MaintenanceSubmitterService.CLOUDBREAK, "cloudbreak", "/cb"),
                Arguments.of(MaintenanceSubmitterService.DATALAKE, "datalake", "/dl"),
                Arguments.of(MaintenanceSubmitterService.FREEIPA, "freeipa", "/freeipa"));
    }

    private void configure(String prefix, String contextPath) {
        ReflectionTestUtils.setField(underTest, prefix + "Url", "");
        ReflectionTestUtils.setField(underTest, prefix + "ServiceId", "");
        ReflectionTestUtils.setField(underTest, prefix + "ContextPath", contextPath);
    }
}
