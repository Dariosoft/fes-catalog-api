package com.friendlyeshop.catalog.model;

import com.friendlyeshop.catalog.model.enums.AdjustmentStatus;
import com.friendlyeshop.catalog.model.enums.RejectionReason;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.Getter;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "stock_adjustments")
@Getter
public class StockAdjustment implements Persistable<UUID> {

    @Id
    @Column(name = "command_id", nullable = false)
    private UUID commandId;

    @Transient
    private boolean fresh = true;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private AdjustmentStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", length = 30)
    private RejectionReason reason;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    @OneToMany(mappedBy = "adjustment", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("productId ASC")
    private List<StockAdjustmentItem> items = new ArrayList<>();

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected StockAdjustment() {
    }

    public static StockAdjustment applied(
            UUID commandId, UUID orderId, List<StockAdjustmentItem> items, Instant now) {
        StockAdjustment adjustment = newResult(commandId, orderId, now);
        adjustment.status = AdjustmentStatus.APPLIED;
        adjustment.reason = null;
        List<StockAdjustmentItem> validated = validateAppliedItems(commandId, items);
        adjustment.items = new ArrayList<>(validated);
        return adjustment;
    }

    public static StockAdjustment rejected(
            UUID commandId, UUID orderId, RejectionReason reason, List<StockAdjustmentItem> items, Instant now) {
        StockAdjustment adjustment = newResult(commandId, orderId, now);
        adjustment.status = AdjustmentStatus.REJECTED;
        adjustment.reason = Objects.requireNonNull(reason, "reason");
        List<StockAdjustmentItem> validated = validateRejectedItems(commandId, items);
        adjustment.items = new ArrayList<>(validated);
        return adjustment;
    }

    private static StockAdjustment newResult(UUID commandId, UUID orderId, Instant now) {
        StockAdjustment adjustment = new StockAdjustment();
        adjustment.commandId = Objects.requireNonNull(commandId, "commandId");
        adjustment.orderId = Objects.requireNonNull(orderId, "orderId");
        adjustment.processedAt = Objects.requireNonNull(now, "now");
        adjustment.createdAt = now;
        adjustment.updatedAt = now;
        return adjustment;
    }

    private static List<StockAdjustmentItem> validateAppliedItems(
            UUID commandId, List<StockAdjustmentItem> items) {
        List<StockAdjustmentItem> validated = validateItems(commandId, items);
        for (StockAdjustmentItem item : validated) {
            if (item.getOutcome() != AdjustmentStatus.APPLIED) {
                throw new IllegalArgumentException("An applied adjustment only accepts applied items");
            }
        }
        return sorted(validated);
    }

    private static List<StockAdjustmentItem> validateRejectedItems(
            UUID commandId, List<StockAdjustmentItem> items) {
        List<StockAdjustmentItem> validated = validateItems(commandId, items);
        if (!validated.isEmpty()
                && validated.stream().noneMatch(item -> item.getOutcome() == AdjustmentStatus.REJECTED)) {
            throw new IllegalArgumentException("A rejected adjustment must contain a rejected item");
        }
        return sorted(validated);
    }

    private static List<StockAdjustmentItem> validateItems(UUID commandId, List<StockAdjustmentItem> items) {
        if (items == null) {
            return List.of();
        }
        List<StockAdjustmentItem> validated = new ArrayList<>();
        for (StockAdjustmentItem item : items) {
            if (item == null) {
                throw new IllegalArgumentException("Adjustment items cannot contain null entries");
            }
            if (!Objects.equals(item.getCommandId(), commandId)) {
                throw new IllegalArgumentException("Adjustment items must belong to the same command");
            }
            validated.add(item);
        }
        return validated;
    }

    private static List<StockAdjustmentItem> sorted(List<StockAdjustmentItem> items) {
        return items.stream()
                .sorted(Comparator.comparing(StockAdjustmentItem::getProductId))
                .toList();
    }

    @Override
    public UUID getId() {
        return commandId;
    }

    @Override
    public boolean isNew() {
        return fresh;
    }

    @PostLoad
    @PostPersist
    void markPersisted() {
        this.fresh = false;
    }
}
