package com.sequenceiq.cloudbreak.cmtemplate.configproviders.spark;

import org.springframework.stereotype.Component;

@Component
public class Spark4OnYarnHybridConfigProvider extends AbstractSparkOnYarnHybridConfigProvider {

    protected static final String SPARK4_HISTORY_PATH = "/user/spark/spark4ApplicationHistory";

    protected static final String SPARK4_CONF_SAFETY_VALVE = "spark4-conf/spark-defaults.conf_client_config_safety_valve";

    @Override
    protected String getHistoryPath() {
        return SPARK4_HISTORY_PATH;
    }

    @Override
    protected String getConfSafetyValve() {
        return SPARK4_CONF_SAFETY_VALVE;
    }

    @Override
    public String getServiceType() {
        return SparkRoles.SPARK4_ON_YARN;
    }
}
