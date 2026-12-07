package com.sequenceiq.cloudbreak.cloud.model.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class ImagePackageVersionTest {

    @ParameterizedTest
    @CsvSource({"10,PSQL10", "11,PSQL11", "14,PSQL14", "17,PSQL17"})
    void testPsqlForMajorVersion(String majorVersion, ImagePackageVersion expected) {
        assertEquals(Optional.of(expected), ImagePackageVersion.psqlForMajorVersion(majorVersion));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"9.6", "16", "14.25", "psql14"})
    void testPsqlForMajorVersionWhenVersionHasNoPackage(String majorVersion) {
        assertTrue(ImagePackageVersion.psqlForMajorVersion(majorVersion).isEmpty());
    }
}
