package com.friendlyeshop.catalog.model.dto.out;

import com.friendlyeshop.catalog.model.Category;
import java.util.UUID;

public record CategoryResponse(UUID id, String name) {
    public static CategoryResponse from(Category category) {
        return new CategoryResponse(category.getId(), category.getName());
    }
}
