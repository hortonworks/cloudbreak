package com.sequenceiq.maintenance.configuration;

import java.util.HashMap;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.client.WebTarget;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import com.sequenceiq.cloudbreak.client.WebTargetEndpointFactory;
import com.sequenceiq.cloudbreak.registry.ServiceAddressResolvingException;
import com.sequenceiq.environment.api.v1.environment.endpoint.EnvironmentInternalEndpoint;
import com.sequenceiq.environment.client.internal.EnvironmentApiClientConfig;
import com.sequenceiq.environment.client.internal.EnvironmentApiClientParams;
import com.sequenceiq.freeipa.api.client.internal.FreeIpaApiClientConfig;
import com.sequenceiq.freeipa.api.client.internal.FreeIpaApiClientParams;
import com.sequenceiq.maintenance.api.model.MaintenanceSubmitterService;

/**
 * Resolves peer service URLs for maintenance outbound calls: submitter dispatch HTTP and typed API clients
 * (FreeIPA internal API for schedule authorization, environment API for maintenance notifications). Bean methods throw {@link ServiceAddressResolvingException}
 * at startup when a configured endpoint cannot be resolved, matching {@code ServiceEndpointConfig} in other
 * Cloudbreak services.
 */
@Configuration
@Import({ FreeIpaApiClientConfig.class, EnvironmentApiClientConfig.class })
public class MaintenanceServiceEndpointConfig {

    public static final String SUBMITTER_BASE_URLS = "maintenanceSubmitterBaseUrls";

    private final MaintenancePeerServiceUrlResolver peerServiceUrlResolver;

    @Value("${rest.debug:false}")
    private boolean restDebug;

    @Value("${cert.validation:true}")
    private boolean certificateValidation;

    @Value("${cert.ignorePreValidation:true}")
    private boolean ignorePreValidation;

    @Inject
    public MaintenanceServiceEndpointConfig(MaintenancePeerServiceUrlResolver peerServiceUrlResolver) {
        this.peerServiceUrlResolver = peerServiceUrlResolver;
    }

    @Bean(name = SUBMITTER_BASE_URLS)
    public Map<String, String> submitterBaseUrls() throws ServiceAddressResolvingException {
        Map<String, String> urls = new HashMap<>();
        for (MaintenanceSubmitterService submitterService : MaintenanceSubmitterService.values()) {
            registerSubmitter(urls, submitterService, peerServiceUrlResolver.resolveBaseUrl(submitterService));
        }
        return Map.copyOf(urls);
    }

    @Bean
    public FreeIpaApiClientParams freeIpaApiClientParams() throws ServiceAddressResolvingException {
        return new FreeIpaApiClientParams(
                restDebug, certificateValidation, ignorePreValidation,
                peerServiceUrlResolver.resolveBaseUrl(MaintenanceSubmitterService.FREEIPA));
    }

    @Bean
    public EnvironmentApiClientParams environmentApiClientParams() throws ServiceAddressResolvingException {
        return new EnvironmentApiClientParams(
                restDebug, certificateValidation, ignorePreValidation, peerServiceUrlResolver.resolveEnvironmentBaseUrl());
    }

    /**
     * {@link EnvironmentApiClientConfig} exposes only the public endpoints; the internal one (environment lookup by CRN and
     * distribution-list registration) is built on the same web target. Call it inside
     * {@code ThreadBasedUserCrnProvider.doAsInternalActor}.
     */
    @Bean
    public EnvironmentInternalEndpoint environmentInternalEndpoint(WebTarget environmentApiClientWebTarget) {
        return new WebTargetEndpointFactory().createEndpoint(environmentApiClientWebTarget, EnvironmentInternalEndpoint.class);
    }

    private static void registerSubmitter(
            Map<String, String> urls, MaintenanceSubmitterService submitterService, String baseUrl) {
        if (StringUtils.isNotBlank(baseUrl)) {
            urls.put(submitterService.serviceName(), baseUrl);
        }
    }
}
