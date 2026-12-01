package com.friendlyeshop.catalog.messaging.rabbit.model.dto;

import java.util.UUID;

public record StockReleaseItem(UUID productId, Integer quantity) {
}
