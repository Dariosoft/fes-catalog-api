package com.friendlyeshop.catalog.model.dto.request;

import java.util.UUID;

public record CategoryOrderItemRequest(UUID id, String name, Integer order) {
}
