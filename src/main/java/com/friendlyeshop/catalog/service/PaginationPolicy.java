package com.friendlyeshop.catalog.service;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Sort.Order;

final class PaginationPolicy {

    static final int DEFAULT_PAGE = 1;

    static final int DEFAULT_SIZE = 24;

    static final int MAX_SIZE = 100;

    static final Sort DEFAULT_SORT = Sort.by(Order.desc("createdAt"), Order.asc("id"));

    private PaginationPolicy() {
    }

    static int normalizePage(String rawPage) {
        return parseOrDefault(rawPage, DEFAULT_PAGE);
    }

    static int normalizeSize(String rawSize) {
        return Math.min(parseOrDefault(rawSize, DEFAULT_SIZE), MAX_SIZE);
    }

    static Pageable pageable(int page, int size) {
        return PageRequest.of(page - 1, size);
    }

    static Pageable sortedPageable(int page, int size) {
        return PageRequest.of(page - 1, size, DEFAULT_SORT);
    }

    private static int parseOrDefault(String rawValue, int defaultValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return defaultValue;
        }
        try {
            int parsed = Integer.parseInt(rawValue.trim());
            return parsed < 1 ? defaultValue : parsed;
        } catch (NumberFormatException exception) {
            return defaultValue;
        }
    }
}
