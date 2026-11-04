package com.sequenceiq.redbeams.api.endpoint.v4.databaseserver.requests;

import static org.junit.jupiter.api.Assertions.assertEquals;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ChangeDatabaseServerInstanceTypeV4RequestTest {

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
    @CsvSource(value = {"NULL, 1", "'', 1", "'   ', 1", "'\t', 1", "db.m5.xlarge, 0"}, nullValues = "NULL")
    void testInstanceTypeMustNotBeBlank(String instanceType, int expectedViolations) {
        ChangeDatabaseServerInstanceTypeV4Request underTest = new ChangeDatabaseServerInstanceTypeV4Request();
        underTest.setInstanceType(instanceType);

        assertEquals(expectedViolations, validator.validate(underTest).size());
    }
}
