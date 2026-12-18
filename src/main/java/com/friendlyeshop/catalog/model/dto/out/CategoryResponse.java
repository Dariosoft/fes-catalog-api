package com.friendlyeshop.catalog.model.dto.out;

import com.friendlyeshop.catalog.model.Category;
import java.util.UUID;

public record CategoryResponse(
        UUID id,
        String name,
        int order,
        String backgroundColor,
        String borderColor,
        boolean backgroundColorEnabled,
        boolean borderColorEnabled) {

    public CategoryResponse(UUID id, String name, int order) {
        this(id, name, order, null, null, true, true);
    }

    public CategoryResponse(UUID id, String name, int order,
            String backgroundColor, String borderColor) {
        this(id, name, order, backgroundColor, borderColor, true, true);
    }

    public static CategoryResponse from(Category category) {
        return new CategoryResponse(
                category.getId(),
                category.getName(),
                category.getSortOrder(),
                category.getBackgroundColor(),
                category.getBorderColor(),
                category.isBackgroundColorEnabled(),
                category.isBorderColorEnabled());
    }
}
