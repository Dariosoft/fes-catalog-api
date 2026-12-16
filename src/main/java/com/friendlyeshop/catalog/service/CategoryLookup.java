package com.friendlyeshop.catalog.service;

import com.friendlyeshop.catalog.exception.CategoryNotFoundException;
import com.friendlyeshop.catalog.model.Category;
import com.friendlyeshop.catalog.repository.CategoryRepository;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class CategoryLookup {

    private final CategoryRepository categoryRepository;

    public CategoryLookup(CategoryRepository categoryRepository) {
        this.categoryRepository = categoryRepository;
    }

    public Category findOwned(UUID ownerAccountId, UUID id) {
        return categoryRepository.findByIdAndOwnerAccountId(id, ownerAccountId)
                .orElseThrow(() -> new CategoryNotFoundException("La categoría no existe para la cuenta"));
    }

    public Category findOwnedOrNull(UUID ownerAccountId, String rawCategoryId) {
        if (rawCategoryId == null || rawCategoryId.isBlank()) {
            return null;
        }
        UUID categoryId;
        try {
            categoryId = UUID.fromString(rawCategoryId.trim());
        } catch (IllegalArgumentException invalidId) {
            return null;
        }
        return categoryRepository.findByIdAndOwnerAccountId(categoryId, ownerAccountId).orElse(null);
    }
}
