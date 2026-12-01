package com.friendlyeshop.catalog.service;

import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockReleaseItem;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockReleaseMessage;
import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.model.StockReservation;
import com.friendlyeshop.catalog.model.enums.ReservationStatus;
import com.friendlyeshop.catalog.repository.ProductRepository;
import com.friendlyeshop.catalog.repository.StockReservationRepository;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StockReleaseService {

    private final StockReservationRepository reservationRepository;

    private final ProductRepository productRepository;

    public StockReleaseService(
            StockReservationRepository reservationRepository, ProductRepository productRepository) {
        this.reservationRepository = reservationRepository;
        this.productRepository = productRepository;
    }

    @Transactional
    public StockReleaseOutcome release(StockReleaseMessage message) {
        Optional<StockReservation> stored = reservationRepository.findByIdForUpdate(message.orderId());
        if (stored.isEmpty()) {
            return StockReleaseOutcome.UNKNOWN;
        }
        StockReservation reservation = stored.get();
        if (reservation.getStatus() != ReservationStatus.RESERVED) {
            return StockReleaseOutcome.IGNORED;
        }
        Map<UUID, Integer> quantities = aggregate(message.items());
        for (Map.Entry<UUID, Integer> entry : quantities.entrySet()) {
            Optional<Product> product = productRepository.findByIdForUpdate(entry.getKey());
            product.ifPresent(value -> value.release(entry.getValue()));
        }
        reservation.release(Instant.now());
        reservationRepository.saveAndFlush(reservation);
        return StockReleaseOutcome.RELEASED;
    }

    private Map<UUID, Integer> aggregate(List<StockReleaseItem> items) {
        if (items == null || items.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Long> totals = new LinkedHashMap<>();
        for (StockReleaseItem item : items) {
            if (item == null || item.productId() == null || item.quantity() == null
                    || item.quantity() <= 0) {
                continue;
            }
            totals.merge(item.productId(), (long) item.quantity(), Long::sum);
        }
        Map<UUID, Integer> quantities = new LinkedHashMap<>();
        totals.forEach((productId, total) ->
                quantities.put(productId, total > Integer.MAX_VALUE ? Integer.MAX_VALUE : total.intValue()));
        return quantities;
    }
}
