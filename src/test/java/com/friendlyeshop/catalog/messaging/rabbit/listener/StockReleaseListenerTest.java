package com.friendlyeshop.catalog.messaging.rabbit.listener;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockReleaseMessage;
import com.friendlyeshop.catalog.messaging.rabbit.publisher.StockReleaseDeadLetterPublisher;
import com.friendlyeshop.catalog.messaging.rabbit.reader.StockReleaseMessageReader;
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

@ExtendWith(MockitoExtension.class)
class StockReleaseListenerTest {

    private static final String RETRY_QUEUE = "stock.release.retry";

    @Mock
    private StockReleaseMessageReader reader;

    @Mock
    private StockReleaseService releaseService;

    @Mock
    private StockReleaseDeadLetterPublisher deadLetterPublisher;

    @Mock
    private Channel channel;

    private StockReleaseListener listener;

    @BeforeEach
    void setUp() {
        listener = new StockReleaseListener(reader, releaseService, deadLetterPublisher);
    }

    @Test
    void acknowledgesProcessedCommand() throws IOException {
        Message message = message();
        when(reader.read(message.getBody())).thenReturn(Optional.of(command()));

        listener.onStockRelease(message, channel);

        verify(releaseService).release(any());
        verify(channel).basicAck(9L, false);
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
}
