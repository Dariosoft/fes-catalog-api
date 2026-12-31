package com.friendlyeshop.catalog.model;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

public class StockAdjustmentItemId implements Serializable {

    private static final long serialVersionUID = 1L;

    private UUID commandId;

    private UUID productId;

    public StockAdjustmentItemId() {
    }

    public StockAdjustmentItemId(UUID commandId, UUID productId) {
        this.commandId = commandId;
        this.productId = productId;
    }

    public UUID getCommandId() {
        return commandId;
    }

    public UUID getProductId() {
        return productId;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof StockAdjustmentItemId that)) {
            return false;
        }
        return Objects.equals(commandId, that.commandId) && Objects.equals(productId, that.productId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(commandId, productId);
    }
}
