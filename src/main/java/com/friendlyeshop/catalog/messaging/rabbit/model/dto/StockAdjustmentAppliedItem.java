package com.friendlyeshop.catalog.messaging.rabbit.model.dto;

import java.util.UUID;

public record StockAdjustmentAppliedItem(UUID productId, int delta) {
}
