package com.friendlyeshop.catalog.messaging.rabbit.reader;

import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockAdjustmentItemMessage;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockAdjustmentMessage;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class StockAdjustmentMessageReader {

    static final String ADJUSTMENT_EVENT_TYPE = "stock.adjustment";

    private final JsonMapper jsonMapper;

    public StockAdjustmentMessageReader(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    public boolean isAdjustment(byte[] body) {
        Optional<JsonNode> parsed = parse(body);
        if (parsed.isEmpty()) {
            return false;
        }
        JsonNode eventType = parsed.get().get("eventType");
        return eventType != null && eventType.isTextual()
                && ADJUSTMENT_EVENT_TYPE.equals(eventType.textValue().strip());
    }

    public Optional<StockAdjustmentMessage> read(byte[] body) {
        Optional<JsonNode> parsed = parse(body);
        if (parsed.isEmpty()) {
            return Optional.empty();
        }
        JsonNode root = parsed.get();
        UUID commandId = readUuid(root.get("commandId"));
        UUID orderId = readUuid(root.get("orderId"));
        if (commandId == null || orderId == null) {
            return Optional.empty();
        }
        return Optional.of(new StockAdjustmentMessage(
                commandId,
                orderId,
                readInstant(root.get("occurredAt")),
                readItems(root.get("items"))));
    }

    private Optional<JsonNode> parse(byte[] body) {
        try {
            JsonNode root = jsonMapper.readTree(body);
            return root != null && root.isObject() ? Optional.of(root) : Optional.empty();
        } catch (JacksonException invalidJson) {
            return Optional.empty();
        }
    }

    private List<StockAdjustmentItemMessage> readItems(JsonNode itemsNode) {
        if (itemsNode == null || !itemsNode.isArray()) {
            return List.of();
        }
        List<StockAdjustmentItemMessage> items = new ArrayList<>();
        for (JsonNode itemNode : itemsNode) {
            items.add(readItem(itemNode));
        }
        return items;
    }

    private StockAdjustmentItemMessage readItem(JsonNode itemNode) {
        if (itemNode == null || !itemNode.isObject()) {
            return new StockAdjustmentItemMessage(null, null);
        }
        return new StockAdjustmentItemMessage(
                readUuid(itemNode.get("productId")), readDelta(itemNode.get("delta")));
    }

    private Integer readDelta(JsonNode deltaNode) {
        if (deltaNode == null || !deltaNode.isIntegralNumber() || !deltaNode.canConvertToInt()) {
            return null;
        }
        return deltaNode.intValue();
    }

    private Instant readInstant(JsonNode instantNode) {
        if (instantNode == null || !instantNode.isTextual()) {
            return null;
        }
        try {
            return Instant.parse(instantNode.textValue().strip());
        } catch (DateTimeParseException invalidInstant) {
            return null;
        }
    }

    private UUID readUuid(JsonNode uuidNode) {
        if (uuidNode == null || !uuidNode.isTextual()) {
            return null;
        }
        String value = uuidNode.textValue().strip();
        if (value.isEmpty()) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException invalidUuid) {
            return null;
        }
    }
}
