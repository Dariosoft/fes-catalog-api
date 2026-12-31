package com.friendlyeshop.catalog.messaging.rabbit.publisher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

import com.friendlyeshop.catalog.exception.StockResultPublishException;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockAdjustmentAppliedItem;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockAdjustmentRejectedItem;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockAdjustmentRejectedMessage;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockAdjustmentReservedMessage;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockRejectedMessage;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockReservedMessage;
import com.friendlyeshop.catalog.model.StockAdjustment;
import com.friendlyeshop.catalog.model.StockAdjustmentItem;
import com.friendlyeshop.catalog.model.StockReservation;
import com.friendlyeshop.catalog.model.enums.RejectionReason;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

@ExtendWith(MockitoExtension.class)
class StockResultPublisherTest {

    private static final String EXCHANGE = "stock";

    private static final UUID ORDER_ID = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001");

    private static final UUID EVENT_ID = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000002");

    private static final Instant AT = Instant.parse("2026-11-25T12:00:00Z");

    @Mock
    private RabbitTemplate rabbitTemplate;

    private StockResultPublisher publisher;

    @BeforeEach
    void setUp() {
        publisher = new StockResultPublisher(rabbitTemplate);
    }

    @Test
    void publishesReservedResultToTheStockExchange() {
        StockReservation reservation = StockReservation.reserved(EVENT_ID, ORDER_ID, AT);
        confirmWith(true);

        publisher.publish(reservation);

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(rabbitTemplate).convertAndSend(eq(EXCHANGE), eq("stock.reserved"), payload.capture(),
                any(CorrelationData.class));
        assertThat(payload.getValue()).isEqualTo(new StockReservedMessage(EVENT_ID, ORDER_ID, AT));
    }

    @Test
    void publishesRejectedResultToTheStockExchange() {
        StockReservation reservation = StockReservation.rejected(
                EVENT_ID, ORDER_ID, RejectionReason.OUT_OF_STOCK, AT);
        confirmWith(true);

        publisher.publish(reservation);

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(rabbitTemplate).convertAndSend(eq(EXCHANGE), eq("stock.rejected"), payload.capture(),
                any(CorrelationData.class));
        assertThat(payload.getValue())
                .isEqualTo(new StockRejectedMessage(EVENT_ID, ORDER_ID, RejectionReason.OUT_OF_STOCK, AT));
    }

    @Test
    void failsWhenTheBrokerDoesNotAcknowledgeTheResult() {
        StockReservation reservation = StockReservation.reserved(EVENT_ID, ORDER_ID, AT);
        confirmWith(false);

        assertThatThrownBy(() -> publisher.publish(reservation))
                .isInstanceOf(StockResultPublishException.class)
                .hasMessageContaining("rejected");
    }

    @Test
    void failsWhenTheConfirmationFails() {
        StockReservation reservation = StockReservation.reserved(EVENT_ID, ORDER_ID, AT);
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(3);
            correlation.getFuture().completeExceptionally(new AmqpException("connection lost"));
            return null;
        }).when(rabbitTemplate).convertAndSend(eq(EXCHANGE), eq("stock.reserved"), any(Object.class),
                any(CorrelationData.class));

        assertThatThrownBy(() -> publisher.publish(reservation))
                .isInstanceOf(StockResultPublishException.class)
                .hasMessageContaining("did not confirm");
    }

    @Test
    void publishesAppliedAdjustmentResultToTheStockExchange() {
        UUID commandId = UUID.fromString("cccccccc-0000-4000-8000-000000000003");
        UUID firstProduct = UUID.fromString("00000000-0000-4000-8000-000000000010");
        UUID secondProduct = UUID.fromString("00000000-0000-4000-8000-000000000020");
        StockAdjustment adjustment = StockAdjustment.applied(commandId, ORDER_ID, List.of(
                StockAdjustmentItem.applied(commandId, secondProduct, 2),
                StockAdjustmentItem.applied(commandId, firstProduct, -1)), AT);
        confirmWith(true);

        publisher.publishAdjustment(adjustment);

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(rabbitTemplate).convertAndSend(eq(EXCHANGE), eq("stock.reserved"), payload.capture(),
                any(CorrelationData.class));
        assertThat(payload.getValue()).isEqualTo(new StockAdjustmentReservedMessage(
                commandId, ORDER_ID, AT,
                List.of(new StockAdjustmentAppliedItem(firstProduct, -1),
                        new StockAdjustmentAppliedItem(secondProduct, 2))));
    }

    @Test
    void publishesPartiallyRejectedAdjustmentWithAppliedAndRejectedItems() {
        UUID commandId = UUID.fromString("cccccccc-0000-4000-8000-000000000004");
        UUID rejectedProduct = UUID.fromString("00000000-0000-4000-8000-000000000010");
        UUID appliedProduct = UUID.fromString("00000000-0000-4000-8000-000000000020");
        StockAdjustment adjustment = StockAdjustment.rejected(commandId, ORDER_ID, RejectionReason.OUT_OF_STOCK,
                List.of(StockAdjustmentItem.rejected(commandId, rejectedProduct, 2, RejectionReason.OUT_OF_STOCK),
                        StockAdjustmentItem.applied(commandId, appliedProduct, -1)), AT);
        confirmWith(true);

        publisher.publishAdjustment(adjustment);

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(rabbitTemplate).convertAndSend(eq(EXCHANGE), eq("stock.rejected"), payload.capture(),
                any(CorrelationData.class));
        assertThat(payload.getValue()).isEqualTo(new StockAdjustmentRejectedMessage(
                commandId, ORDER_ID, RejectionReason.OUT_OF_STOCK, AT,
                List.of(new StockAdjustmentAppliedItem(appliedProduct, -1)),
                List.of(new StockAdjustmentRejectedItem(
                        rejectedProduct, 2, RejectionReason.OUT_OF_STOCK))));
    }

    @Test
    void publishesCompleteValidationRejectionWithEmptyLists() {
        UUID commandId = UUID.fromString("cccccccc-0000-4000-8000-000000000005");
        StockAdjustment adjustment = StockAdjustment.rejected(
                commandId, ORDER_ID, RejectionReason.INVALID_QUANTITY, List.of(), AT);
        confirmWith(true);

        publisher.publishAdjustment(adjustment);

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(rabbitTemplate).convertAndSend(eq(EXCHANGE), eq("stock.rejected"), payload.capture(),
                any(CorrelationData.class));
        assertThat(payload.getValue()).isEqualTo(new StockAdjustmentRejectedMessage(
                commandId, ORDER_ID, RejectionReason.INVALID_QUANTITY, AT, List.of(), List.of()));
    }

    @Test
    void failsWhenBrokerDoesNotConfirmAdjustmentResult() {
        UUID commandId = UUID.fromString("cccccccc-0000-4000-8000-000000000006");
        StockAdjustment adjustment = StockAdjustment.applied(
                commandId, ORDER_ID, List.of(), AT);
        confirmWith(false);

        assertThatThrownBy(() -> publisher.publishAdjustment(adjustment))
                .isInstanceOf(StockResultPublishException.class)
                .hasMessageContaining("rejected");
    }

    private void confirmWith(boolean acknowledged) {
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(3);
            correlation.getFuture().complete(new CorrelationData.Confirm(acknowledged, "rejected"));
            return null;
        }).when(rabbitTemplate).convertAndSend(eq(EXCHANGE), any(String.class), any(Object.class),
                any(CorrelationData.class));
    }
}
