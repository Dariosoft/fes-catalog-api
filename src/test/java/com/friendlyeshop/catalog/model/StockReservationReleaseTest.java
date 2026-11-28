package com.friendlyeshop.catalog.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.friendlyeshop.catalog.model.enums.RejectionReason;
import com.friendlyeshop.catalog.model.enums.ReservationStatus;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StockReservationReleaseTest {

    private static final UUID ORDER_ID = UUID.randomUUID();

    private static final UUID EVENT_ID = UUID.randomUUID();

    private static final Instant RESERVED_AT = Instant.parse("2026-11-25T12:00:00Z");

    private static final Instant RELEASED_AT = Instant.parse("2026-11-26T12:00:00Z");

    @Test
    void reservedReservationBecomesReleased() {
        StockReservation reservation = StockReservation.reserved(EVENT_ID, ORDER_ID, RESERVED_AT);

        reservation.release(RELEASED_AT);

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.RELEASED);
        assertThat(reservation.getReleasedAt()).isEqualTo(RELEASED_AT);
        assertThat(reservation.getReservedAt()).isEqualTo(RESERVED_AT);
    }

    @Test
    void rejectedReservationIsNotReleased() {
        StockReservation reservation = StockReservation.rejected(
                EVENT_ID, ORDER_ID, RejectionReason.OUT_OF_STOCK, RESERVED_AT);

        reservation.release(RELEASED_AT);

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.REJECTED);
        assertThat(reservation.getReleasedAt()).isNull();
    }
}
