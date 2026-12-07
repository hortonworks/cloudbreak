package com.sequenceiq.cloudbreak.service.upgrade.validation;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.cloud.model.catalog.Image;
import com.sequenceiq.cloudbreak.cloud.model.catalog.ImagePackageVersion;
import com.sequenceiq.cloudbreak.core.flow2.service.EmbeddedDbUpgradeFlowTriggersFactory;
import com.sequenceiq.cloudbreak.service.database.DatabaseDefaultVersionProvider;
import com.sequenceiq.cloudbreak.util.VersionComparator;

/**
 * Shared logic of the {@code EmbeddedDatabaseVersionImageFilter} and the {@code DatabaseVersionValidator}: decides whether the PostgreSQL packages of the
 * target image are not older than the ones of the current image, for clusters with an embedded database.
 */
@Service
public class EmbeddedDatabaseVersionService {

    private static final Logger LOGGER = LoggerFactory.getLogger(EmbeddedDatabaseVersionService.class);

    private static final VersionComparator VERSION_COMPARATOR = new VersionComparator();

    @Inject
    private DatabaseDefaultVersionProvider databaseDefaultVersionProvider;

    /**
     * Checks the PostgreSQL package of the current engine version and, when the upgrade is going to move the embedded database to a newer major version
     * (it is pg_upgrade'd with the psql binaries of the target image), the package of that target major version as well.
     */
    public boolean isUpgradePermitted(com.sequenceiq.cloudbreak.cloud.model.Image currentImage, Image targetImage, String currentEngineVersion,
            String targetRuntimeVersion) {
        String currentMajor = StringUtils.isNotBlank(currentEngineVersion) ? currentEngineVersion : EmbeddedDbUpgradeFlowTriggersFactory.DEFAULT_DB_VERSION;
        List<String> majorVersions = new ArrayList<>();
        majorVersions.add(currentMajor);
        String targetMajor = databaseDefaultVersionProvider.calculateDbVersionBasedOnRuntime(targetRuntimeVersion, null);
        if (StringUtils.isNotBlank(targetMajor) && isNumericallyGreater(targetMajor, currentMajor)) {
            majorVersions.add(targetMajor);
        }
        return majorVersions.stream().allMatch(majorVersion -> isPsqlPackagePermitted(currentImage, targetImage, majorVersion));
    }

    private boolean isNumericallyGreater(String targetMajor, String currentMajor) {
        int target = NumberUtils.toInt(targetMajor, -1);
        int current = NumberUtils.toInt(currentMajor, -1);
        return target > 0 && current > 0 && target > current;
    }

    private boolean isPsqlPackagePermitted(com.sequenceiq.cloudbreak.cloud.model.Image currentImage, Image targetImage, String majorVersion) {
        Optional<ImagePackageVersion> psqlPackage = ImagePackageVersion.psqlForMajorVersion(majorVersion);
        if (psqlPackage.isEmpty()) {
            LOGGER.debug("No image package is tracked for PostgreSQL {}, permitting upgrade to image {}", majorVersion, targetImage.getUuid());
            return true;
        }
        String currentPackageVersion = currentImage.getPackageVersion(psqlPackage.get());
        String targetPackageVersion = targetImage.getPackageVersion(psqlPackage.get());
        if (StringUtils.isAnyBlank(currentPackageVersion, targetPackageVersion)) {
            LOGGER.debug("Cannot compare {} package versions, current image {}: [{}], target image {}: [{}]. Permitting upgrade.",
                    psqlPackage.get().getKey(), currentImage.getImageId(), currentPackageVersion, targetImage.getUuid(), targetPackageVersion);
            return true;
        }
        return VERSION_COMPARATOR.compare(() -> targetPackageVersion, () -> currentPackageVersion) >= 0;
    }
}
