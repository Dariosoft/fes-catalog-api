package com.friendlyeshop.catalog.service;

import com.friendlyeshop.catalog.exception.CategoryConflictException;
import com.friendlyeshop.catalog.exception.CategoryNotFoundException;
import com.friendlyeshop.catalog.exception.InvalidCategoryException;
import com.friendlyeshop.catalog.model.Category;
import com.friendlyeshop.catalog.model.dto.request.CategoryOrderItemRequest;
import com.friendlyeshop.catalog.model.dto.request.CategoryRequest;
import com.friendlyeshop.catalog.model.dto.out.CategoryResponse;
import com.friendlyeshop.catalog.repository.CategoryRepository;
import com.friendlyeshop.catalog.repository.ProductRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CategoryService {

    private static final int MAX_NAME_LENGTH = 30;

    private static final String HEX_COLOR_PATTERN = "^#[0-9a-fA-F]{6}$";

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
        return categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(ownerAccountId).stream()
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
    public List<CategoryResponse> saveOrder(UUID ownerAccountId, List<CategoryOrderItemRequest> request) {
        if (request == null) {
            throw new InvalidCategoryException("El orden de las categorías es obligatorio");
        }
        List<Category> owned = categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(ownerAccountId);
        Map<UUID, Category> byId = owned.stream()
                .collect(Collectors.toMap(Category::getId, Function.identity()));
        Set<UUID> seenIds = new HashSet<>();
        Set<String> seenNames = new HashSet<>();
        Set<Integer> seenOrders = new HashSet<>();
        List<Category> upserted = new ArrayList<>();
        for (CategoryOrderItemRequest item : request) {
            if (item == null || item.order() == null || item.order() < 1) {
                throw new InvalidCategoryException("El orden de las categorías es inválido");
            }
            String name = normalizeAndValidateName(item.name());
            if (!seenOrders.add(item.order())) {
                throw new InvalidCategoryException("El orden contiene posiciones duplicadas");
            }
            if (!seenNames.add(name.toLowerCase(Locale.ROOT))) {
                throw new CategoryConflictException("Ya existe una categoría con ese nombre");
            }
            Category category;
            if (item.id() != null) {
                category = byId.get(item.id());
                if (category == null) {
                    throw new CategoryNotFoundException("La categoría no existe para la cuenta");
                }
                if (!seenIds.add(item.id())) {
                    throw new InvalidCategoryException("El orden contiene categorías duplicadas");
                }
                category.rename(name);
                category.changeSortOrder(item.order());
            } else {
                category = Category.create(ownerAccountId, name, item.order());
            }
            category.updateColors(
                    normalizeAndValidateColor(
                            item.backgroundColor(), "El color de fondo de la categoría es inválido"),
                    normalizeAndValidateColor(
                            item.borderColor(), "El color del marco de la categoría es inválido"),
                    item.backgroundColorEnabled() == null || item.backgroundColorEnabled(),
                    item.borderColorEnabled() == null || item.borderColorEnabled());
            upserted.add(category);
        }
        List<Category> removed = owned.stream()
                .filter(category -> !seenIds.contains(category.getId()))
                .toList();
        for (Category category : removed) {
            productRepository.clearCategory(category.getId());
            categoryRepository.delete(category);
        }
        categoryRepository.saveAll(upserted);
        return upserted.stream()
                .sorted(Comparator.comparingInt(Category::getSortOrder)
                        .thenComparing(Category::getName, String.CASE_INSENSITIVE_ORDER))
                .map(CategoryResponse::from)
                .toList();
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
                .orElseGet(() -> categoryRepository.save(
                        Category.create(ownerAccountId, name, nextSortOrder(ownerAccountId))));
    }

    private int nextSortOrder(UUID ownerAccountId) {
        return categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(ownerAccountId).stream()
                .mapToInt(Category::getSortOrder)
                .max()
                .orElse(0) + 1;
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

    private String normalizeAndValidateColor(String rawColor, String message) {
        if (rawColor == null || rawColor.isBlank()) {
            return null;
        }
        String trimmedColor = rawColor.trim();
        if (!trimmedColor.matches(HEX_COLOR_PATTERN)) {
            throw new InvalidCategoryException(message);
        }
        return trimmedColor.toLowerCase(Locale.ROOT);
    }
}
