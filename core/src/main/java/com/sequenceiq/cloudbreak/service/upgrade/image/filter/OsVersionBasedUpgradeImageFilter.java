package com.sequenceiq.cloudbreak.service.upgrade.image.filter;

import static com.sequenceiq.common.model.OsType.RHEL9;

import java.util.List;
import java.util.Set;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.cloud.model.catalog.Image;
import com.sequenceiq.cloudbreak.common.exception.CloudbreakServiceException;
import com.sequenceiq.cloudbreak.service.image.CurrentImageUsageCondition;
import com.sequenceiq.cloudbreak.service.upgrade.image.ClusterUpgradeOsVersionFilterCondition;
import com.sequenceiq.cloudbreak.service.upgrade.image.ImageFilterParams;
import com.sequenceiq.cloudbreak.service.upgrade.image.ImageFilterResult;
import com.sequenceiq.common.model.OsType;

@Component
public class OsVersionBasedUpgradeImageFilter implements UpgradeImageFilter {

    private static final Logger LOGGER = LoggerFactory.getLogger(OsVersionBasedUpgradeImageFilter.class);

    private static final int ORDER_NUMBER = 8;

    @Inject
    private EntitlementService entitlementService;

    @Inject
    private CurrentImageUsageCondition currentImageUsageCondition;

    @Inject
    private ClusterUpgradeOsVersionFilterCondition clusterUpgradeOsVersionFilterCondition;

    @Override
    public ImageFilterResult filter(ImageFilterResult imageFilterResult, ImageFilterParams imageFilterParams) {
        String currentOs = imageFilterParams.getCurrentImage().getOs();
        String currentOsType = imageFilterParams.getCurrentImage().getOsType();
        boolean rhel9Enabled = entitlementService.isEntitledToUseOS(ThreadBasedUserCrnProvider.getAccountId(), RHEL9);
        Set<OsType> osUsedByInstances = currentImageUsageCondition.getOSUsedByInstances(imageFilterParams.getStackId());
        try {
            List<Image> filteredImages = filterImages(imageFilterResult,
                    image -> isSameOsOrAllowedOsChange(imageFilterParams, image, rhel9Enabled, osUsedByInstances));
            LOGGER.debug("After the filtering {} image left with proper OS {} and OS type {}.", filteredImages.size(), currentOs, currentOsType);
            return new ImageFilterResult(filteredImages, getReason(filteredImages, imageFilterParams));
        } catch (CloudbreakServiceException e) {
            LOGGER.warn("Transient error during OS compatibility check for image with OS {} and OS type {}", currentOs, currentOsType, e);
            String reason = hasTargetImage(imageFilterParams)
                    ? getCantUpgradeToImageMessage(imageFilterParams, e.getMessage())
                    : e.getMessage();
            return new ImageFilterResult(List.of(), reason);
        }
    }

    @Override
    public String getMessage(ImageFilterParams imageFilterParams) {
        if (hasTargetImage(imageFilterParams)) {
            String currentOs = imageFilterParams.getCurrentImage().getOsType();
            return getCantUpgradeToImageMessage(imageFilterParams,
                    String.format("The selected image uses a different OS version and the required packages are not available for the"
                            + " cluster's current OS (%s). Please upgrade to an intermediate runtime version that supports %s first,"
                            + " then perform the OS upgrade.", currentOs, currentOs));
        } else {
            return "There are no eligible images to upgrade with the same OS version.";
        }
    }

    @Override
    public Integer getFilterOrderNumber() {
        return ORDER_NUMBER;
    }

    private boolean isSameOsOrAllowedOsChange(ImageFilterParams imageFilterParams, Image image, boolean rhel9Enabled, Set<OsType> osUsedByInstances) {
        OsType currentOsType = OsType.getByOs(imageFilterParams.getCurrentImage().getOs());
        String currentArchitecture = imageFilterParams.getCurrentImage().getArchitecture();
        return clusterUpgradeOsVersionFilterCondition.isImageAllowed(currentOsType, currentArchitecture, image, rhel9Enabled, osUsedByInstances,
                imageFilterParams.getStackRelatedParcels());
    }
}