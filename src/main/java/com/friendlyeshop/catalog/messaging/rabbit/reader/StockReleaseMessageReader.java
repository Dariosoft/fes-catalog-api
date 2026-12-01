package com.friendlyeshop.catalog.messaging.rabbit.reader;

import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockReleaseItem;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockReleaseMessage;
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
public class StockReleaseMessageReader {

    private final JsonMapper jsonMapper;

    public StockReleaseMessageReader(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    public Optional<StockReleaseMessage> read(byte[] body) {
        Optional<JsonNode> parsed = parse(body);
        if (parsed.isEmpty()) {
            return Optional.empty();
        }
        JsonNode root = parsed.get();
        UUID orderId = readUuid(root.get("orderId"));
        if (orderId == null) {
            return Optional.empty();
        }
        return Optional.of(new StockReleaseMessage(
                readUuid(root.get("commandId")),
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

    private List<StockReleaseItem> readItems(JsonNode itemsNode) {
        if (itemsNode == null || !itemsNode.isArray()) {
            return List.of();
        }
        List<StockReleaseItem> items = new ArrayList<>();
        for (JsonNode itemNode : itemsNode) {
            items.add(readItem(itemNode));
        }
        return items;
    }

    private StockReleaseItem readItem(JsonNode itemNode) {
        if (itemNode == null || !itemNode.isObject()) {
            return new StockReleaseItem(null, null);
        }
        return new StockReleaseItem(
                readUuid(itemNode.get("productId")), readQuantity(itemNode.get("quantity")));
    }

    private Integer readQuantity(JsonNode quantityNode) {
        if (quantityNode == null || !quantityNode.isIntegralNumber() || !quantityNode.canConvertToInt()) {
            return null;
        }
        return quantityNode.intValue();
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
