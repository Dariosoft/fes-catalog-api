package com.friendlyeshop.catalog.messaging.rabbit.reader;

import static org.assertj.core.api.Assertions.assertThat;

import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockAdjustmentMessage;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class StockAdjustmentMessageReaderTest {

    private final StockAdjustmentMessageReader reader =
            new StockAdjustmentMessageReader(JsonMapper.builder().build());

    private final UUID commandId = UUID.randomUUID();

    private final UUID orderId = UUID.randomUUID();

    private final UUID productId = UUID.randomUUID();

    @Test
    void detectsAdjustmentEventTypeOnly() {
        assertThat(reader.isAdjustment(adjustmentJson().getBytes(StandardCharsets.UTF_8))).isTrue();
        assertThat(reader.isAdjustment("""
                {"eventType":"stock.release","commandId":"%s","orderId":"%s","items":[]}
                """.formatted(commandId, orderId).getBytes(StandardCharsets.UTF_8))).isFalse();
        assertThat(reader.isAdjustment("""
                {"orderId":"%s","items":[{"productId":"%s","quantity":1}]}
                """.formatted(orderId, productId).getBytes(StandardCharsets.UTF_8))).isFalse();
        assertThat(reader.isAdjustment("not-json".getBytes(StandardCharsets.UTF_8))).isFalse();
    }

    @Test
    void readsMinimalContractAndIgnoresExtraFields() {
        String json = """
                {
                  "eventType": "stock.adjustment",
                  "commandId": "%s",
                  "orderId": "%s",
                  "occurredAt": "2026-12-31T12:00:00Z",
                  "extra": "ignored",
                  "items": [
                    {"productId": "%s", "delta": 2, "ignored": true},
                    {"productId": "%s", "delta": -1}
                  ]
                }
                """.formatted(commandId, orderId, productId, UUID.randomUUID());

        Optional<StockAdjustmentMessage> message = reader.read(json.getBytes(StandardCharsets.UTF_8));

        assertThat(message).isPresent();
        assertThat(message.get().commandId()).isEqualTo(commandId);
        assertThat(message.get().orderId()).isEqualTo(orderId);
        assertThat(message.get().occurredAt()).isEqualTo(Instant.parse("2026-12-31T12:00:00Z"));
        assertThat(message.get().items()).hasSize(2);
        assertThat(message.get().items().get(0).productId()).isEqualTo(productId);
        assertThat(message.get().items().get(0).delta()).isEqualTo(2);
        assertThat(message.get().items().get(1).delta()).isEqualTo(-1);
    }

    @Test
    void rejectsMissingOrDefaultInvalidIdentifiers() {
        assertThat(reader.read("""
                {"eventType":"stock.adjustment","orderId":"%s","items":[]}
                """.formatted(orderId).getBytes(StandardCharsets.UTF_8))).isEmpty();
        assertThat(reader.read("""
                {"eventType":"stock.adjustment","commandId":"%s","items":[]}
                """.formatted(commandId).getBytes(StandardCharsets.UTF_8))).isEmpty();
        assertThat(reader.read("""
                {"eventType":"stock.adjustment","commandId":"bad","orderId":"%s","items":[]}
                """.formatted(orderId).getBytes(StandardCharsets.UTF_8))).isEmpty();
        assertThat(reader.read("""
                {"eventType":"stock.adjustment","commandId":"%s","orderId":"bad","items":[]}
                """.formatted(commandId).getBytes(StandardCharsets.UTF_8))).isEmpty();
        assertThat(reader.read("not-json".getBytes(StandardCharsets.UTF_8))).isEmpty();
        assertThat(reader.read("[]".getBytes(StandardCharsets.UTF_8))).isEmpty();
    }

    @Test
    void toleratesMissingOccurredAtAndMalformedItems() {
        String json = """
                {
                  "eventType": "stock.adjustment",
                  "commandId": "%s",
                  "orderId": "%s",
                  "occurredAt": "not-an-instant",
                  "items": [
                    null,
                    "text",
                    {"productId": "bad", "delta": 2},
                    {"productId": "%s", "delta": "two"},
                    {"productId": "%s", "delta": 1.5},
                    {"productId": "%s", "delta": 999999999999999},
                    {"productId": "%s"}
                  ]
                }
                """.formatted(commandId, orderId, productId, productId, productId, productId);

        Optional<StockAdjustmentMessage> message = reader.read(json.getBytes(StandardCharsets.UTF_8));

        assertThat(message).isPresent();
        assertThat(message.get().occurredAt()).isNull();
        assertThat(message.get().items()).hasSize(7);
        assertThat(message.get().items().get(0).productId()).isNull();
        assertThat(message.get().items().get(0).delta()).isNull();
        assertThat(message.get().items().get(1).productId()).isNull();
        assertThat(message.get().items().get(2).productId()).isNull();
        assertThat(message.get().items().get(2).delta()).isEqualTo(2);
        assertThat(message.get().items().get(3).delta()).isNull();
        assertThat(message.get().items().get(4).delta()).isNull();
        assertThat(message.get().items().get(5).delta()).isNull();
        assertThat(message.get().items().get(6).delta()).isNull();
    }

    @Test
    void toleratesMissingItems() {
        String json = """
                {"eventType":"stock.adjustment","commandId":"%s","orderId":"%s"}
                """.formatted(commandId, orderId);

        Optional<StockAdjustmentMessage> message = reader.read(json.getBytes(StandardCharsets.UTF_8));

        assertThat(message).isPresent();
        assertThat(message.get().items()).isEmpty();
    }

    private String adjustmentJson() {
        return """
                {"eventType":"stock.adjustment","commandId":"%s","orderId":"%s","items":[]}
                """.formatted(commandId, orderId);
    }
}
