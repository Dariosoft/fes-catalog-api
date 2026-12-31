package com.friendlyeshop.catalog.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.friendlyeshop.catalog.model.enums.AdjustmentStatus;
import com.friendlyeshop.catalog.model.enums.RejectionReason;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StockAdjustmentItemTest {

    private static final UUID COMMAND_ID = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001");

    private static final UUID PRODUCT_ID = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000002");

    @Test
    void appliedItemKeepsDeltaWithoutReason() {
        StockAdjustmentItem item = StockAdjustmentItem.applied(COMMAND_ID, PRODUCT_ID, 3);

        assertThat(item.getCommandId()).isEqualTo(COMMAND_ID);
        assertThat(item.getProductId()).isEqualTo(PRODUCT_ID);
        assertThat(item.getDelta()).isEqualTo(3);
        assertThat(item.getOutcome()).isEqualTo(AdjustmentStatus.APPLIED);
        assertThat(item.getReason()).isNull();
    }

    @Test
    void rejectedItemKeepsItsReason() {
        StockAdjustmentItem item = StockAdjustmentItem.rejected(
                COMMAND_ID, PRODUCT_ID, -2, RejectionReason.PRODUCT_NOT_FOUND);

        assertThat(item.getDelta()).isEqualTo(-2);
        assertThat(item.getOutcome()).isEqualTo(AdjustmentStatus.REJECTED);
        assertThat(item.getReason()).isEqualTo(RejectionReason.PRODUCT_NOT_FOUND);
    }

    @Test
    void rejectedItemRequiresReason() {
        assertThatThrownBy(() -> StockAdjustmentItem.rejected(COMMAND_ID, PRODUCT_ID, 1, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void itemsRequireCommandAndProductIdentity() {
        assertThatThrownBy(() -> StockAdjustmentItem.applied(null, PRODUCT_ID, 1))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> StockAdjustmentItem.applied(COMMAND_ID, null, 1))
                .isInstanceOf(NullPointerException.class);
    }
}
