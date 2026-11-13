package com.sequenceiq.cloudbreak.domain.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.hibernate.annotations.SQLRestriction;
import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.domain.Network;

class NetworkTest {

    @Test
    void testHasWhereAnnotation() {
        SQLRestriction whereAnnotation = Network.class.getAnnotation(SQLRestriction.class);

        assertNotNull(whereAnnotation);
        assertEquals("archived = false", whereAnnotation.value());
    }
}
