package com.friendlyeshop.catalog.model.dto.request;

import java.util.UUID;

public record CategoryOrderItemRequest(
        UUID id,
        String name,
        Integer order,
        String backgroundColor,
        String borderColor) {

    public CategoryOrderItemRequest(UUID id, String name, Integer order) {
        this(id, name, order, null, null);
    }
}
