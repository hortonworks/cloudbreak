package com.sequenceiq.freeipa.controller;

import static com.sequenceiq.authorization.resource.AuthorizationResourceAction.ROTATE_FREEIPA_SECRETS;
import static com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowSecretRotationSupport.withoutMaintenanceWindowProperties;

import java.util.List;

import jakarta.inject.Inject;

import org.apache.commons.lang3.NotImplementedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;

import com.sequenceiq.authorization.annotation.CheckPermissionByResourceCrn;
import com.sequenceiq.authorization.annotation.InternalOnly;
import com.sequenceiq.cloudbreak.auth.crn.Crn;
import com.sequenceiq.cloudbreak.auth.security.internal.RequestObject;
import com.sequenceiq.cloudbreak.auth.security.internal.ResourceCrn;
import com.sequenceiq.cloudbreak.rotation.request.StepProgressCleanupDescriptor;
import com.sequenceiq.cloudbreak.rotation.request.StepProgressCleanupResponse;
import com.sequenceiq.cloudbreak.rotation.request.StepProgressResponse;
import com.sequenceiq.cloudbreak.rotation.service.SecretTypeListService;
import com.sequenceiq.cloudbreak.structuredevent.rest.annotation.AccountEntityType;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.FreeIpaRotationV1Endpoint;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.rotate.FreeIpaSecretRotationCleanupProgressRequest;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.rotate.FreeIpaSecretRotationRequest;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.rotate.FreeipaSecretTypeResponse;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.service.rotation.FreeIpaSecretRotationService;

@Controller
@AccountEntityType(Stack.class)
public class FreeIpaRotationV1Controller implements FreeIpaRotationV1Endpoint {

    private static final Logger LOGGER = LoggerFactory.getLogger(FreeIpaRotationV1Controller.class);

    @Inject
    private FreeIpaSecretRotationService freeIpaSecretRotationService;

    @Inject
    private SecretTypeListService<FreeipaSecretTypeResponse> listService;

    @Override
    @CheckPermissionByResourceCrn(action = ROTATE_FREEIPA_SECRETS)
    public FlowIdentifier rotateSecretsByCrn(@ResourceCrn String environmentCrn, FreeIpaSecretRotationRequest request) {
        String accountIdFrmCrn = Crn.safeFromString(environmentCrn).getAccountId();
        request.setAdditionalProperties(withoutMaintenanceWindowProperties(request.getAdditionalProperties()));
        return freeIpaSecretRotationService.rotateSecretsByCrn(accountIdFrmCrn, environmentCrn, request);
    }

    @Override
    @CheckPermissionByResourceCrn(action = ROTATE_FREEIPA_SECRETS)
    public List<FreeipaSecretTypeResponse> listRotatableFreeipaSecretType(@ResourceCrn String environmentCrn) {
        return listService.listRotatableSecretType(environmentCrn, FreeipaSecretTypeResponse.converter());
    }

    @Override
    @InternalOnly
    public void syncOutdatedSecrets(@ResourceCrn String environmentCrn) {
        throw new NotImplementedException("Synchronization for vault database fields is not needed anymore!");
    }

    @Override
    @InternalOnly
    public StepProgressCleanupResponse cleanupProgress(@RequestObject FreeIpaSecretRotationCleanupProgressRequest request) {
        StepProgressCleanupDescriptor stepProgressCleanupDescriptor =
                freeIpaSecretRotationService.cleanupProgress(request.getEnvironmentCrn(), request.getSecret());
        return StepProgressCleanupResponse.of(List.of(stepProgressCleanupDescriptor));
    }

    @Override
    @InternalOnly
    public StepProgressResponse getProgress(String secretType, @ResourceCrn String environmentCrn) {
        return freeIpaSecretRotationService.getProgress(environmentCrn, secretType);
    }
}
