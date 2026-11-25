package com.sequenceiq.cloudbreak.cm.polling;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class ClouderaManagerServerProcessStateTest {

    @ParameterizedTest(name = "activeState={0}, mainPid={1}, running={2}")
    @CsvSource({
            "active, 1234, true",
            "active, 0, false",
            "inactive, 0, false",
            "inactive, 1234, false",
            "failed, 0, false",
            "activating, 1234, false",
            "deactivating, 1234, false",
            "Active, 1234, false"
    })
    void testIsRunning(String activeState, String mainPid, boolean expected) {
        assertEquals(expected, new ClouderaManagerServerProcessState(activeState, mainPid).isRunning());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "abc", "-1", "0", "12ab", "1.5"})
    void testIsRunningWithMissingOrInvalidMainPid(String mainPid) {
        assertFalse(new ClouderaManagerServerProcessState("active", mainPid).isRunning());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "1234", "9999999999"})
    void testIsRunningWithValidMainPid(String mainPid) {
        assertTrue(new ClouderaManagerServerProcessState("active", mainPid).isRunning());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "-1", "0", "1234"})
    void testIsNotRunningWhenInactiveRegardlessOfMainPid(String mainPid) {
        assertFalse(new ClouderaManagerServerProcessState("inactive", mainPid).isRunning());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "unknown"})
    void testIsRunningWithUnknownActiveState(String activeState) {
        assertFalse(new ClouderaManagerServerProcessState(activeState, "1234").isRunning());
    }
}
