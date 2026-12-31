package com.friendlyeshop.catalog.model.dto.out;

import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.model.enums.Currency;
import com.friendlyeshop.catalog.model.enums.ProductStage;
import java.math.BigDecimal;
import java.util.UUID;

public record ProductLookupResponse(
        UUID id,
        UUID ownerAccountId,
        String name,
        BigDecimal price,
        Currency currency,
        Integer stock,
        ProductStage stage) {

    public static ProductLookupResponse from(Product product) {
        return new ProductLookupResponse(
                product.getId(),
                product.getOwnerAccountId(),
                product.getName(),
                product.getPrice(),
                product.getCurrency(),
                product.getStock(),
                product.getStage());
    }
}
