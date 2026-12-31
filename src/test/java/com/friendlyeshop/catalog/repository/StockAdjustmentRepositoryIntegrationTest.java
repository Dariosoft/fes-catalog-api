package com.friendlyeshop.catalog.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.friendlyeshop.catalog.model.StockAdjustment;
import com.friendlyeshop.catalog.model.StockAdjustmentItem;
import com.friendlyeshop.catalog.model.enums.AdjustmentStatus;
import com.friendlyeshop.catalog.model.enums.RejectionReason;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Testcontainers
class StockAdjustmentRepositoryIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @Autowired
    private StockAdjustmentRepository repository;

    @Autowired
    private EntityManager entityManager;

    @Test
    void persistsAndLoadsHeaderWithItemsWithoutLazyInitialization() {
        UUID commandId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID firstProduct = UUID.fromString("00000000-0000-4000-8000-000000000010");
        UUID secondProduct = UUID.fromString("00000000-0000-4000-8000-000000000020");
        Instant now = Instant.parse("2026-12-31T12:00:00Z");
        StockAdjustment adjustment = StockAdjustment.rejected(commandId, orderId,
                RejectionReason.OUT_OF_STOCK,
                List.of(StockAdjustmentItem.applied(commandId, secondProduct, -1),
                        StockAdjustmentItem.rejected(commandId, firstProduct, 2, RejectionReason.OUT_OF_STOCK)),
                now);

        repository.saveAndFlush(adjustment);
        entityManager.clear();

        StockAdjustment reloaded = repository.findDetailedByCommandId(commandId).orElseThrow();

        assertThat(reloaded.getOrderId()).isEqualTo(orderId);
        assertThat(reloaded.getStatus()).isEqualTo(AdjustmentStatus.REJECTED);
        assertThat(reloaded.getReason()).isEqualTo(RejectionReason.OUT_OF_STOCK);
        assertThat(reloaded.getProcessedAt()).isEqualTo(now);
        assertThat(reloaded.getItems()).extracting(StockAdjustmentItem::getProductId)
                .containsExactly(firstProduct, secondProduct);
        assertThat(reloaded.getItems()).extracting(StockAdjustmentItem::getOutcome)
                .containsExactly(AdjustmentStatus.REJECTED, AdjustmentStatus.APPLIED);
        assertThat(reloaded.isNew()).isFalse();
    }

    @Test
    void returnsEmptyForUnknownCommand() {
        assertThat(repository.findDetailedByCommandId(UUID.randomUUID())).isEmpty();
    }
}
