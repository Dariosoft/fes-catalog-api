package com.friendlyeshop.catalog.messaging.rabbit.listener;

import com.friendlyeshop.catalog.messaging.rabbit.RetryAttempts;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockReleaseMessage;
import com.friendlyeshop.catalog.messaging.rabbit.publisher.StockReleaseDeadLetterPublisher;
import com.friendlyeshop.catalog.messaging.rabbit.reader.StockReleaseMessageReader;
import com.friendlyeshop.catalog.service.StockReleaseService;
import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.util.Optional;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
public class StockReleaseListener {

    private static final int MAX_ATTEMPTS = 5;

    private static final String RETRY_QUEUE = "stock.release.retry";

    private final StockReleaseMessageReader reader;

    private final StockReleaseService releaseService;

    private final StockReleaseDeadLetterPublisher deadLetterPublisher;

    public StockReleaseListener(
            StockReleaseMessageReader reader,
            StockReleaseService releaseService,
            StockReleaseDeadLetterPublisher deadLetterPublisher) {
        this.reader = reader;
        this.releaseService = releaseService;
        this.deadLetterPublisher = deadLetterPublisher;
    }

    @RabbitListener(queues = "stock.release")
    public void onStockRelease(Message message, Channel channel) throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        Optional<StockReleaseMessage> parsed = reader.read(message.getBody());
        if (parsed.isEmpty()) {
            rejectOrDeadLetter(message, channel, deliveryTag);
            return;
        }
        try {
            releaseService.release(parsed.get());
            channel.basicAck(deliveryTag, false);
        } catch (RuntimeException exception) {
            rejectOrDeadLetter(message, channel, deliveryTag);
        }
    }

    private void rejectOrDeadLetter(Message message, Channel channel, long deliveryTag)
            throws IOException {
        if (RetryAttempts.of(message, RETRY_QUEUE) >= MAX_ATTEMPTS) {
            deadLetterPublisher.publish(message);
            channel.basicAck(deliveryTag, false);
        } else {
            channel.basicNack(deliveryTag, false, false);
        }
    }
}
