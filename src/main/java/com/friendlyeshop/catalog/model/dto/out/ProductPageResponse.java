package com.friendlyeshop.catalog.model.dto.out;

import java.util.List;

public record ProductPageResponse(
        List<ProductResponse> items,
        int page,
        int size,
        long totalItems,
        int totalPages) {

    public static ProductPageResponse from(List<ProductResponse> items, int page, int size,
            long totalItems, int totalPages) {
        return new ProductPageResponse(items, page, size, totalItems, totalPages);
    }
}
