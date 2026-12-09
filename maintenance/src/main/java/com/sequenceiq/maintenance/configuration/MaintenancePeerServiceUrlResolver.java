package com.sequenceiq.maintenance.configuration;

import jakarta.inject.Inject;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.registry.ServiceAddressResolver;
import com.sequenceiq.cloudbreak.registry.ServiceAddressResolvingException;
import com.sequenceiq.maintenance.api.model.MaintenanceSubmitterService;

/**
 * Resolves peer service base URLs (Cloudbreak / Datalake / FreeIPA / Environment) from maintenance's {@code maintenance.*} properties.
 */
@Component
public class MaintenancePeerServiceUrlResolver {

    private final ServiceAddressResolver serviceAddressResolver;

    @Value("${maintenance.cloudbreak.url:}")
    private String cloudbreakUrl;

    @Value("${maintenance.cloudbreak.serviceid:}")
    private String cloudbreakServiceId;

    @Value("${maintenance.cloudbreak.server.contextPath:/cb}")
    private String cloudbreakContextPath;

    @Value("${maintenance.datalake.url:}")
    private String datalakeUrl;

    @Value("${maintenance.datalake.serviceid:}")
    private String datalakeServiceId;

    @Value("${maintenance.datalake.server.contextPath:/dl}")
    private String datalakeContextPath;

    @Value("${maintenance.freeipa.url:}")
    private String freeipaUrl;

    @Value("${maintenance.freeipa.serviceid:}")
    private String freeipaServiceId;

    @Value("${maintenance.freeipa.server.contextPath:/freeipa}")
    private String freeipaContextPath;

    @Value("${maintenance.environment.url:}")
    private String environmentUrl;

    @Value("${maintenance.environment.serviceid:}")
    private String environmentServiceId;

    @Value("${maintenance.environment.server.contextPath:/environmentservice}")
    private String environmentContextPath;

    @Inject
    public MaintenancePeerServiceUrlResolver(ServiceAddressResolver serviceAddressResolver) {
        this.serviceAddressResolver = serviceAddressResolver;
    }

    public String resolveBaseUrl(MaintenanceSubmitterService peerService) throws ServiceAddressResolvingException {
        return switch (peerService) {
            case CLOUDBREAK -> resolve(cloudbreakUrl, cloudbreakServiceId, cloudbreakContextPath);
            case DATALAKE -> resolve(datalakeUrl, datalakeServiceId, datalakeContextPath);
            case FREEIPA -> resolve(freeipaUrl, freeipaServiceId, freeipaContextPath);
        };
    }

    /**
     * The environment service is not a task submitter; maintenance only reads environments and registers notification
     * distribution lists through it.
     */
    public String resolveEnvironmentBaseUrl() throws ServiceAddressResolvingException {
        return resolve(environmentUrl, environmentServiceId, environmentContextPath);
    }

    /**
     * Resolves the host first and appends the context path afterwards: passing {@code url + contextPath} would turn a blank
     * URL into a non-blank path, and the resolver would take that path as an explicit URL and skip service id discovery.
     */
    private String resolve(String url, String serviceId, String contextPath) throws ServiceAddressResolvingException {
        return serviceAddressResolver.resolveUrl(url, "http", serviceId) + contextPath;
    }
}
