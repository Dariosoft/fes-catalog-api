package com.friendlyeshop.catalog.messaging.rabbit.listener;

import com.friendlyeshop.catalog.messaging.rabbit.RetryAttempts;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockAdjustmentMessage;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockReleaseMessage;
import com.friendlyeshop.catalog.messaging.rabbit.publisher.StockReleaseDeadLetterPublisher;
import com.friendlyeshop.catalog.messaging.rabbit.publisher.StockResultPublisher;
import com.friendlyeshop.catalog.messaging.rabbit.reader.StockAdjustmentMessageReader;
import com.friendlyeshop.catalog.messaging.rabbit.reader.StockReleaseMessageReader;
import com.friendlyeshop.catalog.model.StockAdjustment;
import com.friendlyeshop.catalog.service.StockAdjustmentService;
import com.friendlyeshop.catalog.service.StockReleaseService;
import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

@Component
public class StockReleaseListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(StockReleaseListener.class);

    private static final int MAX_ATTEMPTS = 5;

    private static final String RETRY_QUEUE = "stock.release.retry";

    private final StockReleaseMessageReader reader;

    private final StockAdjustmentMessageReader adjustmentReader;

    private final StockReleaseService releaseService;

    private final StockAdjustmentService adjustmentService;

    private final StockResultPublisher resultPublisher;

    private final StockReleaseDeadLetterPublisher deadLetterPublisher;

    public StockReleaseListener(
            StockReleaseMessageReader reader,
            StockAdjustmentMessageReader adjustmentReader,
            StockReleaseService releaseService,
            StockAdjustmentService adjustmentService,
            StockResultPublisher resultPublisher,
            StockReleaseDeadLetterPublisher deadLetterPublisher) {
        this.reader = reader;
        this.adjustmentReader = adjustmentReader;
        this.releaseService = releaseService;
        this.adjustmentService = adjustmentService;
        this.resultPublisher = resultPublisher;
        this.deadLetterPublisher = deadLetterPublisher;
    }

    @RabbitListener(queues = "stock.release")
    public void onStockRelease(Message message, Channel channel) throws IOException {
        if (adjustmentReader.isAdjustment(message.getBody())) {
            handleAdjustment(message, channel);
            return;
        }
        handleLegacyRelease(message, channel);
    }

    private void handleLegacyRelease(Message message, Channel channel) throws IOException {
        long deliveryTag = deliveryTag(message);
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

    private void handleAdjustment(Message message, Channel channel) throws IOException {
        long deliveryTag = deliveryTag(message);
        Optional<StockAdjustmentMessage> parsed = adjustmentReader.read(message.getBody());
        if (parsed.isEmpty()) {
            rejectOrDeadLetter(message, channel, deliveryTag);
            return;
        }
        StockAdjustmentMessage adjustmentMessage = parsed.get();
        try {
            StockAdjustment adjustment = adjustmentService.adjust(adjustmentMessage);
            resultPublisher.publishAdjustment(adjustment);
            channel.basicAck(deliveryTag, false);
        } catch (DataIntegrityViolationException conflict) {
            replayStoredAdjustment(adjustmentMessage.commandId(), message, channel, deliveryTag);
        } catch (RuntimeException failure) {
            rejectOrDeadLetter(message, channel, deliveryTag);
        }
    }

    private void replayStoredAdjustment(
            UUID commandId, Message message, Channel channel, long deliveryTag) throws IOException {
        Optional<StockAdjustment> stored = adjustmentService.find(commandId);
        if (stored.isEmpty()) {
            rejectOrDeadLetter(message, channel, deliveryTag);
            return;
        }
        try {
            resultPublisher.publishAdjustment(stored.get());
        } catch (RuntimeException failure) {
            rejectOrDeadLetter(message, channel, deliveryTag);
            return;
        }
        channel.basicAck(deliveryTag, false);
    }

    private long deliveryTag(Message message) {
        return message.getMessageProperties().getDeliveryTag();
    }

    private void rejectOrDeadLetter(Message message, Channel channel, long deliveryTag)
            throws IOException {
        if (RetryAttempts.of(message, RETRY_QUEUE) >= MAX_ATTEMPTS) {
            LOGGER.warn("Discarding stock.release message after {} attempts", MAX_ATTEMPTS);
            deadLetterPublisher.publish(message);
            channel.basicAck(deliveryTag, false);
        } else {
            channel.basicNack(deliveryTag, false, false);
        }
    }
}
