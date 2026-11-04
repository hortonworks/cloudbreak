package com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.requests;

import static org.junit.jupiter.api.Assertions.assertEquals;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class IncreaseDatabaseServerStorageSizeV4RequestTest {

    private static ValidatorFactory validatorFactory;

    private static Validator validator;

    @BeforeAll
    static void setUpClass() {
        validatorFactory = Validation.buildDefaultValidatorFactory();
        validator = validatorFactory.getValidator();
    }

    @AfterAll
    static void tearDownClass() {
        validatorFactory.close();
    }

    @ParameterizedTest
    @CsvSource({"-1, 1", "0, 1", "1, 0", "19, 0", "200, 0"})
    void testStorageSizeMinimum(int storageSizeInGb, int expectedViolations) {
        IncreaseDatabaseServerStorageSizeV4Request underTest = new IncreaseDatabaseServerStorageSizeV4Request();
        underTest.setStorageSizeInGb(storageSizeInGb);

        assertEquals(expectedViolations, validator.validate(underTest).size());
    }
}
