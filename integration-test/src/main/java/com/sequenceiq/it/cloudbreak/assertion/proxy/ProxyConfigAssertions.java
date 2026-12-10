package com.sequenceiq.it.cloudbreak.assertion.proxy;

import static com.sequenceiq.it.cloudbreak.assertion.CBAssertion.multiAssert;

import jakarta.inject.Inject;

import org.springframework.stereotype.Component;

import com.sequenceiq.environment.api.v1.proxy.model.response.ProxyResponse;
import com.sequenceiq.it.cloudbreak.assertion.Assertion;
import com.sequenceiq.it.cloudbreak.dto.distrox.DistroXTestDto;
import com.sequenceiq.it.cloudbreak.dto.environment.EnvironmentTestDto;
import com.sequenceiq.it.cloudbreak.dto.freeipa.FreeIpaTestDto;
import com.sequenceiq.it.cloudbreak.dto.proxy.ProxyTestDto;
import com.sequenceiq.it.cloudbreak.dto.sdx.SdxInternalTestDto;
import com.sequenceiq.it.cloudbreak.exception.TestFailException;
import com.sequenceiq.it.cloudbreak.microservice.CloudbreakClient;
import com.sequenceiq.it.cloudbreak.microservice.EnvironmentClient;
import com.sequenceiq.it.cloudbreak.microservice.FreeIpaClient;
import com.sequenceiq.it.cloudbreak.microservice.SdxClient;

@Component
public class ProxyConfigAssertions {

    @Inject
    private ProxyConfigFileAssertions proxyConfigFileAssertions;

    @Inject
    private ProxyConfigUserDataAssertions proxyConfigUserDataAssertions;

    @Inject
    private ProxyConfigCmAssertions proxyConfigCmAssertions;

    public Assertion<FreeIpaTestDto, FreeIpaClient> validateFreeIpaNoProxyConfig() {
        return multiAssert(
                proxyConfigFileAssertions.validateFreeIpaNoProxyConfigFile(),
                proxyConfigUserDataAssertions.validateFreeIpaUserDataNoProxySettings()
        );
    }

    public Assertion<FreeIpaTestDto, FreeIpaClient> validateFreeIpaProxyConfig(ProxyTestDto proxy) {
        return multiAssert(
                proxyConfigFileAssertions.validateFreeIpaProxyConfigFile(proxy),
                proxyConfigUserDataAssertions.validateFreeIpaUserDataProxySettings(proxy)
        );
    }

    public Assertion<SdxInternalTestDto, SdxClient> validateDatalakeNoProxyConfig() {
        return multiAssert(
                proxyConfigFileAssertions.validateDatalakeNoProxyConfigFile(),
                proxyConfigUserDataAssertions.validateDatalakeUserDataNoProxySettings(),
                proxyConfigCmAssertions.validateDatalakeCmNoProxySettings()
        );
    }

    public Assertion<SdxInternalTestDto, SdxClient> validateDatalakeProxyConfig(ProxyTestDto proxy) {
        return multiAssert(
                proxyConfigFileAssertions.validateDatalakeProxyConfigFile(proxy),
                proxyConfigUserDataAssertions.validateDatalakeUserDataProxySettings(proxy),
                proxyConfigCmAssertions.validateDatalakeCmProxySettings(proxy)
        );
    }

    public Assertion<DistroXTestDto, CloudbreakClient> validateDatahubNoProxyConfig() {
        return multiAssert(
                proxyConfigFileAssertions.validateDatahubNoProxyConfigFile(),
                proxyConfigUserDataAssertions.validateDatahubUserDataNoProxySettings(),
                proxyConfigCmAssertions.validateDatahubCmNoProxySettings()
        );
    }

    public Assertion<DistroXTestDto, CloudbreakClient> validateDatahubProxyConfig(ProxyTestDto proxy) {
        return multiAssert(
                proxyConfigFileAssertions.validateDatahubProxyConfigFile(proxy),
                proxyConfigUserDataAssertions.validateDatahubUserDataProxySettings(proxy),
                proxyConfigCmAssertions.validateDatahubCmProxySettings(proxy)
        );
    }

    public Assertion<EnvironmentTestDto, EnvironmentClient> validateEnvironmentNoProxyConfig() {
        return (testContext, testDto, client) -> {
            ProxyResponse proxyConfig = testDto.getResponse().getProxyConfig();
            if (proxyConfig != null) {
                throw new TestFailException(String.format("The environment '%s' should not have proxy config, but it is associated with '%s'",
                        testDto.getName(), proxyConfig.getName()));
            }
            return testDto;
        };
    }

    public Assertion<EnvironmentTestDto, EnvironmentClient> validateEnvironmentProxyConfig(ProxyTestDto proxy) {
        return (testContext, testDto, client) -> {
            ProxyResponse proxyConfig = testDto.getResponse().getProxyConfig();
            String actualName = proxyConfig == null ? null : proxyConfig.getName();
            if (!proxy.getName().equals(actualName)) {
                throw new TestFailException(String.format("The environment '%s' should be associated with proxy config '%s', but it is associated with '%s'",
                        testDto.getName(), proxy.getName(), actualName));
            }
            return testDto;
        };
    }
}
