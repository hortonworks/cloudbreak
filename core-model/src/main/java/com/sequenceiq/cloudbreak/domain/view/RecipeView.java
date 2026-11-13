package com.sequenceiq.cloudbreak.domain.view;

import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.hibernate.annotations.SQLRestriction;

import com.sequenceiq.cloudbreak.api.endpoint.v4.recipes.requests.RecipeV4Type;
import com.sequenceiq.cloudbreak.domain.converter.RecipeV4TypeConverter;

@Entity
@SQLRestriction("archived = false")
@Table(name = "Recipe")
@Deprecated
public class RecipeView extends CompactView {

    @Convert(converter = RecipeV4TypeConverter.class)
    private RecipeV4Type recipeType;

    private String resourceCrn;

    private boolean archived;

    private Long created;

    public RecipeV4Type getRecipeType() {
        return recipeType;
    }

    public void setRecipeType(RecipeV4Type recipeType) {
        this.recipeType = recipeType;
    }

    public String getResourceCrn() {
        return resourceCrn;
    }

    public void setResourceCrn(String resourceCrn) {
        this.resourceCrn = resourceCrn;
    }

    public Long getCreated() {
        return created;
    }

    public void setCreated(Long created) {
        this.created = created;
    }
}
