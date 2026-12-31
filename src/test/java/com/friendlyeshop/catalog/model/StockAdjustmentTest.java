package com.friendlyeshop.catalog.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.friendlyeshop.catalog.model.enums.AdjustmentStatus;
import com.friendlyeshop.catalog.model.enums.RejectionReason;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StockAdjustmentTest {

    private static final UUID COMMAND_ID = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001");

    private static final UUID ORDER_ID = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000002");

    private static final Instant NOW = Instant.parse("2026-12-31T12:00:00Z");

    @Test
    void appliedAdjustmentKeepsItsResultAndItemsOrderedByProduct() {
        UUID firstProduct = UUID.fromString("00000000-0000-4000-8000-000000000010");
        UUID secondProduct = UUID.fromString("00000000-0000-4000-8000-000000000020");
        List<StockAdjustmentItem> items = new ArrayList<>(List.of(
                StockAdjustmentItem.applied(COMMAND_ID, secondProduct, -1),
                StockAdjustmentItem.applied(COMMAND_ID, firstProduct, 2)));

        StockAdjustment adjustment = StockAdjustment.applied(COMMAND_ID, ORDER_ID, items, NOW);

        assertThat(adjustment.getCommandId()).isEqualTo(COMMAND_ID);
        assertThat(adjustment.getId()).isEqualTo(COMMAND_ID);
        assertThat(adjustment.getOrderId()).isEqualTo(ORDER_ID);
        assertThat(adjustment.getStatus()).isEqualTo(AdjustmentStatus.APPLIED);
        assertThat(adjustment.getReason()).isNull();
        assertThat(adjustment.getProcessedAt()).isEqualTo(NOW);
        assertThat(adjustment.getItems()).extracting(StockAdjustmentItem::getProductId)
                .containsExactly(firstProduct, secondProduct);
        assertThat(adjustment.isNew()).isTrue();
    }

    @Test
    void rejectedAdjustmentKeepsItsReasonAndPartialItemsOrderedByProduct() {
        UUID firstProduct = UUID.fromString("00000000-0000-4000-8000-000000000010");
        UUID secondProduct = UUID.fromString("00000000-0000-4000-8000-000000000020");
        List<StockAdjustmentItem> items = List.of(
                StockAdjustmentItem.rejected(COMMAND_ID, secondProduct, 2, RejectionReason.OUT_OF_STOCK),
                StockAdjustmentItem.applied(COMMAND_ID, firstProduct, -1));

        StockAdjustment adjustment = StockAdjustment.rejected(
                COMMAND_ID, ORDER_ID, RejectionReason.OUT_OF_STOCK, items, NOW);

        assertThat(adjustment.getStatus()).isEqualTo(AdjustmentStatus.REJECTED);
        assertThat(adjustment.getReason()).isEqualTo(RejectionReason.OUT_OF_STOCK);
        assertThat(adjustment.getItems()).extracting(StockAdjustmentItem::getProductId)
                .containsExactly(firstProduct, secondProduct);
        assertThat(adjustment.getItems()).extracting(StockAdjustmentItem::getOutcome)
                .containsExactly(AdjustmentStatus.APPLIED, AdjustmentStatus.REJECTED);
    }

    @Test
    void rejectedAdjustmentWithoutItemsSupportsValidationRejections() {
        StockAdjustment adjustment = StockAdjustment.rejected(
                COMMAND_ID, ORDER_ID, RejectionReason.INVALID_ORDER, List.of(), NOW);

        assertThat(adjustment.getStatus()).isEqualTo(AdjustmentStatus.REJECTED);
        assertThat(adjustment.getReason()).isEqualTo(RejectionReason.INVALID_ORDER);
        assertThat(adjustment.getItems()).isEmpty();
    }

    @Test
    void appliedAdjustmentRejectsRejectedItems() {
        List<StockAdjustmentItem> items = List.of(
                StockAdjustmentItem.rejected(COMMAND_ID, UUID.randomUUID(), 2, RejectionReason.OUT_OF_STOCK));

        assertThatThrownBy(() -> StockAdjustment.applied(COMMAND_ID, ORDER_ID, items, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectedAdjustmentRejectsNonNullReasonRequirement() {
        assertThatThrownBy(() -> StockAdjustment.rejected(COMMAND_ID, ORDER_ID, null, List.of(), NOW))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void rejectedAdjustmentWithItemsRequiresAtLeastOneRejectedItem() {
        List<StockAdjustmentItem> items = List.of(
                StockAdjustmentItem.applied(COMMAND_ID, UUID.randomUUID(), 2));

        assertThatThrownBy(() -> StockAdjustment.rejected(
                COMMAND_ID, ORDER_ID, RejectionReason.OUT_OF_STOCK, items, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void factoriesRejectItemsFromAnotherCommand() {
        List<StockAdjustmentItem> items = List.of(
                StockAdjustmentItem.applied(UUID.randomUUID(), UUID.randomUUID(), 2));

        assertThatThrownBy(() -> StockAdjustment.applied(COMMAND_ID, ORDER_ID, items, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void appliedAdjustmentAcceptsNullItemsAsEmpty() {
        StockAdjustment adjustment = StockAdjustment.applied(COMMAND_ID, ORDER_ID, null, NOW);

        assertThat(adjustment.getItems()).isEmpty();
    }
}
