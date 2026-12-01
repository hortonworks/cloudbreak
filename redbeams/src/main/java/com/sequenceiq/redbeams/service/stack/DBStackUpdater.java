package com.sequenceiq.redbeams.service.stack;

import static org.slf4j.LoggerFactory.getLogger;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.cloud.context.CloudContext;
import com.sequenceiq.cloudbreak.cloud.gcp.tag.CloudPlatformTagKeyNormalizerProvider;
import com.sequenceiq.cloudbreak.cloud.model.CloudCredential;
import com.sequenceiq.cloudbreak.cloud.model.DatabaseStack;
import com.sequenceiq.cloudbreak.cloud.model.StackTags;
import com.sequenceiq.cloudbreak.common.exception.CloudbreakServiceException;
import com.sequenceiq.cloudbreak.common.exception.NotFoundException;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.responses.SslCertificateType;
import com.sequenceiq.redbeams.configuration.DatabaseServerSslCertificateConfig;
import com.sequenceiq.redbeams.configuration.SslCertificateEntry;
import com.sequenceiq.redbeams.domain.stack.DBStack;
import com.sequenceiq.redbeams.domain.stack.DatabaseServer;
import com.sequenceiq.redbeams.domain.stack.SslConfig;
import com.sequenceiq.redbeams.service.sslcertificate.DatabaseServerSslCertificateSyncService;
import com.sequenceiq.redbeams.service.sslcertificate.SslConfigService;

@Service
public class DBStackUpdater {

    private static final Logger LOGGER = getLogger(DBStackUpdater.class);

    @Inject
    private DatabaseServerSslCertificateConfig databaseServerSslCertificateConfig;

    @Inject
    private DBStackService dbStackService;

    @Inject
    private SslConfigService sslConfigService;

    @Inject
    private DatabaseServerSslCertificateSyncService databaseServerSslCertificateSyncService;

    @Inject
    private CloudPlatformTagKeyNormalizerProvider tagKeyNormalizerProvider;

    public void updateSslConfig(long id, CloudContext cloudContext, CloudCredential cloudCredential, DatabaseStack databaseStack) {
        Optional<DBStack> dbStackOpt = dbStackService.findById(id);
        dbStackOpt.ifPresent(dbStack -> {
            Optional<SslConfig> sslConfig = sslConfigService.fetchById(dbStack.getSslConfig());
            if (sslConfig.isPresent() && sslConfig.get().getSslCertificateType() == SslCertificateType.CLOUD_PROVIDER_OWNED
                    && databaseServerSslCertificateConfig.isCloudPlatformAndRegionSupportedForCerts(dbStack.getCloudPlatform(), dbStack.getRegion())) {
                String cloudPlatform = dbStack.getCloudPlatform();
                String region = dbStack.getRegion();
                SslConfig sslConf = sslConfig.get();
                Set<SslCertificateEntry> allCertificates = databaseServerSslCertificateConfig.getCertsByCloudPlatformAndRegion(cloudPlatform, region);
                sslConf.setSslCertificates(allCertificates.stream().map(SslCertificateEntry::certPem).collect(Collectors.toSet()));
                int activeVersion = databaseServerSslCertificateConfig.getMaxVersionByCloudPlatformAndRegion(cloudPlatform, region);
                SslCertificateEntry activeSslCert = allCertificates.stream()
                        .filter(sslCert -> sslCert.version() == activeVersion)
                        .findFirst()
                        .orElseThrow(NotFoundException.notFound(String.format("Active SSL cert cannot be found for %s", dbStack.getName())));
                sslConf.setSslCertificateExpirationDate(activeSslCert.expirationDate());
                sslConf.setSslCertificateActiveVersion(activeVersion);
                sslConf.setSslCertificateActiveCloudProviderIdentifier(activeSslCert.cloudProviderIdentifier());
                sslConfigService.save(sslConf);
            } else {
                String sslNullPrefix = "";
                String sslTypeString = "null";
                if (sslConfig.isPresent()) {
                    sslNullPrefix = "not ";
                    sslTypeString = sslConfig.get().getSslCertificateType().name();
                }
                LOGGER.debug("SSL config will be untouched, SSL is {}null and cert type is {}", sslNullPrefix, sslTypeString);
            }
            syncSslCertFromCloudProvider(cloudContext, cloudCredential, databaseStack, dbStack, sslConfig);
        });
    }

    private void syncSslCertFromCloudProvider(
            CloudContext cloudContext,
            CloudCredential cloudCredential,
            DatabaseStack databaseStack,
            DBStack dbStack,
            Optional<SslConfig> sslConfig) {
        try {
            if (sslConfig.isPresent() && sslConfig.get().getSslCertificateType() == SslCertificateType.CLOUD_PROVIDER_OWNED) {
                databaseServerSslCertificateSyncService.syncSslCertificateIfNeeded(
                        cloudContext,
                        cloudCredential,
                        dbStack,
                        databaseStack);
            }
        } catch (Exception e) {
            LOGGER.error("Sync back ssl cert from cloud provider side failed because {}.", e.toString());
            throw new CloudbreakServiceException(e);
        }
    }

    public void modifyUserDefinedTags(Long dbStackId, Map<String, String> userDefinedTags, Set<String> tagKeysToRemove) {
        boolean hasTagsToUpdate = userDefinedTags != null && !userDefinedTags.isEmpty();
        boolean hasTagsToRemove = tagKeysToRemove != null && !tagKeysToRemove.isEmpty();
        if (hasTagsToUpdate || hasTagsToRemove) {
            try {
                doModifyUserDefinedTags(dbStackId, userDefinedTags, tagKeysToRemove);
            } catch (ObjectOptimisticLockingFailureException e) {
                LOGGER.warn("Modifying user defined tags of DB stack [{}] failed due to a concurrent update [{}]. Retrying with refetching DB stack",
                        dbStackId, e.getMessage(), e);
                doModifyUserDefinedTags(dbStackId, userDefinedTags, tagKeysToRemove);
            }
        }
    }

    private void doModifyUserDefinedTags(Long dbStackId, Map<String, String> userDefinedTags, Set<String> tagKeysToRemove) {
        DBStack stack = dbStackService.getById(dbStackId);
        LOGGER.info("Modifying user defined tags for {}, updating {}, removing {}", stack.getResourceCrn(), userDefinedTags, tagKeysToRemove);
        StackTags stackTags = stack.getTags().getUnchecked(StackTags.class);
        stackTags.updateUserDefinedTags(userDefinedTags);
        stackTags.removeUserDefinedTags(tagKeysToRemove, tagKeyNormalizerProvider.forPlatform(stack.getCloudPlatform()));
        stack.setTags(new Json(stackTags));
        dbStackService.save(stack);
    }

    public void updateInstanceTypeAndStorageSize(Long dbStackId, String instanceType, Long storageSizeInGb) {
        DBStack dbStack = dbStackService.getById(dbStackId);
        DatabaseServer databaseServer = dbStack.getDatabaseServer();
        LOGGER.info("Updating instance type of {} from '{}' to '{}' and storage size from {} GB to {} GB", dbStack.getResourceCrn(),
                databaseServer.getInstanceType(), instanceType, databaseServer.getStorageSize(), storageSizeInGb);
        databaseServer.setInstanceType(instanceType);
        if (storageSizeInGb != null) {
            databaseServer.setStorageSize(storageSizeInGb);
        }
        dbStackService.save(dbStack);
    }
}
