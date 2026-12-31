package com.friendlyeshop.catalog.service;

import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockAdjustmentItemMessage;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockAdjustmentMessage;
import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.model.StockAdjustment;
import com.friendlyeshop.catalog.model.StockAdjustmentItem;
import com.friendlyeshop.catalog.model.enums.AdjustmentStatus;
import com.friendlyeshop.catalog.model.enums.RejectionReason;
import com.friendlyeshop.catalog.repository.ProductRepository;
import com.friendlyeshop.catalog.repository.StockAdjustmentRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StockAdjustmentService {

    private static final Logger LOGGER = LoggerFactory.getLogger(StockAdjustmentService.class);

    private final StockAdjustmentRepository adjustmentRepository;

    private final ProductRepository productRepository;

    public StockAdjustmentService(
            StockAdjustmentRepository adjustmentRepository, ProductRepository productRepository) {
        this.adjustmentRepository = adjustmentRepository;
        this.productRepository = productRepository;
    }

    @Transactional
    public StockAdjustment adjust(StockAdjustmentMessage message) {
        Optional<StockAdjustment> stored = adjustmentRepository.findDetailedByCommandId(message.commandId());
        if (stored.isPresent()) {
            return stored.get();
        }
        Instant now = Instant.now();
        Optional<RejectionReason> structureIssue = validateStructure(message.items());
        if (structureIssue.isPresent()) {
            return persistRejected(message, structureIssue.get(), List.of(), now);
        }
        Optional<RejectionReason> quantityIssue = validateQuantities(message.items());
        if (quantityIssue.isPresent()) {
            return persistRejected(message, quantityIssue.get(), List.of(), now);
        }
        Optional<Map<UUID, Integer>> aggregated = aggregateDeltas(message.items());
        if (aggregated.isEmpty()) {
            return persistRejected(message, RejectionReason.INVALID_QUANTITY, List.of(), now);
        }
        return applyDeltas(message, aggregated.get(), now);
    }

    @Transactional(readOnly = true)
    public Optional<StockAdjustment> find(UUID commandId) {
        return adjustmentRepository.findDetailedByCommandId(commandId);
    }

    private Optional<RejectionReason> validateStructure(List<StockAdjustmentItemMessage> items) {
        if (items == null || items.isEmpty()) {
            return Optional.of(RejectionReason.INVALID_ORDER);
        }
        for (StockAdjustmentItemMessage item : items) {
            if (item == null || item.productId() == null) {
                return Optional.of(RejectionReason.INVALID_ORDER);
            }
        }
        return Optional.empty();
    }

    private Optional<RejectionReason> validateQuantities(List<StockAdjustmentItemMessage> items) {
        for (StockAdjustmentItemMessage item : items) {
            if (item.delta() == null || item.delta() == 0) {
                return Optional.of(RejectionReason.INVALID_QUANTITY);
            }
        }
        return Optional.empty();
    }

    private Optional<Map<UUID, Integer>> aggregateDeltas(List<StockAdjustmentItemMessage> items) {
        Map<UUID, Long> totals = new TreeMap<>();
        for (StockAdjustmentItemMessage item : items) {
            long accumulated;
            try {
                accumulated = Math.addExact(totals.getOrDefault(item.productId(), 0L), (long) item.delta());
            } catch (ArithmeticException overflow) {
                return Optional.empty();
            }
            totals.put(item.productId(), accumulated);
        }
        Map<UUID, Integer> deltas = new TreeMap<>();
        for (Map.Entry<UUID, Long> entry : totals.entrySet()) {
            long total = entry.getValue();
            if (total > Integer.MAX_VALUE || total < -Integer.MAX_VALUE) {
                return Optional.empty();
            }
            deltas.put(entry.getKey(), (int) total);
        }
        return Optional.of(deltas);
    }

    private StockAdjustment applyDeltas(
            StockAdjustmentMessage message, Map<UUID, Integer> deltas, Instant now) {
        Map<UUID, Product> products = lockProducts(deltas.keySet());
        Map<UUID, StockAdjustmentItem> results = new TreeMap<>();
        applyReleases(message.commandId(), deltas, products, results);
        applyIncreases(message.commandId(), deltas, products, results);
        applyZeroDeltas(message.commandId(), deltas, results);
        List<StockAdjustmentItem> items = new ArrayList<>(results.values());
        Optional<RejectionReason> globalReason = selectGlobalReason(items);
        StockAdjustment adjustment = globalReason
                .map(reason -> StockAdjustment.rejected(message.commandId(), message.orderId(), reason, items, now))
                .orElseGet(() -> StockAdjustment.applied(message.commandId(), message.orderId(), items, now));
        adjustmentRepository.saveAndFlush(adjustment);
        LOGGER.info("Stock adjustment processed command={} order={} status={} reason={} items={}",
                adjustment.getCommandId(), adjustment.getOrderId(), adjustment.getStatus(),
                adjustment.getReason(), items.size());
        return adjustment;
    }

    private Map<UUID, Product> lockProducts(Set<UUID> productIds) {
        Map<UUID, Product> locked = new LinkedHashMap<>();
        for (UUID productId : productIds) {
            productRepository.findByIdForUpdate(productId)
                    .ifPresent(product -> locked.put(productId, product));
        }
        return locked;
    }

    private void applyReleases(UUID commandId, Map<UUID, Integer> deltas, Map<UUID, Product> products,
            Map<UUID, StockAdjustmentItem> results) {
        for (Map.Entry<UUID, Integer> entry : deltas.entrySet()) {
            int delta = entry.getValue();
            if (delta >= 0) {
                continue;
            }
            Product product = products.get(entry.getKey());
            if (product == null) {
                results.put(entry.getKey(), StockAdjustmentItem.rejected(
                        commandId, entry.getKey(), delta, RejectionReason.PRODUCT_NOT_FOUND));
                continue;
            }
            product.release(-delta);
            results.put(entry.getKey(), StockAdjustmentItem.applied(commandId, entry.getKey(), delta));
        }
    }

    private void applyIncreases(UUID commandId, Map<UUID, Integer> deltas, Map<UUID, Product> products,
            Map<UUID, StockAdjustmentItem> results) {
        for (Map.Entry<UUID, Integer> entry : deltas.entrySet()) {
            int delta = entry.getValue();
            if (delta <= 0) {
                continue;
            }
            UUID productId = entry.getKey();
            Product product = products.get(productId);
            if (product == null) {
                results.put(productId, StockAdjustmentItem.rejected(
                        commandId, productId, delta, RejectionReason.PRODUCT_NOT_FOUND));
            } else if (!product.isReservable()) {
                results.put(productId, StockAdjustmentItem.rejected(
                        commandId, productId, delta, RejectionReason.PRODUCT_NOT_AVAILABLE));
            } else if (!product.canCover(delta)) {
                results.put(productId, StockAdjustmentItem.rejected(
                        commandId, productId, delta, RejectionReason.OUT_OF_STOCK));
            } else {
                product.reserve(delta);
                results.put(productId, StockAdjustmentItem.applied(commandId, productId, delta));
            }
        }
    }

    private void applyZeroDeltas(UUID commandId, Map<UUID, Integer> deltas,
            Map<UUID, StockAdjustmentItem> results) {
        for (Map.Entry<UUID, Integer> entry : deltas.entrySet()) {
            if (entry.getValue() == 0) {
                results.put(entry.getKey(),
                        StockAdjustmentItem.applied(commandId, entry.getKey(), 0));
            }
        }
    }

    private Optional<RejectionReason> selectGlobalReason(List<StockAdjustmentItem> items) {
        RejectionReason selected = null;
        for (StockAdjustmentItem item : items) {
            if (item.getOutcome() != AdjustmentStatus.REJECTED) {
                continue;
            }
            RejectionReason reason = item.getReason();
            if (selected == null || precedence(reason) < precedence(selected)) {
                selected = reason;
            }
        }
        return Optional.ofNullable(selected);
    }

    private int precedence(RejectionReason reason) {
        if (reason == RejectionReason.PRODUCT_NOT_FOUND) {
            return 0;
        }
        if (reason == RejectionReason.PRODUCT_NOT_AVAILABLE) {
            return 1;
        }
        return 2;
    }

    private StockAdjustment persistRejected(StockAdjustmentMessage message, RejectionReason reason,
            List<StockAdjustmentItem> items, Instant now) {
        StockAdjustment rejected = StockAdjustment.rejected(
                message.commandId(), message.orderId(), reason, items, now);
        adjustmentRepository.saveAndFlush(rejected);
        LOGGER.warn("Stock adjustment rejected command={} order={} reason={}",
                message.commandId(), message.orderId(), reason);
        return rejected;
    }
}
