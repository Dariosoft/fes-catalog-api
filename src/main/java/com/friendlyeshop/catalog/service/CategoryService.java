package com.friendlyeshop.catalog.service;

import com.friendlyeshop.catalog.exception.CategoryConflictException;
import com.friendlyeshop.catalog.exception.InvalidCategoryException;
import com.friendlyeshop.catalog.model.Category;
import com.friendlyeshop.catalog.model.dto.request.CategoryRequest;
import com.friendlyeshop.catalog.model.dto.out.CategoryResponse;
import com.friendlyeshop.catalog.repository.CategoryRepository;
import com.friendlyeshop.catalog.repository.ProductRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CategoryService {

    private static final int MAX_NAME_LENGTH = 30;

    private final CategoryRepository categoryRepository;

    private final ProductRepository productRepository;

    private final CategoryLookup categoryLookup;

    public CategoryService(CategoryRepository categoryRepository, ProductRepository productRepository,
            CategoryLookup categoryLookup) {
        this.categoryRepository = categoryRepository;
        this.productRepository = productRepository;
        this.categoryLookup = categoryLookup;
    }

    @Transactional(readOnly = true)
    public List<CategoryResponse> list(UUID ownerAccountId) {
        return categoryRepository.findByOwnerAccountIdOrderByNameAsc(ownerAccountId).stream()
                .map(CategoryResponse::from)
                .toList();
    }

    @Transactional
    public CategoryResponse create(UUID ownerAccountId, CategoryRequest request) {
        String name = normalizeAndValidateName(request.name());
        return CategoryResponse.from(findOrCreate(ownerAccountId, name));
    }

    @Transactional
    public CategoryResponse rename(UUID ownerAccountId, UUID id, CategoryRequest request) {
        String name = normalizeAndValidateName(request.name());
        Category category = categoryLookup.findOwned(ownerAccountId, id);
        categoryRepository.findByOwnerAccountIdAndNameIgnoreCase(ownerAccountId, name)
                .filter(existing -> !existing.getId().equals(category.getId()))
                .ifPresent(existing -> {
                    throw new CategoryConflictException("Ya existe una categoría con ese nombre");
                });
        category.rename(name);
        return CategoryResponse.from(category);
    }

    @Transactional
    public void delete(UUID ownerAccountId, UUID id) {
        Category category = categoryLookup.findOwned(ownerAccountId, id);
        productRepository.clearCategory(id);
        categoryRepository.delete(category);
    }

    @Transactional
    public Category resolveForProduct(UUID ownerAccountId, String rawCategoryId, String rawCategoryName) {
        if (rawCategoryId != null && !rawCategoryId.isBlank()) {
            return categoryLookup.findOwnedOrNull(ownerAccountId, rawCategoryId);
        }
        if (rawCategoryName == null || rawCategoryName.isBlank()) {
            return null;
        }
        String name = normalizeAndValidateName(rawCategoryName);
        return findOrCreate(ownerAccountId, name);
    }

    private Category findOrCreate(UUID ownerAccountId, String name) {
        return categoryRepository.findByOwnerAccountIdAndNameIgnoreCase(ownerAccountId, name)
                .orElseGet(() -> categoryRepository.save(Category.create(ownerAccountId, name)));
    }

    private String normalizeAndValidateName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            throw new InvalidCategoryException("El nombre de la categoría es obligatorio");
        }
        String trimmedName = rawName.trim();
        if (trimmedName.length() > MAX_NAME_LENGTH) {
            throw new InvalidCategoryException("El nombre de la categoría no puede superar los 30 caracteres");
        }
        return trimmedName;
    }
}
