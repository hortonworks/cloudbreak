package com.sequenceiq.cloudbreak.cloud.model.catalog;

import java.util.Arrays;
import java.util.Optional;
import java.util.Set;

import com.sequenceiq.cloudbreak.constant.AzureConstants;

public enum ImagePackageVersion {

    CDH_BUILD_NUMBER("cdh-build-number"),
    CDP_LOGGING_AGENT("cdp-logging-agent"),
    CFM("cfm", "Cloudera Flow Management"),
    CEM("cem", "Cloudera Edge Management"),
    CM("cm", "Cloudera Manager"),
    CM_BUILD_NUMBER("cm-build-number"),
    CSA("csa", "Cloudera Streaming Analytics with Apache Flink"),
    CSA_DH("csa-dh", "Cloudera Streaming Analytics with Apache Flink"),
    FREEIPA_LDAP_AGENT("freeipa-ldap-agent"),
    PROFILER("profiler", "Profiler Scheduler + Manager"),
    PYTHON38("python38", "Python 3.8"),
    SALT("salt"),
    SALT_BOOTSTRAP("salt-bootstrap"),
    SOURCE_IMAGE("source-image"),
    SPARK3("spark3", "Spark 3"),
    STACK("stack"),
    IMDS_VERSION("imds"),
    JAVA("java"),
    CDP_PROMETHEUS("cdp-prometheus"),
    PSQL10("psql10", "PostgreSQL 10"),
    PSQL11("psql11", "PostgreSQL 11"),
    PSQL14("psql14", "PostgreSQL 14"),
    PSQL17("psql17", "PostgreSQL 17"),
    RELEASE_VERSION_TAG("release-version", "Release version tag"),
    AZURE_VM_UTILS(AzureConstants.AZURE_VM_UTILS_PACKAGE);

    public static final Set<ImagePackageVersion> PSQL_VERSIONS = Set.of(PSQL10, PSQL11, PSQL14, PSQL17);

    private static final String PSQL_KEY_PREFIX = "psql";

    private final String key;

    private final String displayName;

    ImagePackageVersion(String key) {
        this.key = key;
        this.displayName = key;
    }

    ImagePackageVersion(String key, String displayName) {
        this.key = key;
        this.displayName = displayName;
    }

    public static Optional<ImagePackageVersion> getByKey(String key) {
        return Arrays.stream(values())
                .filter(imagePackageVersion -> imagePackageVersion.getKey().equals(key))
                .findFirst();
    }

    public String getKey() {
        return key;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean hasProperDisplayName() {
        return !key.equals(displayName);
    }

    public static Optional<ImagePackageVersion> psqlForMajorVersion(String majorVersion) {
        return PSQL_VERSIONS.stream()
                .filter(psqlVersion -> psqlVersion.getKey().equals(PSQL_KEY_PREFIX + majorVersion))
                .findFirst();
    }
}
