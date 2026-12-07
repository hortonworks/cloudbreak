package com.sequenceiq.cloudbreak.service.upgrade.validation.service;

import static com.sequenceiq.cloudbreak.cmtemplate.CMRepositoryVersionUtil.CLOUDERA_STACK_VERSION_7_3_1;
import static com.sequenceiq.cloudbreak.cmtemplate.CMRepositoryVersionUtil.isVersionNewerOrEqualThanLimited;
import static com.sequenceiq.cloudbreak.cmtemplate.CMRepositoryVersionUtil.isVersionOlderThanLimited;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.cloud.model.catalog.Image;
import com.sequenceiq.cloudbreak.common.database.TargetMajorVersion;
import com.sequenceiq.cloudbreak.common.exception.UpgradeValidationFailedException;
import com.sequenceiq.cloudbreak.domain.stack.Database;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.service.upgrade.validation.EmbeddedDatabaseVersionService;
import com.sequenceiq.cloudbreak.view.ClusterView;

@Component
public class DatabaseVersionValidator implements ServiceUpgradeValidator {

    private static final Logger LOGGER = LoggerFactory.getLogger(DatabaseVersionValidator.class);

    private static final String EXTERNAL_DB_VERSION_VALIDATION_MESSAGE =
            "To upgrade your cluster to version 7.3.1 or higher, your PostgreSQL version must be at least 14. "
            + "Please update your database to version 14 or above and attempt the upgrade again.";

    private static final String EMBEDDED_DB_VERSION_VALIDATION_MESSAGE =
            "The selected image contains older PostgreSQL packages than the current image, please select a newer image to upgrade to.";

    @Inject
    private EmbeddedDatabaseVersionService embeddedDatabaseVersionService;

    @Override
    public void validate(ServiceUpgradeValidationRequest validationRequest) {
        String targetRuntime = validationRequest.clusterUpgradeProperties().runtimeVersion();
        StackDto stack = validationRequest.stack();
        Database database = stack.getDatabase();
        String databaseVersion = database.getExternalDatabaseEngineVersion();
        ClusterView cluster = stack.getCluster();
        if (cluster != null && !cluster.hasExternalDatabase()) {
            com.sequenceiq.cloudbreak.cloud.model.Image currentImage = validationRequest.clusterUpgradeProperties().currentImage().toCloudImage();
            Image targetImage = validationRequest.clusterUpgradeProperties().targetImage().toCatalogImage();
            if (!embeddedDatabaseVersionService.isUpgradePermitted(currentImage, targetImage, databaseVersion, targetRuntime)) {
                LOGGER.warn("Cluster upgrade validation failed. {} Current image {}, target image {}, embedded database version {}",
                        EMBEDDED_DB_VERSION_VALIDATION_MESSAGE, currentImage.getImageId(), targetImage.getUuid(), databaseVersion);
                throw new UpgradeValidationFailedException(EMBEDDED_DB_VERSION_VALIDATION_MESSAGE);
            }
        } else if (isVersionNewerOrEqualThan731(targetRuntime) && isPostgresVersionOlderThanRequired(databaseVersion)) {
            LOGGER.error("Cluster upgrade validation failed. {} Target runtime {}, current database version {}",
                    EXTERNAL_DB_VERSION_VALIDATION_MESSAGE, targetRuntime, databaseVersion);
            throw new UpgradeValidationFailedException(EXTERNAL_DB_VERSION_VALIDATION_MESSAGE);
        }
    }

    private boolean isPostgresVersionOlderThanRequired(String databaseVersion) {
        return isVersionOlderThanLimited(databaseVersion, TargetMajorVersion.VERSION14::getMajorVersion);
    }

    private boolean isVersionNewerOrEqualThan731(String targetRuntimeVersion) {
        return isVersionNewerOrEqualThanLimited(targetRuntimeVersion, CLOUDERA_STACK_VERSION_7_3_1);
    }

}
