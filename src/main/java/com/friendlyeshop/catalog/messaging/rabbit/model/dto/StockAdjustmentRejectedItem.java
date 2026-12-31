package com.friendlyeshop.catalog.messaging.rabbit.model.dto;

import com.friendlyeshop.catalog.model.enums.RejectionReason;
import java.util.UUID;

public record StockAdjustmentRejectedItem(UUID productId, int delta, RejectionReason reason) {
}
