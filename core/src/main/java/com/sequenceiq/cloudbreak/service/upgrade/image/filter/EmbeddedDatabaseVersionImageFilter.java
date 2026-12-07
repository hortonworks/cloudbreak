package com.sequenceiq.cloudbreak.service.upgrade.image.filter;

import java.util.List;
import java.util.Optional;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.cloud.model.catalog.Image;
import com.sequenceiq.cloudbreak.cloud.model.catalog.ImagePackageVersion;
import com.sequenceiq.cloudbreak.domain.stack.Database;
import com.sequenceiq.cloudbreak.service.stack.StackDtoService;
import com.sequenceiq.cloudbreak.service.upgrade.image.ImageFilterParams;
import com.sequenceiq.cloudbreak.service.upgrade.image.ImageFilterResult;
import com.sequenceiq.cloudbreak.service.upgrade.validation.EmbeddedDatabaseVersionService;
import com.sequenceiq.cloudbreak.view.ClusterView;

@Component
public class EmbeddedDatabaseVersionImageFilter implements UpgradeImageFilter {

    private static final Logger LOGGER = LoggerFactory.getLogger(EmbeddedDatabaseVersionImageFilter.class);

    private static final int ORDER_NUMBER = 11;

    @Inject
    private EmbeddedDatabaseVersionService embeddedDatabaseVersionService;

    @Inject
    private StackDtoService stackDtoService;

    @Override
    public ImageFilterResult filter(ImageFilterResult imageFilterResult, ImageFilterParams imageFilterParams) {
        Long stackId = imageFilterParams.getStackId();
        ClusterView cluster = stackDtoService.getClusterViewByStackId(stackId);
        Optional<Database> embeddedDatabase = cluster != null && !cluster.hasExternalDatabase()
                ? stackDtoService.getDatabaseByStackId(stackId)
                : Optional.empty();
        if (embeddedDatabase.isPresent()) {
            com.sequenceiq.cloudbreak.cloud.model.Image currentImage = imageFilterParams.getCurrentImage();
            String dbVersion = embeddedDatabase.get().getExternalDatabaseEngineVersion();
            List<Image> filteredImages = filterImages(imageFilterResult, image -> embeddedDatabaseVersionService.isUpgradePermitted(
                    currentImage, image, dbVersion, image.getPackageVersion(ImagePackageVersion.STACK)));
            logNotEligibleImages(imageFilterResult, filteredImages, LOGGER);
            return new ImageFilterResult(filteredImages, getReason(filteredImages, imageFilterParams));
        }
        return imageFilterResult;
    }

    @Override
    public String getMessage(ImageFilterParams imageFilterParams) {
        if (hasTargetImage(imageFilterParams)) {
            return getCantUpgradeToImageMessage(imageFilterParams,
                    "The selected image contains older PostgreSQL packages than the current one.");
        } else {
            return "There are no eligible images to upgrade because every candidate image contains older PostgreSQL packages than the current one.";
        }
    }

    @Override
    public Integer getFilterOrderNumber() {
        return ORDER_NUMBER;
    }
}
