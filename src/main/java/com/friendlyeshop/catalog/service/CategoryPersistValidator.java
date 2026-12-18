package com.friendlyeshop.catalog.service;

import com.friendlyeshop.catalog.exception.CategoryConflictException;
import com.friendlyeshop.catalog.exception.InvalidCategoryException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

final class CategoryPersistValidator {

    private final Set<UUID> seenIds = new HashSet<>();

    private final Set<String> seenNames = new HashSet<>();

    private final Set<Integer> seenOrders = new HashSet<>();

    void registerOrder(int order) {
        if (!seenOrders.add(order)) {
            throw new InvalidCategoryException("El orden contiene posiciones duplicadas");
        }
    }

    void registerName(String name) {
        if (!seenNames.add(name.toLowerCase(Locale.ROOT))) {
            throw new CategoryConflictException("Ya existe una categoría con ese nombre");
        }
    }

    void registerExistingId(UUID id) {
        if (!seenIds.add(id)) {
            throw new InvalidCategoryException("El orden contiene categorías duplicadas");
        }
    }

    boolean isExistingIdSeen(UUID id) {
        return seenIds.contains(id);
    }
}
