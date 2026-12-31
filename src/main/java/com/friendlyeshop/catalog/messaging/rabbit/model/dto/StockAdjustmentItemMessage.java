package com.friendlyeshop.catalog.messaging.rabbit.model.dto;

import java.util.UUID;

public record StockAdjustmentItemMessage(UUID productId, Integer delta) {
}
