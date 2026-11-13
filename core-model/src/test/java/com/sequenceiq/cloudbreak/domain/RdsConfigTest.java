package com.sequenceiq.cloudbreak.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.hibernate.annotations.SQLRestriction;
import org.junit.jupiter.api.Test;

class RdsConfigTest {

    @Test
    void testHasWhereAnnotation() {
        SQLRestriction whereAnnotation = RDSConfig.class.getAnnotation(SQLRestriction.class);

        assertNotNull(whereAnnotation);
        assertEquals("archived = false", whereAnnotation.value());
    }
}
