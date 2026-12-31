package com.friendlyeshop.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockAdjustmentItemMessage;
import com.friendlyeshop.catalog.messaging.rabbit.model.dto.StockAdjustmentMessage;
import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.model.StockAdjustment;
import com.friendlyeshop.catalog.model.StockAdjustmentItem;
import com.friendlyeshop.catalog.model.dto.in.ProductDetails;
import com.friendlyeshop.catalog.model.enums.AdjustmentStatus;
import com.friendlyeshop.catalog.model.enums.Currency;
import com.friendlyeshop.catalog.model.enums.RejectionReason;
import com.friendlyeshop.catalog.repository.ProductRepository;
import com.friendlyeshop.catalog.repository.StockAdjustmentRepository;
import com.friendlyeshop.catalog.repository.StockReservationRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Import(StockAdjustmentService.class)
@Testcontainers
class StockAdjustmentServiceIntegrationTest {

    private static final AtomicInteger PUBLIC_ID_SEQUENCE = new AtomicInteger();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @Autowired
    private StockAdjustmentService service;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private StockAdjustmentRepository adjustmentRepository;

    @Autowired
    private StockReservationRepository stockReservationRepository;

    @AfterEach
    void cleanUp() {
        adjustmentRepository.deleteAll();
        stockReservationRepository.deleteAll();
        productRepository.deleteAll();
    }

    @Test
    void persistsHeaderAndItemsAndUpdatesStock() {
        Product product = publishedProduct(5);
        UUID commandId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        StockAdjustment result = service.adjust(new StockAdjustmentMessage(commandId, orderId, Instant.now(),
                List.of(new StockAdjustmentItemMessage(product.getId(), 2))));

        assertThat(result.getStatus()).isEqualTo(AdjustmentStatus.APPLIED);
        assertThat(stockOf(product.getId())).isEqualTo(3);
        StockAdjustment reloaded = adjustmentRepository.findDetailedByCommandId(commandId).orElseThrow();
        assertThat(reloaded.getOrderId()).isEqualTo(orderId);
        assertThat(reloaded.getItems()).hasSize(1);
        assertThat(reloaded.getItems().get(0).getProductId()).isEqualTo(product.getId());
        assertThat(reloaded.getItems().get(0).getDelta()).isEqualTo(2);
        assertThat(stockReservationRepository.findAll()).isEmpty();
    }

    @Test
    void persistsPartialAdjustmentWithAppliedAndRejectedItems() {
        Product insufficient = publishedProduct(1);
        Product released = publishedProduct(5);
        UUID commandId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        StockAdjustment result = service.adjust(new StockAdjustmentMessage(commandId, orderId, Instant.now(),
                List.of(new StockAdjustmentItemMessage(insufficient.getId(), 2),
                        new StockAdjustmentItemMessage(released.getId(), -1))));

        assertThat(result.getStatus()).isEqualTo(AdjustmentStatus.REJECTED);
        assertThat(result.getReason()).isEqualTo(RejectionReason.OUT_OF_STOCK);
        assertThat(stockOf(insufficient.getId())).isEqualTo(1);
        assertThat(stockOf(released.getId())).isEqualTo(6);
        StockAdjustment reloaded = adjustmentRepository.findDetailedByCommandId(commandId).orElseThrow();
        assertThat(reloaded.getItems()).extracting(StockAdjustmentItem::getOutcome)
                .containsExactly(AdjustmentStatus.REJECTED, AdjustmentStatus.APPLIED);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentAdjustmentsCannotOversellTheSameProduct() throws Exception {
        Product product = publishedProduct(5);
        List<StockAdjustmentMessage> adjustments = List.of(
                message(UUID.randomUUID(), UUID.randomUUID(), product.getId(), 3),
                message(UUID.randomUUID(), UUID.randomUUID(), product.getId(), 3));

        List<Attempt> attempts = runConcurrently(adjustments);

        assertThat(stockOf(product.getId())).isEqualTo(2);
        List<StockAdjustment> stored = adjustmentRepository.findAll();
        assertThat(stored).hasSize(2);
        assertThat(stored).extracting(StockAdjustment::getStatus)
                .containsExactlyInAnyOrder(AdjustmentStatus.APPLIED, AdjustmentStatus.REJECTED);
        assertThat(stored).filteredOn(adjustment -> adjustment.getStatus() == AdjustmentStatus.REJECTED)
                .extracting(StockAdjustment::getReason)
                .containsExactly(RejectionReason.OUT_OF_STOCK);
        assertThat(attempts).hasSize(2);
        assertThat(attempts).noneMatch(Attempt::failed);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentDeliveriesOfTheSameCommandApplyStockOnlyOnce() throws Exception {
        Product product = publishedProduct(10);
        UUID commandId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        List<StockAdjustmentMessage> deliveries = List.of(
                message(commandId, orderId, product.getId(), 1),
                message(commandId, orderId, product.getId(), 1));

        List<Attempt> attempts = runConcurrently(deliveries);

        assertThat(stockOf(product.getId())).isEqualTo(9);
        assertThat(adjustmentRepository.findAll()).hasSize(1);
        assertThat(attempts).filteredOn(Attempt::failed).hasSizeLessThanOrEqualTo(1);
        assertThat(attempts).anyMatch(attempt -> !attempt.failed());
    }

    private List<Attempt> runConcurrently(List<StockAdjustmentMessage> messages) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(messages.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Attempt>> futures = new ArrayList<>();
            for (StockAdjustmentMessage message : messages) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return attempt(message);
                }));
            }
            start.countDown();
            List<Attempt> attempts = new ArrayList<>();
            for (Future<Attempt> future : futures) {
                attempts.add(future.get());
            }
            return attempts;
        } finally {
            executor.shutdownNow();
        }
    }

    private Attempt attempt(StockAdjustmentMessage message) {
        try {
            return new Attempt(service.adjust(message), null);
        } catch (RuntimeException failure) {
            return new Attempt(null, failure);
        }
    }

    private Product publishedProduct(int stock) {
        Product product = Product.openNew(UUID.randomUUID(),
                new ProductDetails("Producto", null, new BigDecimal("10.00"), Currency.ARS, stock),
                String.format("%012d", PUBLIC_ID_SEQUENCE.incrementAndGet()), "producto");
        product.publish();
        return productRepository.saveAndFlush(product);
    }

    private int stockOf(UUID productId) {
        return productRepository.findById(productId).orElseThrow().getStock();
    }

    private static StockAdjustmentMessage message(
            UUID commandId, UUID orderId, UUID productId, int delta) {
        return new StockAdjustmentMessage(commandId, orderId, Instant.now(),
                List.of(new StockAdjustmentItemMessage(productId, delta)));
    }

    private record Attempt(StockAdjustment adjustment, RuntimeException failure) {

        boolean failed() {
            return failure != null;
        }
    }
}
