package com.friendlyeshop.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockReleaseItem;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockReleaseMessage;
import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.model.StockReservation;
import com.friendlyeshop.catalog.model.enums.RejectionReason;
import com.friendlyeshop.catalog.repository.ProductRepository;
import com.friendlyeshop.catalog.repository.StockReservationRepository;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class StockReleaseServiceTest {

    private final StockReservationRepository reservationRepository =
            mock(StockReservationRepository.class);

    private final ProductRepository productRepository = mock(ProductRepository.class);

    private final StockReleaseService service =
            new StockReleaseService(reservationRepository, productRepository);

    private final UUID orderId = UUID.randomUUID();

    private final UUID productId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(reservationRepository.findByIdForUpdate(orderId))
                .thenReturn(Optional.of(StockReservation.reserved(
                        UUID.randomUUID(), orderId, Instant.now())));
    }

    @Test
    void releasesReservedStockAggregatingRepeatedItems() {
        Product product = mock(Product.class);
        when(productRepository.findByIdForUpdate(productId)).thenReturn(Optional.of(product));
        StockReleaseMessage message = message(
                new StockReleaseItem(productId, 2), new StockReleaseItem(productId, 3));

        StockReleaseOutcome outcome = service.release(message);

        assertThat(outcome).isEqualTo(StockReleaseOutcome.RELEASED);
        verify(product).release(5);
        verify(reservationRepository).saveAndFlush(any(StockReservation.class));
    }

    @Test
    void ignoredWhenReservationWasAlreadyReleased() {
        StockReservation reservation = StockReservation.reserved(
                UUID.randomUUID(), orderId, Instant.now());
        reservation.release(Instant.now());
        when(reservationRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(reservation));

        StockReleaseOutcome outcome = service.release(message(new StockReleaseItem(productId, 1)));

        assertThat(outcome).isEqualTo(StockReleaseOutcome.IGNORED);
        verify(productRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void ignoredWhenReservationWasRejected() {
        when(reservationRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(
                StockReservation.rejected(
                        UUID.randomUUID(), orderId, RejectionReason.OUT_OF_STOCK, Instant.now())));

        StockReleaseOutcome outcome = service.release(message(new StockReleaseItem(productId, 1)));

        assertThat(outcome).isEqualTo(StockReleaseOutcome.IGNORED);
    }

    @Test
    void unknownWhenNoReservationExists() {
        when(reservationRepository.findByIdForUpdate(orderId)).thenReturn(Optional.empty());

        StockReleaseOutcome outcome = service.release(message(new StockReleaseItem(productId, 1)));

        assertThat(outcome).isEqualTo(StockReleaseOutcome.UNKNOWN);
    }

    @Test
    void marksReleasedEvenWhenProductIsMissing() {
        when(productRepository.findByIdForUpdate(productId)).thenReturn(Optional.empty());

        StockReleaseOutcome outcome = service.release(message(new StockReleaseItem(productId, 1)));

        assertThat(outcome).isEqualTo(StockReleaseOutcome.RELEASED);
        verify(productRepository).findByIdForUpdate(productId);
    }

    @Test
    void ignoresInvalidItems() {
        StockReleaseMessage message = message(
                null,
                new StockReleaseItem(null, 1),
                new StockReleaseItem(productId, null),
                new StockReleaseItem(productId, 0),
                new StockReleaseItem(productId, -3));

        StockReleaseOutcome outcome = service.release(message);

        assertThat(outcome).isEqualTo(StockReleaseOutcome.RELEASED);
        verify(productRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void supportsMissingItemList() {
        StockReleaseOutcome outcome = service.release(
                new StockReleaseMessage(UUID.randomUUID(), orderId, Instant.now(), null));

        assertThat(outcome).isEqualTo(StockReleaseOutcome.RELEASED);
    }

    @Test
    void clampsOverflowingAggregatedQuantity() {
        Product product = mock(Product.class);
        when(productRepository.findByIdForUpdate(productId)).thenReturn(Optional.of(product));
        StockReleaseMessage message = message(
                new StockReleaseItem(productId, Integer.MAX_VALUE),
                new StockReleaseItem(productId, 1));

        service.release(message);

        verify(product).release(Integer.MAX_VALUE);
    }

    private StockReleaseMessage message(StockReleaseItem... items) {
        return new StockReleaseMessage(
                UUID.randomUUID(), orderId, Instant.now(), Arrays.asList(items));
    }
}
