package com.sequenceiq.cloudbreak.cmtemplate.configproviders.spark;

import static com.sequenceiq.cloudbreak.cmtemplate.configproviders.ConfigUtils.config;

import java.util.ArrayList;
import java.util.List;

import jakarta.inject.Inject;

import com.cloudera.api.swagger.model.ApiClusterTemplateConfig;
import com.sequenceiq.cloudbreak.cmtemplate.CmTemplateProcessor;
import com.sequenceiq.cloudbreak.cmtemplate.configproviders.AbstractRoleConfigProvider;
import com.sequenceiq.cloudbreak.cmtemplate.configproviders.ConfigUtils;
import com.sequenceiq.cloudbreak.cmtemplate.configproviders.hdfs.HdfsConfigHelper;
import com.sequenceiq.cloudbreak.template.TemplatePreparationObject;
import com.sequenceiq.cloudbreak.template.filesystem.StorageLocationView;
import com.sequenceiq.common.model.CloudStorageCdpService;

public abstract class AbstractSparkOnYarnHybridConfigProvider extends AbstractRoleConfigProvider {

    protected static final String SPARK_HISTORY_LOG_DIR = "spark_history_log_dir";

    protected static final String SPARK_KERBEROS_FILESYSTEMS_CONFIG = "spark_kerberos_access_hadoopfilesystems";

    protected static final String SPARK_CONF_DEFAULT_FS_PATTERN = "spark.hadoop.fs.defaultFS=%s";

    @Inject
    private HdfsConfigHelper hdfsConfigHelper;

    protected abstract String getHistoryPath();

    protected abstract String getConfSafetyValve();

    @Override
    public List<ApiClusterTemplateConfig> getServiceConfigs(CmTemplateProcessor templateProcessor, TemplatePreparationObject source) {
        List<ApiClusterTemplateConfig> serviceConfigs = new ArrayList<>();
        hdfsConfigHelper.getHdfsUrl(templateProcessor, source).ifPresent(dhHdfs -> {
            // set absolute path for history server to allow the customer to modify the defaultFs without moving spark history from local HDFS
            String historyLogDir = dhHdfs + getHistoryPath();
            serviceConfigs.add(config(SPARK_HISTORY_LOG_DIR, historyLogDir));
        });
        return serviceConfigs;
    }

    @Override
    protected List<ApiClusterTemplateConfig> getRoleConfigs(String roleType, CmTemplateProcessor templateProcessor, TemplatePreparationObject source) {
        List<ApiClusterTemplateConfig> roleConfigs = new ArrayList<>();
        switch (roleType) {
            case SparkRoles.GATEWAY:
                List<String> filesystems = new ArrayList<>();
                hdfsConfigHelper.getHdfsUrl(templateProcessor, source)
                        .ifPresent(filesystems::add);
                ConfigUtils.getStorageLocationForServiceProperty(source, CloudStorageCdpService.REMOTE_FS.name())
                        .map(StorageLocationView::getValue)
                        .ifPresent(remoteFs -> {
                            filesystems.add(remoteFs);
                            roleConfigs.add(config(getConfSafetyValve(), SPARK_CONF_DEFAULT_FS_PATTERN.formatted(remoteFs)));
                        });
                if (!filesystems.isEmpty()) {
                    roleConfigs.add(config(SPARK_KERBEROS_FILESYSTEMS_CONFIG, String.join(",", filesystems)));
                }
                break;
            default:
                break;
        }
        return roleConfigs;
    }

    @Override
    public List<String> getRoleTypes() {
        return List.of(SparkRoles.GATEWAY);
    }

    @Override
    public boolean isConfigurationNeeded(CmTemplateProcessor cmTemplateProcessor, TemplatePreparationObject source) {
        return cmTemplateProcessor.isRoleTypePresentInService(getServiceType(), getRoleTypes())
                && cmTemplateProcessor.isHybridDatahub(source);
    }
}
