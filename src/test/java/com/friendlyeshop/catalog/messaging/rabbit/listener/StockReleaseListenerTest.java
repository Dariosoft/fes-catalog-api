package com.friendlyeshop.catalog.messaging.rabbit.listener;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.friendlyeshop.catalog.exception.StockResultPublishException;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockAdjustmentItemMessage;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockAdjustmentMessage;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockReleaseMessage;
import com.friendlyeshop.catalog.messaging.rabbit.publisher.StockReleaseDeadLetterPublisher;
import com.friendlyeshop.catalog.messaging.rabbit.publisher.StockResultPublisher;
import com.friendlyeshop.catalog.messaging.rabbit.reader.StockAdjustmentMessageReader;
import com.friendlyeshop.catalog.messaging.rabbit.reader.StockReleaseMessageReader;
import com.friendlyeshop.catalog.model.StockAdjustment;
import com.friendlyeshop.catalog.model.StockAdjustmentItem;
import com.friendlyeshop.catalog.model.enums.RejectionReason;
import com.friendlyeshop.catalog.service.StockAdjustmentService;
import com.friendlyeshop.catalog.service.StockReleaseService;
import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class StockReleaseListenerTest {

    private static final String RETRY_QUEUE = "stock.release.retry";

    private static final Instant NOW = Instant.parse("2026-12-31T12:00:00Z");

    @Mock
    private StockReleaseMessageReader reader;

    @Mock
    private StockAdjustmentMessageReader adjustmentReader;

    @Mock
    private StockReleaseService releaseService;

    @Mock
    private StockAdjustmentService adjustmentService;

    @Mock
    private StockResultPublisher resultPublisher;

    @Mock
    private StockReleaseDeadLetterPublisher deadLetterPublisher;

    @Mock
    private Channel channel;

    private StockReleaseListener listener;

    @BeforeEach
    void setUp() {
        listener = new StockReleaseListener(reader, adjustmentReader, releaseService, adjustmentService,
                resultPublisher, deadLetterPublisher);
        lenient().when(adjustmentReader.isAdjustment(any())).thenReturn(false);
    }

    @Test
    void acknowledgesProcessedCommand() throws IOException {
        Message message = message();
        when(reader.read(message.getBody())).thenReturn(Optional.of(command()));

        listener.onStockRelease(message, channel);

        verify(releaseService).release(any());
        verify(channel).basicAck(9L, false);
        verify(adjustmentService, never()).adjust(any());
        verify(resultPublisher, never()).publishAdjustment(any());
    }

    @Test
    void nacksWhenMessageCannotBeParsed() throws IOException {
        Message message = message();
        when(reader.read(message.getBody())).thenReturn(Optional.empty());

        listener.onStockRelease(message, channel);

        verify(channel).basicNack(9L, false, false);
    }

    @Test
    void nacksWhenServiceFails() throws IOException {
        Message message = message();
        when(reader.read(message.getBody())).thenReturn(Optional.of(command()));
        doThrow(new RuntimeException("boom")).when(releaseService).release(any());

        listener.onStockRelease(message, channel);

        verify(channel).basicNack(9L, false, false);
    }

    @Test
    void deadLettersAfterMaxAttempts() throws IOException {
        Message message = messageWithRetries(5);
        when(reader.read(message.getBody())).thenReturn(Optional.empty());

        listener.onStockRelease(message, channel);

        verify(deadLetterPublisher).publish(message);
        verify(channel).basicAck(9L, false);
    }

    @Test
    void appliesPublishesAndAcknowledgesAdjustment() throws IOException {
        Message message = message();
        StockAdjustmentMessage adjustmentMessage = adjustmentMessage();
        StockAdjustment adjustment = adjustment(adjustmentMessage.commandId());
        when(adjustmentReader.isAdjustment(message.getBody())).thenReturn(true);
        when(adjustmentReader.read(message.getBody())).thenReturn(Optional.of(adjustmentMessage));
        when(adjustmentService.adjust(adjustmentMessage)).thenReturn(adjustment);

        listener.onStockRelease(message, channel);

        verify(adjustmentService).adjust(adjustmentMessage);
        verify(resultPublisher).publishAdjustment(adjustment);
        verify(channel).basicAck(9L, false);
        verify(releaseService, never()).release(any());
        verify(reader, never()).read(any());
    }

    @Test
    void publishesRejectedAdjustmentAndAcknowledges() throws IOException {
        Message message = message();
        StockAdjustmentMessage adjustmentMessage = adjustmentMessage();
        StockAdjustment adjustment = StockAdjustment.rejected(adjustmentMessage.commandId(),
                adjustmentMessage.orderId(), RejectionReason.OUT_OF_STOCK, List.of(), NOW);
        when(adjustmentReader.isAdjustment(message.getBody())).thenReturn(true);
        when(adjustmentReader.read(message.getBody())).thenReturn(Optional.of(adjustmentMessage));
        when(adjustmentService.adjust(adjustmentMessage)).thenReturn(adjustment);

        listener.onStockRelease(message, channel);

        verify(resultPublisher).publishAdjustment(adjustment);
        verify(channel).basicAck(9L, false);
    }

    @Test
    void nacksUnreadableAdjustmentWithoutPublishingResult() throws IOException {
        Message message = message();
        when(adjustmentReader.isAdjustment(message.getBody())).thenReturn(true);
        when(adjustmentReader.read(message.getBody())).thenReturn(Optional.empty());

        listener.onStockRelease(message, channel);

        verify(channel).basicNack(9L, false, false);
        verify(adjustmentService, never()).adjust(any());
        verify(resultPublisher, never()).publishAdjustment(any());
    }

    @Test
    void deadLettersUnreadableAdjustmentAfterMaxAttemptsWithoutResult() throws IOException {
        Message message = messageWithRetries(5);
        when(adjustmentReader.isAdjustment(message.getBody())).thenReturn(true);
        when(adjustmentReader.read(message.getBody())).thenReturn(Optional.empty());

        listener.onStockRelease(message, channel);

        verify(deadLetterPublisher).publish(message);
        verify(channel).basicAck(9L, false);
        verify(resultPublisher, never()).publishAdjustment(any());
    }

    @Test
    void nacksWhenAdjustmentServiceFails() throws IOException {
        Message message = message();
        StockAdjustmentMessage adjustmentMessage = adjustmentMessage();
        when(adjustmentReader.isAdjustment(message.getBody())).thenReturn(true);
        when(adjustmentReader.read(message.getBody())).thenReturn(Optional.of(adjustmentMessage));
        doThrow(new RuntimeException("db down")).when(adjustmentService).adjust(any());

        listener.onStockRelease(message, channel);

        verify(channel).basicNack(9L, false, false);
        verify(resultPublisher, never()).publishAdjustment(any());
    }

    @Test
    void nacksWhenAdjustmentPublicationFails() throws IOException {
        Message message = message();
        StockAdjustmentMessage adjustmentMessage = adjustmentMessage();
        StockAdjustment adjustment = adjustment(adjustmentMessage.commandId());
        when(adjustmentReader.isAdjustment(message.getBody())).thenReturn(true);
        when(adjustmentReader.read(message.getBody())).thenReturn(Optional.of(adjustmentMessage));
        when(adjustmentService.adjust(adjustmentMessage)).thenReturn(adjustment);
        doThrow(new StockResultPublishException("not confirmed")).when(resultPublisher)
                .publishAdjustment(adjustment);

        listener.onStockRelease(message, channel);

        verify(channel).basicNack(9L, false, false);
    }

    @Test
    void deadLettersWhenAdjustmentPublicationKeepsFailingAtMaxAttempts() throws IOException {
        Message message = messageWithRetries(5);
        StockAdjustmentMessage adjustmentMessage = adjustmentMessage();
        StockAdjustment adjustment = adjustment(adjustmentMessage.commandId());
        when(adjustmentReader.isAdjustment(message.getBody())).thenReturn(true);
        when(adjustmentReader.read(message.getBody())).thenReturn(Optional.of(adjustmentMessage));
        when(adjustmentService.adjust(adjustmentMessage)).thenReturn(adjustment);
        doThrow(new StockResultPublishException("not confirmed")).when(resultPublisher)
                .publishAdjustment(adjustment);

        listener.onStockRelease(message, channel);

        verify(deadLetterPublisher).publish(message);
        verify(channel).basicAck(9L, false);
    }

    @Test
    void replaysStoredAdjustmentOnCommandConflict() throws IOException {
        Message message = message();
        StockAdjustmentMessage adjustmentMessage = adjustmentMessage();
        StockAdjustment stored = adjustment(adjustmentMessage.commandId());
        when(adjustmentReader.isAdjustment(message.getBody())).thenReturn(true);
        when(adjustmentReader.read(message.getBody())).thenReturn(Optional.of(adjustmentMessage));
        when(adjustmentService.adjust(adjustmentMessage))
                .thenThrow(new DataIntegrityViolationException("duplicate command"));
        when(adjustmentService.find(adjustmentMessage.commandId())).thenReturn(Optional.of(stored));

        listener.onStockRelease(message, channel);

        verify(adjustmentService).find(adjustmentMessage.commandId());
        verify(resultPublisher).publishAdjustment(stored);
        verify(channel).basicAck(9L, false);
        verify(deadLetterPublisher, never()).publish(any());
    }

    @Test
    void retriesCommandConflictWhenStoredAdjustmentCannotBeFound() throws IOException {
        Message message = message();
        StockAdjustmentMessage adjustmentMessage = adjustmentMessage();
        when(adjustmentReader.isAdjustment(message.getBody())).thenReturn(true);
        when(adjustmentReader.read(message.getBody())).thenReturn(Optional.of(adjustmentMessage));
        when(adjustmentService.adjust(adjustmentMessage))
                .thenThrow(new DataIntegrityViolationException("duplicate command"));
        when(adjustmentService.find(adjustmentMessage.commandId())).thenReturn(Optional.empty());

        listener.onStockRelease(message, channel);

        verify(channel).basicNack(9L, false, false);
        verify(resultPublisher, never()).publishAdjustment(any());
    }

    @Test
    void retriesWhenReplayPublicationFails() throws IOException {
        Message message = message();
        StockAdjustmentMessage adjustmentMessage = adjustmentMessage();
        StockAdjustment stored = adjustment(adjustmentMessage.commandId());
        when(adjustmentReader.isAdjustment(message.getBody())).thenReturn(true);
        when(adjustmentReader.read(message.getBody())).thenReturn(Optional.of(adjustmentMessage));
        when(adjustmentService.adjust(adjustmentMessage))
                .thenThrow(new DataIntegrityViolationException("duplicate command"));
        when(adjustmentService.find(adjustmentMessage.commandId())).thenReturn(Optional.of(stored));
        doThrow(new StockResultPublishException("not confirmed")).when(resultPublisher)
                .publishAdjustment(stored);

        listener.onStockRelease(message, channel);

        verify(channel).basicNack(9L, false, false);
        verify(deadLetterPublisher, never()).publish(any());
    }

    private Message message() {
        return new Message("{}".getBytes(), properties());
    }

    private Message messageWithRetries(long count) {
        MessageProperties properties = properties();
        properties.setHeader("x-death", List.of(Map.of("queue", RETRY_QUEUE, "count", count)));
        return new Message("{}".getBytes(), properties);
    }

    private MessageProperties properties() {
        MessageProperties properties = new MessageProperties();
        properties.setDeliveryTag(9L);
        return properties;
    }

    private StockReleaseMessage command() {
        return new StockReleaseMessage(
                UUID.randomUUID(), UUID.randomUUID(), Instant.now(), List.of());
    }

    private StockAdjustmentMessage adjustmentMessage() {
        return new StockAdjustmentMessage(UUID.randomUUID(), UUID.randomUUID(), NOW,
                List.of(new StockAdjustmentItemMessage(UUID.randomUUID(), 1)));
    }

    private StockAdjustment adjustment(UUID commandId) {
        return StockAdjustment.applied(commandId, UUID.randomUUID(),
                List.of(StockAdjustmentItem.applied(commandId, UUID.randomUUID(), 1)), NOW);
    }
}
