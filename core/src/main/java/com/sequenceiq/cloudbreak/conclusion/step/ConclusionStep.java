package com.sequenceiq.cloudbreak.conclusion.step;

import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;

public abstract class ConclusionStep {

    private final Class<? extends ConclusionStep> conclusionStepClass;

    public ConclusionStep() {
        this.conclusionStepClass = getClass();
    }

    public abstract Conclusion check(Long resourceId);

    public Conclusion succeeded() {
        return Conclusion.succeeded(conclusionStepClass);
    }

    public Conclusion failed(String conclusion, String details) {
        return Conclusion.failed(conclusion, details, conclusionStepClass);
    }

    /**
     * The name of the primary gateway for messages: its FQDN, otherwise its IP address, otherwise the Cloudera Manager IP of the stack.
     */
    protected String getGatewayHostName(StackDto stackDto) {
        InstanceMetadataView primaryGateway = stackDto.getPrimaryGatewayInstance();
        if (primaryGateway != null) {
            if (primaryGateway.getDiscoveryFQDN() != null) {
                return primaryGateway.getDiscoveryFQDN();
            }
            String ip = primaryGateway.getIpWrapper(true);
            if (ip != null) {
                return ip;
            }
        }
        return stackDto.getClusterManagerIp();
    }

}
