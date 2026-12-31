package com.friendlyeshop.catalog.messaging.rabbit.model.dto;

import com.friendlyeshop.catalog.model.StockAdjustment;
import com.friendlyeshop.catalog.model.StockAdjustmentItem;
import com.friendlyeshop.catalog.model.enums.AdjustmentStatus;
import com.friendlyeshop.catalog.model.enums.RejectionReason;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public record StockAdjustmentRejectedMessage(
        UUID commandId,
        UUID orderId,
        RejectionReason reason,
        Instant rejectedAt,
        List<StockAdjustmentAppliedItem> applied,
        List<StockAdjustmentRejectedItem> rejected) {

    public static StockAdjustmentRejectedMessage from(StockAdjustment adjustment) {
        List<StockAdjustmentAppliedItem> applied = adjustment.getItems().stream()
                .filter(item -> item.getOutcome() == AdjustmentStatus.APPLIED)
                .sorted(Comparator.comparing(StockAdjustmentItem::getProductId))
                .map(item -> new StockAdjustmentAppliedItem(item.getProductId(), item.getDelta()))
                .toList();
        List<StockAdjustmentRejectedItem> rejected = adjustment.getItems().stream()
                .filter(item -> item.getOutcome() == AdjustmentStatus.REJECTED)
                .sorted(Comparator.comparing(StockAdjustmentItem::getProductId))
                .map(item -> new StockAdjustmentRejectedItem(
                        item.getProductId(), item.getDelta(), item.getReason()))
                .toList();
        return new StockAdjustmentRejectedMessage(
                adjustment.getCommandId(),
                adjustment.getOrderId(),
                adjustment.getReason(),
                adjustment.getProcessedAt(),
                applied,
                rejected);
    }
}
