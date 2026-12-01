package com.friendlyeshop.catalog.messaging.rabbit.reader;

import static org.assertj.core.api.Assertions.assertThat;

import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockReleaseMessage;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class StockReleaseMessageReaderTest {

    private final StockReleaseMessageReader reader =
            new StockReleaseMessageReader(JsonMapper.builder().build());

    private final UUID orderId = UUID.randomUUID();

    private final UUID productId = UUID.randomUUID();

    @Test
    void readsOrderAndItems() {
        String json = "{\"orderId\":\"" + orderId + "\",\"items\":[{\"productId\":\""
                + productId + "\",\"quantity\":2}]}";

        Optional<StockReleaseMessage> message = reader.read(json.getBytes(StandardCharsets.UTF_8));

        assertThat(message).isPresent();
        assertThat(message.get().orderId()).isEqualTo(orderId);
        assertThat(message.get().items()).hasSize(1);
        assertThat(message.get().items().getFirst().quantity()).isEqualTo(2);
    }

    @Test
    void rejectsMissingOrderId() {
        assertThat(reader.read("{\"items\":[]}".getBytes(StandardCharsets.UTF_8))).isEmpty();
    }

    @Test
    void rejectsMalformedJson() {
        assertThat(reader.read("not-json".getBytes(StandardCharsets.UTF_8))).isEmpty();
    }

    @Test
    void toleratesInvalidItems() {
        String json = "{\"orderId\":\"" + orderId + "\",\"items\":[null,"
                + "{\"quantity\":\"two\"},{\"productId\":\"bad\",\"quantity\":2}]}";

        Optional<StockReleaseMessage> message = reader.read(json.getBytes(StandardCharsets.UTF_8));

        assertThat(message).isPresent();
        assertThat(message.get().items()).hasSize(3);
        assertThat(message.get().items().get(0).productId()).isNull();
    }
}
