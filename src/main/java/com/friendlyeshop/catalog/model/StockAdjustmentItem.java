package com.friendlyeshop.catalog.model;

import com.friendlyeshop.catalog.model.enums.AdjustmentStatus;
import com.friendlyeshop.catalog.model.enums.RejectionReason;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import lombok.Getter;

@Entity
@Table(name = "stock_adjustment_items")
@Getter
@IdClass(StockAdjustmentItemId.class)
public class StockAdjustmentItem {

    @Id
    @Column(name = "command_id", nullable = false)
    private UUID commandId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "command_id", insertable = false, updatable = false)
    private StockAdjustment adjustment;

    @Id
    @Column(name = "product_id", nullable = false)
    private UUID productId;

    @Column(name = "delta", nullable = false)
    private int delta;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, length = 20)
    private AdjustmentStatus outcome;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", length = 30)
    private RejectionReason reason;

    protected StockAdjustmentItem() {
    }

    public static StockAdjustmentItem applied(UUID commandId, UUID productId, int delta) {
        StockAdjustmentItem item = new StockAdjustmentItem();
        item.commandId = Objects.requireNonNull(commandId, "commandId");
        item.productId = Objects.requireNonNull(productId, "productId");
        item.delta = delta;
        item.outcome = AdjustmentStatus.APPLIED;
        item.reason = null;
        return item;
    }

    public static StockAdjustmentItem rejected(UUID commandId, UUID productId, int delta, RejectionReason reason) {
        StockAdjustmentItem item = new StockAdjustmentItem();
        item.commandId = Objects.requireNonNull(commandId, "commandId");
        item.productId = Objects.requireNonNull(productId, "productId");
        item.delta = delta;
        item.outcome = AdjustmentStatus.REJECTED;
        item.reason = Objects.requireNonNull(reason, "reason");
        return item;
    }
}
