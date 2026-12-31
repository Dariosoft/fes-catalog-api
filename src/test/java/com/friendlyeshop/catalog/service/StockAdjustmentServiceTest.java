package com.friendlyeshop.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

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
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class StockAdjustmentServiceTest {

    private static final UUID COMMAND_ID = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001");

    private static final UUID ORDER_ID = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000002");

    private static final UUID PRODUCT_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");

    private static final Instant NOW = Instant.parse("2026-12-31T12:00:00Z");

    @Mock
    private StockAdjustmentRepository adjustmentRepository;

    @Mock
    private ProductRepository productRepository;

    private StockAdjustmentService service;

    @BeforeEach
    void setUp() {
        service = new StockAdjustmentService(adjustmentRepository, productRepository);
    }

    @Test
    void returnsStoredAdjustmentWithoutTouchingStock() {
        StockAdjustment stored = StockAdjustment.applied(COMMAND_ID, ORDER_ID,
                List.of(StockAdjustmentItem.applied(COMMAND_ID, PRODUCT_ID, 2)), NOW);
        when(adjustmentRepository.findDetailedByCommandId(COMMAND_ID)).thenReturn(Optional.of(stored));

        StockAdjustment result = service.adjust(message(new StockAdjustmentItemMessage(PRODUCT_ID, 2)));

        assertThat(result).isSameAs(stored);
        verifyNoInteractions(productRepository);
        verify(adjustmentRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectsNullItemsAsInvalidOrder() {
        StockAdjustment result = service.adjust(messageWithItems(null));

        assertRejected(result, RejectionReason.INVALID_ORDER);
        verifyNoInteractions(productRepository);
    }

    @Test
    void rejectsEmptyItemsAsInvalidOrder() {
        StockAdjustment result = service.adjust(messageWithItems(List.of()));

        assertRejected(result, RejectionReason.INVALID_ORDER);
        verifyNoInteractions(productRepository);
    }

    @Test
    void rejectsItemWithNullProductIdAsInvalidOrder() {
        StockAdjustment result = service.adjust(message(new StockAdjustmentItemMessage(null, 2)));

        assertRejected(result, RejectionReason.INVALID_ORDER);
        verifyNoInteractions(productRepository);
    }

    @Test
    void rejectsNullDeltaAsInvalidQuantity() {
        StockAdjustment result = service.adjust(message(new StockAdjustmentItemMessage(PRODUCT_ID, null)));

        assertRejected(result, RejectionReason.INVALID_QUANTITY);
        verifyNoInteractions(productRepository);
    }

    @Test
    void rejectsZeroDeltaAsInvalidQuantity() {
        StockAdjustment result = service.adjust(message(new StockAdjustmentItemMessage(PRODUCT_ID, 0)));

        assertRejected(result, RejectionReason.INVALID_QUANTITY);
        verifyNoInteractions(productRepository);
    }

    @Test
    void rejectsAggregatedPositiveOverflowAsInvalidQuantity() {
        StockAdjustment result = service.adjust(message(
                new StockAdjustmentItemMessage(PRODUCT_ID, Integer.MAX_VALUE),
                new StockAdjustmentItemMessage(PRODUCT_ID, 2)));

        assertRejected(result, RejectionReason.INVALID_QUANTITY);
        verifyNoInteractions(productRepository);
    }

    @Test
    void rejectsAggregatedNegativeOverflowAsInvalidQuantity() {
        StockAdjustment result = service.adjust(message(
                new StockAdjustmentItemMessage(PRODUCT_ID, -Integer.MAX_VALUE),
                new StockAdjustmentItemMessage(PRODUCT_ID, -2)));

        assertRejected(result, RejectionReason.INVALID_QUANTITY);
        verifyNoInteractions(productRepository);
    }

    @Test
    void rejectsIntegerMinValueAsInvalidQuantity() {
        StockAdjustment result = service.adjust(message(
                new StockAdjustmentItemMessage(PRODUCT_ID, Integer.MIN_VALUE)));

        assertRejected(result, RejectionReason.INVALID_QUANTITY);
        verifyNoInteractions(productRepository);
    }

    @Test
    void sumsRepeatedDeltasBeforeApplyingStock() {
        Product product = product(10);
        when(productRepository.findByIdForUpdate(PRODUCT_ID)).thenReturn(Optional.of(product));

        StockAdjustment result = service.adjust(message(
                new StockAdjustmentItemMessage(PRODUCT_ID, 2),
                new StockAdjustmentItemMessage(PRODUCT_ID, 3)));

        assertThat(result.getStatus()).isEqualTo(AdjustmentStatus.APPLIED);
        assertThat(result.getReason()).isNull();
        assertThat(result.getItems()).hasSize(1);
        assertThat(result.getItems().get(0).getDelta()).isEqualTo(5);
        assertThat(result.getItems().get(0).getOutcome()).isEqualTo(AdjustmentStatus.APPLIED);
        assertThat(product.getStock()).isEqualTo(5);
        verify(productRepository, times(1)).findByIdForUpdate(PRODUCT_ID);
        verify(adjustmentRepository).saveAndFlush(result);
    }

    @Test
    void treatsNetZeroAsAppliedWithoutChangingStock() {
        Product product = product(10);
        when(productRepository.findByIdForUpdate(PRODUCT_ID)).thenReturn(Optional.of(product));

        StockAdjustment result = service.adjust(message(
                new StockAdjustmentItemMessage(PRODUCT_ID, 2),
                new StockAdjustmentItemMessage(PRODUCT_ID, -2)));

        assertThat(result.getStatus()).isEqualTo(AdjustmentStatus.APPLIED);
        assertThat(result.getItems()).extracting(StockAdjustmentItem::getDelta).containsExactly(0);
        assertThat(result.getItems()).extracting(StockAdjustmentItem::getOutcome)
                .containsExactly(AdjustmentStatus.APPLIED);
        assertThat(product.getStock()).isEqualTo(10);
        verify(adjustmentRepository).saveAndFlush(result);
    }

    @Test
    void delegatesFindToTheRepository() {
        StockAdjustment stored = StockAdjustment.applied(COMMAND_ID, ORDER_ID,
                List.of(StockAdjustmentItem.applied(COMMAND_ID, PRODUCT_ID, 1)), NOW);
        when(adjustmentRepository.findDetailedByCommandId(COMMAND_ID)).thenReturn(Optional.of(stored));
        when(adjustmentRepository.findDetailedByCommandId(ORDER_ID)).thenReturn(Optional.empty());

        assertThat(service.find(COMMAND_ID)).contains(stored);
        assertThat(service.find(ORDER_ID)).isEmpty();
    }

    @Test
    void locksProductsInAscendingOrderAndReleasesBeforeIncreasing() {
        UUID releaseProductId = UUID.fromString("00000000-0000-4000-8000-000000000010");
        UUID increaseProductId = UUID.fromString("00000000-0000-4000-8000-000000000020");
        Product releaseProduct = mock(Product.class);
        Product increaseProduct = mock(Product.class);
        when(productRepository.findByIdForUpdate(releaseProductId)).thenReturn(Optional.of(releaseProduct));
        when(productRepository.findByIdForUpdate(increaseProductId)).thenReturn(Optional.of(increaseProduct));
        when(increaseProduct.isReservable()).thenReturn(true);
        when(increaseProduct.canCover(1)).thenReturn(true);

        StockAdjustment result = service.adjust(message(
                new StockAdjustmentItemMessage(increaseProductId, 1),
                new StockAdjustmentItemMessage(releaseProductId, -2)));

        assertThat(result.getStatus()).isEqualTo(AdjustmentStatus.APPLIED);
        assertThat(result.getItems()).extracting(StockAdjustmentItem::getProductId)
                .containsExactly(releaseProductId, increaseProductId);
        InOrder locks = inOrder(productRepository);
        locks.verify(productRepository).findByIdForUpdate(releaseProductId);
        locks.verify(productRepository).findByIdForUpdate(increaseProductId);
        InOrder products = inOrder(releaseProduct, increaseProduct);
        products.verify(releaseProduct).release(2);
        products.verify(increaseProduct).canCover(1);
        products.verify(increaseProduct).reserve(1);
    }

    @Test
    void appliesReleasesAndRejectsOnlyOutOfStockIncrease() {
        UUID outOfStockId = UUID.fromString("00000000-0000-4000-8000-000000000010");
        UUID releasedId = UUID.fromString("00000000-0000-4000-8000-000000000020");
        Product outOfStock = product(1);
        Product released = product(5);
        when(productRepository.findByIdForUpdate(outOfStockId)).thenReturn(Optional.of(outOfStock));
        when(productRepository.findByIdForUpdate(releasedId)).thenReturn(Optional.of(released));

        StockAdjustment result = service.adjust(message(
                new StockAdjustmentItemMessage(outOfStockId, 2),
                new StockAdjustmentItemMessage(releasedId, -1)));

        assertThat(result.getStatus()).isEqualTo(AdjustmentStatus.REJECTED);
        assertThat(result.getReason()).isEqualTo(RejectionReason.OUT_OF_STOCK);
        assertThat(result.getItems()).extracting(StockAdjustmentItem::getProductId)
                .containsExactly(outOfStockId, releasedId);
        assertThat(result.getItems().get(0).getOutcome()).isEqualTo(AdjustmentStatus.REJECTED);
        assertThat(result.getItems().get(0).getReason()).isEqualTo(RejectionReason.OUT_OF_STOCK);
        assertThat(result.getItems().get(1).getOutcome()).isEqualTo(AdjustmentStatus.APPLIED);
        assertThat(outOfStock.getStock()).isEqualTo(1);
        assertThat(released.getStock()).isEqualTo(6);
        verify(adjustmentRepository).saveAndFlush(result);
    }

    @Test
    void rejectsMissingProductIncreaseAndStillAppliesOtherDeltas() {
        UUID missingPositive = UUID.fromString("00000000-0000-4000-8000-000000000010");
        UUID missingNegative = UUID.fromString("00000000-0000-4000-8000-000000000020");
        UUID releasedId = UUID.fromString("00000000-0000-4000-8000-000000000030");
        Product released = product(5);
        when(productRepository.findByIdForUpdate(missingPositive)).thenReturn(Optional.empty());
        when(productRepository.findByIdForUpdate(missingNegative)).thenReturn(Optional.empty());
        when(productRepository.findByIdForUpdate(releasedId)).thenReturn(Optional.of(released));

        StockAdjustment result = service.adjust(message(
                new StockAdjustmentItemMessage(missingPositive, 2),
                new StockAdjustmentItemMessage(missingNegative, -1),
                new StockAdjustmentItemMessage(releasedId, -2)));

        assertThat(result.getStatus()).isEqualTo(AdjustmentStatus.REJECTED);
        assertThat(result.getReason()).isEqualTo(RejectionReason.PRODUCT_NOT_FOUND);
        assertThat(result.getItems()).extracting(StockAdjustmentItem::getOutcome)
                .containsExactly(AdjustmentStatus.REJECTED, AdjustmentStatus.REJECTED, AdjustmentStatus.APPLIED);
        assertThat(result.getItems()).extracting(StockAdjustmentItem::getReason)
                .containsExactly(RejectionReason.PRODUCT_NOT_FOUND, RejectionReason.PRODUCT_NOT_FOUND, null);
        assertThat(released.getStock()).isEqualTo(7);
    }

    @Test
    void rejectsUnavailableProductIncreaseForDraftAndDeletedProducts() {
        UUID draftId = UUID.fromString("00000000-0000-4000-8000-000000000010");
        UUID deletedId = UUID.fromString("00000000-0000-4000-8000-000000000020");
        UUID releasedId = UUID.fromString("00000000-0000-4000-8000-000000000030");
        Product draft = draftProduct(5);
        Product deleted = product(5);
        deleted.deleteLogically(NOW);
        Product released = product(5);
        when(productRepository.findByIdForUpdate(draftId)).thenReturn(Optional.of(draft));
        when(productRepository.findByIdForUpdate(deletedId)).thenReturn(Optional.of(deleted));
        when(productRepository.findByIdForUpdate(releasedId)).thenReturn(Optional.of(released));

        StockAdjustment result = service.adjust(message(
                new StockAdjustmentItemMessage(draftId, 1),
                new StockAdjustmentItemMessage(deletedId, 1),
                new StockAdjustmentItemMessage(releasedId, -1)));

        assertThat(result.getStatus()).isEqualTo(AdjustmentStatus.REJECTED);
        assertThat(result.getReason()).isEqualTo(RejectionReason.PRODUCT_NOT_AVAILABLE);
        assertThat(result.getItems().get(0).getReason()).isEqualTo(RejectionReason.PRODUCT_NOT_AVAILABLE);
        assertThat(result.getItems().get(1).getReason()).isEqualTo(RejectionReason.PRODUCT_NOT_AVAILABLE);
        assertThat(result.getItems().get(2).getOutcome()).isEqualTo(AdjustmentStatus.APPLIED);
        assertThat(draft.getStock()).isEqualTo(5);
        assertThat(deleted.getStock()).isEqualTo(5);
        assertThat(released.getStock()).isEqualTo(6);
    }

    @Test
    void releasesStockOfDraftOrDeletedProducts() {
        Product deleted = product(5);
        deleted.deleteLogically(NOW);
        when(productRepository.findByIdForUpdate(deleted.getId())).thenReturn(Optional.of(deleted));

        StockAdjustment result = service.adjust(message(
                new StockAdjustmentItemMessage(deleted.getId(), -2)));

        assertThat(result.getStatus()).isEqualTo(AdjustmentStatus.APPLIED);
        assertThat(deleted.getStock()).isEqualTo(7);
    }

    @Test
    void treatsNullStockAsUnlimitedForPositiveAndNegativeDeltas() {
        UUID positiveId = UUID.fromString("00000000-0000-4000-8000-000000000010");
        UUID negativeId = UUID.fromString("00000000-0000-4000-8000-000000000020");
        Product positive = product(null);
        Product negative = product(null);
        when(productRepository.findByIdForUpdate(positiveId)).thenReturn(Optional.of(positive));
        when(productRepository.findByIdForUpdate(negativeId)).thenReturn(Optional.of(negative));

        StockAdjustment result = service.adjust(message(
                new StockAdjustmentItemMessage(positiveId, 5),
                new StockAdjustmentItemMessage(negativeId, -3)));

        assertThat(result.getStatus()).isEqualTo(AdjustmentStatus.APPLIED);
        assertThat(result.getItems()).extracting(StockAdjustmentItem::getOutcome)
                .containsExactly(AdjustmentStatus.APPLIED, AdjustmentStatus.APPLIED);
        assertThat(positive.getStock()).isNull();
        assertThat(negative.getStock()).isNull();
    }

    @Test
    void selectsGlobalReasonByPrecedenceAndOrdersItemsByProduct() {
        UUID outOfStockId = UUID.fromString("00000000-0000-4000-8000-000000000010");
        UUID unavailableId = UUID.fromString("00000000-0000-4000-8000-000000000020");
        UUID missingId = UUID.fromString("00000000-0000-4000-8000-000000000030");
        UUID appliedId = UUID.fromString("00000000-0000-4000-8000-000000000040");
        Product outOfStock = product(0);
        Product unavailable = draftProduct(5);
        Product applied = product(5);
        when(productRepository.findByIdForUpdate(outOfStockId)).thenReturn(Optional.of(outOfStock));
        when(productRepository.findByIdForUpdate(unavailableId)).thenReturn(Optional.of(unavailable));
        when(productRepository.findByIdForUpdate(missingId)).thenReturn(Optional.empty());
        when(productRepository.findByIdForUpdate(appliedId)).thenReturn(Optional.of(applied));

        StockAdjustment result = service.adjust(message(
                new StockAdjustmentItemMessage(appliedId, -2),
                new StockAdjustmentItemMessage(missingId, 1),
                new StockAdjustmentItemMessage(unavailableId, 1),
                new StockAdjustmentItemMessage(outOfStockId, 1)));

        assertThat(result.getStatus()).isEqualTo(AdjustmentStatus.REJECTED);
        assertThat(result.getReason()).isEqualTo(RejectionReason.PRODUCT_NOT_FOUND);
        assertThat(result.getItems()).extracting(StockAdjustmentItem::getProductId)
                .containsExactly(outOfStockId, unavailableId, missingId, appliedId);
        assertThat(result.getItems()).extracting(StockAdjustmentItem::getOutcome)
                .containsExactly(AdjustmentStatus.REJECTED, AdjustmentStatus.REJECTED,
                        AdjustmentStatus.REJECTED, AdjustmentStatus.APPLIED);
        assertThat(result.getItems()).extracting(StockAdjustmentItem::getReason)
                .containsExactly(RejectionReason.OUT_OF_STOCK, RejectionReason.PRODUCT_NOT_AVAILABLE,
                        RejectionReason.PRODUCT_NOT_FOUND, null);
        assertThat(applied.getStock()).isEqualTo(7);
    }

    @Test
    void prefersProductNotAvailableOverOutOfStockAsGlobalReason() {
        UUID outOfStockId = UUID.fromString("00000000-0000-4000-8000-000000000010");
        UUID unavailableId = UUID.fromString("00000000-0000-4000-8000-000000000020");
        Product outOfStock = product(0);
        Product unavailable = draftProduct(5);
        when(productRepository.findByIdForUpdate(outOfStockId)).thenReturn(Optional.of(outOfStock));
        when(productRepository.findByIdForUpdate(unavailableId)).thenReturn(Optional.of(unavailable));

        StockAdjustment result = service.adjust(message(
                new StockAdjustmentItemMessage(outOfStockId, 1),
                new StockAdjustmentItemMessage(unavailableId, 1)));

        assertThat(result.getReason()).isEqualTo(RejectionReason.PRODUCT_NOT_AVAILABLE);
    }

    @Test
    void doesNotDependOnStockReservations() {
        assertThat(Arrays.stream(StockAdjustmentService.class.getDeclaredFields())
                .map(field -> field.getType().getName()))
                .doesNotContain(StockReservationRepository.class.getName(),
                        StockReleaseService.class.getName());
    }

    private void assertRejected(StockAdjustment result, RejectionReason expectedReason) {
        assertThat(result.getStatus()).isEqualTo(AdjustmentStatus.REJECTED);
        assertThat(result.getReason()).isEqualTo(expectedReason);
        assertThat(result.getItems()).isEmpty();
        ArgumentCaptor<StockAdjustment> captor = ArgumentCaptor.forClass(StockAdjustment.class);
        verify(adjustmentRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getReason()).isEqualTo(expectedReason);
    }

    private StockAdjustmentMessage message(StockAdjustmentItemMessage... items) {
        return messageWithItems(List.of(items));
    }

    private StockAdjustmentMessage messageWithItems(List<StockAdjustmentItemMessage> items) {
        return new StockAdjustmentMessage(COMMAND_ID, ORDER_ID, NOW, items);
    }

    private Product product(Integer stock) {
        Product product = Product.openNew(UUID.randomUUID(),
                new ProductDetails("Producto", null, new BigDecimal("10.00"), Currency.ARS, stock),
                "7dK2mQ9xPz1A", "producto");
        product.publish();
        return product;
    }

    private Product draftProduct(Integer stock) {
        return Product.openNew(UUID.randomUUID(),
                new ProductDetails("Borrador", null, new BigDecimal("10.00"), Currency.ARS, stock),
                "8eL3nR0yQa2B", "borrador");
    }
}
