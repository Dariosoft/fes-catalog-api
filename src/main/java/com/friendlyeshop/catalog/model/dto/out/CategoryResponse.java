package com.friendlyeshop.catalog.model.dto.out;

import com.friendlyeshop.catalog.model.Category;
import java.util.UUID;

public record CategoryResponse(
        UUID id,
        String name,
        int order,
        String backgroundColor,
        String borderColor) {

    public CategoryResponse(UUID id, String name, int order) {
        this(id, name, order, null, null);
    }

    public static CategoryResponse from(Category category) {
        return new CategoryResponse(
                category.getId(),
                category.getName(),
                category.getSortOrder(),
                category.getBackgroundColor(),
                category.getBorderColor());
    }
}
