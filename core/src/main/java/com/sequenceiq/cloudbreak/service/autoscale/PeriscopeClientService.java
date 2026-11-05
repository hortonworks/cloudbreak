package com.sequenceiq.cloudbreak.service.autoscale;

import java.util.List;

import jakarta.inject.Inject;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.ServerErrorException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.auth.crn.Crn;
import com.sequenceiq.periscope.api.endpoint.v1.DistroXAutoScaleClusterV1Endpoint;
import com.sequenceiq.periscope.api.endpoint.v1.DistroXAutoScaleYarnRecommendationV1Endpoint;
import com.sequenceiq.periscope.api.model.DistroXAutoScaleYarnRecommendationResponse;
import com.sequenceiq.periscope.api.model.DistroXAutoscaleClusterServerCertUpdateRequest;

@Service
public class PeriscopeClientService {

    private static final Logger LOGGER = LoggerFactory.getLogger(PeriscopeClientService.class);

    @Inject
    private DistroXAutoScaleYarnRecommendationV1Endpoint distroXAutoScaleYarnRecommendationV1Endpoint;

    @Inject
    private DistroXAutoScaleClusterV1Endpoint distroXAutoScaleClusterV1Endpoint;

    public List<String> getYarnRecommendedInstanceIds(String resourceCrn) throws Exception {
        DistroXAutoScaleYarnRecommendationResponse distroXAutoScaleYarnRecommendationResponse =
                distroXAutoScaleYarnRecommendationV1Endpoint.getYarnRecommendation(resourceCrn);
        return distroXAutoScaleYarnRecommendationResponse.getDecommissionNodeIds();
    }

    public void updateServerCertificateInPeriscope(String resourceCrn, String newServerCert) {
        DistroXAutoscaleClusterServerCertUpdateRequest request = new DistroXAutoscaleClusterServerCertUpdateRequest();
        request.setCrn(resourceCrn);
        request.setNewServerCert(newServerCert);
        ThreadBasedUserCrnProvider.doAsInternalActor(
                () -> distroXAutoScaleClusterV1Endpoint.updateServerCertificate(request));
    }

    @Retryable(value = { ServerErrorException.class, ProcessingException.class }, maxAttempts = 3, backoff = @Backoff(delay = 1000, multiplier = 2))
    public void deleteClusterInPeriscope(String stackCrn) {
        LOGGER.info("Deleting cluster '{}' from periscope", stackCrn);
        ThreadBasedUserCrnProvider.doAsInternalActor(
                () -> distroXAutoScaleClusterV1Endpoint.deleteClusterInternal(stackCrn), Crn.safeFromString(stackCrn).getAccountId());
    }
}
