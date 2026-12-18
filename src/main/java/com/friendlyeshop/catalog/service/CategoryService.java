package com.friendlyeshop.catalog.service;

import com.friendlyeshop.catalog.exception.CategoryNotFoundException;
import com.friendlyeshop.catalog.exception.InvalidCategoryException;
import com.friendlyeshop.catalog.model.Category;
import com.friendlyeshop.catalog.model.dto.request.CategoryOrderItemRequest;
import com.friendlyeshop.catalog.model.dto.out.CategoryResponse;
import com.friendlyeshop.catalog.repository.CategoryRepository;
import com.friendlyeshop.catalog.repository.ProductRepository;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
    public List<CategoryResponse> persist(UUID ownerAccountId, List<CategoryOrderItemRequest> request) {
        validatePersistRequest(request);
        List<Category> owned = categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(ownerAccountId);
        Map<UUID, Category> ownedById = owned.stream()
                .collect(Collectors.toMap(Category::getId, Function.identity()));
        CategoryPersistValidator validation = new CategoryPersistValidator();
        List<Category> categories = request.stream()
                .map(item -> buildPersistedCategory(ownerAccountId, item, ownedById, validation))
                .toList();
        removeOmittedCategories(owned, validation);
        categoryRepository.saveAll(categories);
        return mapOrderedResponses(categories);
    }

    private void validatePersistRequest(List<CategoryOrderItemRequest> request) {
        if (request == null) {
            throw new InvalidCategoryException("El orden de las categorías es obligatorio");
        }
    }

    private Category buildPersistedCategory(UUID ownerAccountId, CategoryOrderItemRequest item,
            Map<UUID, Category> ownedById, CategoryPersistValidator validation) {
        validateItemRequiredFields(item);
        String name = normalizeAndValidateName(item.name());
        validation.registerOrder(item.order());
        validation.registerName(name);
        Category category = resolvePersistedCategory(ownerAccountId, item, name, ownedById, validation);
        applyCategoryColors(item, category);
        return category;
    }

    private void validateItemRequiredFields(CategoryOrderItemRequest item) {
        if (item == null || item.order() == null || item.order() < 1) {
            throw new InvalidCategoryException("El orden de las categorías es inválido");
        }
    }

    private Category resolvePersistedCategory(UUID ownerAccountId, CategoryOrderItemRequest item, String name,
            Map<UUID, Category> ownedById, CategoryPersistValidator validation) {
        if (item.id() == null) {
            return Category.create(ownerAccountId, name, item.order());
        }
        Category category = ownedById.get(item.id());
        if (category == null) {
            throw new CategoryNotFoundException("La categoría no existe para la cuenta");
        }
        validation.registerExistingId(item.id());
        category.rename(name);
        category.changeSortOrder(item.order());
        return category;
    }

    private void applyCategoryColors(CategoryOrderItemRequest item, Category category) {
        String backgroundColor = normalizeAndValidateColor(
                item.backgroundColor(), "El color de fondo de la categoría es inválido");
        String borderColor = normalizeAndValidateColor(
                item.borderColor(), "El color del marco de la categoría es inválido");
        category.updateColors(backgroundColor, borderColor,
                enabledOrDefault(item.backgroundColorEnabled()),
                enabledOrDefault(item.borderColorEnabled()));
    }

    private boolean enabledOrDefault(Boolean enabled) {
        return enabled == null || enabled;
    }

    private void removeOmittedCategories(List<Category> owned, CategoryPersistValidator validation) {
        owned.stream()
                .filter(category -> !validation.isExistingIdSeen(category.getId()))
                .forEach(this::deleteCategory);
    }

    private void deleteCategory(Category category) {
        productRepository.clearCategory(category.getId());
        categoryRepository.delete(category);
    }

    private List<CategoryResponse> mapOrderedResponses(List<Category> categories) {
        return categories.stream()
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
