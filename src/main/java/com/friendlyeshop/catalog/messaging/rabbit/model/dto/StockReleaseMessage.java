package com.friendlyeshop.catalog.messaging.rabbit.model.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record StockReleaseMessage(
        UUID commandId, UUID orderId, Instant occurredAt, List<StockReleaseItem> items) {
}
