package com.friendlyeshop.catalog.messaging.rabbit.model.dto;

import com.friendlyeshop.catalog.model.StockAdjustment;
import com.friendlyeshop.catalog.model.StockAdjustmentItem;
import com.friendlyeshop.catalog.model.enums.AdjustmentStatus;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public record StockAdjustmentReservedMessage(
        UUID commandId,
        UUID orderId,
        Instant reservedAt,
        List<StockAdjustmentAppliedItem> applied) {

    public static StockAdjustmentReservedMessage from(StockAdjustment adjustment) {
        List<StockAdjustmentAppliedItem> applied = adjustment.getItems().stream()
                .filter(item -> item.getOutcome() == AdjustmentStatus.APPLIED)
                .sorted(Comparator.comparing(StockAdjustmentItem::getProductId))
                .map(item -> new StockAdjustmentAppliedItem(item.getProductId(), item.getDelta()))
                .toList();
        return new StockAdjustmentReservedMessage(
                adjustment.getCommandId(), adjustment.getOrderId(), adjustment.getProcessedAt(), applied);
    }
}
