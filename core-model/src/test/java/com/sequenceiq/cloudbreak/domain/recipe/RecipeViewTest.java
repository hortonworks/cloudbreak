package com.sequenceiq.cloudbreak.domain.recipe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.hibernate.annotations.SQLRestriction;
import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.domain.view.RecipeView;

class RecipeViewTest {
    @Test
    void testHasWhereAnnotation() {
        SQLRestriction whereAnnotation = RecipeView.class.getAnnotation(SQLRestriction.class);

        assertNotNull(whereAnnotation);
        assertEquals("archived = false", whereAnnotation.value());
    }

}
