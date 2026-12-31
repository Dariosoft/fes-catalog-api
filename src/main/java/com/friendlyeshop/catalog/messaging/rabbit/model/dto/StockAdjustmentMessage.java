package com.friendlyeshop.catalog.messaging.rabbit.model.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record StockAdjustmentMessage(
        UUID commandId, UUID orderId, Instant occurredAt, List<StockAdjustmentItemMessage> items) {
}
