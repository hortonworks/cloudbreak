package com.sequenceiq.cloudbreak.cmtemplate.configproviders.spark;

import org.springframework.stereotype.Component;

@Component
public class Spark3OnYarnHybridConfigProvider extends AbstractSparkOnYarnHybridConfigProvider {

    protected static final String SPARK3_HISTORY_PATH = "/user/spark/spark3ApplicationHistory";

    protected static final String SPARK3_CONF_SAFETY_VALVE = "spark3-conf/spark-defaults.conf_client_config_safety_valve";

    protected static final String SPARK3_CONF_DEFAULT_FS_PATTERN = SPARK_CONF_DEFAULT_FS_PATTERN;

    @Override
    protected String getHistoryPath() {
        return SPARK3_HISTORY_PATH;
    }

    @Override
    protected String getConfSafetyValve() {
        return SPARK3_CONF_SAFETY_VALVE;
    }

    @Override
    public String getServiceType() {
        return SparkRoles.SPARK3_ON_YARN;
    }
}
