package com.friendlyeshop.catalog.messaging.rabbit;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

class RetryAttemptsReleaseTest {

    @Test
    void countsDeathsFromTheGivenRetryQueue() {
        MessageProperties properties = new MessageProperties();
        properties.setHeader("x-death", List.of(
                Map.of("queue", "stock.release.retry", "count", 2L)));
        Message message = new Message("{}".getBytes(StandardCharsets.UTF_8), properties);

        assertThat(RetryAttempts.of(message, "stock.release.retry")).isEqualTo(3);
        assertThat(RetryAttempts.of(message)).isEqualTo(1);
    }
}
