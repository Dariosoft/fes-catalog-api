package com.friendlyeshop.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.friendlyeshop.catalog.config.CatalogProperties;
import com.friendlyeshop.catalog.exception.InvalidProductException;
import com.friendlyeshop.catalog.exception.ProductNotFoundException;
import com.friendlyeshop.catalog.mapper.ProductResponseMapper;
import com.friendlyeshop.catalog.model.Category;
import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.model.ProductImage;
import com.friendlyeshop.catalog.model.dto.request.PublicationRequest;
import com.friendlyeshop.catalog.model.dto.out.PublicationDetailResponse;
import com.friendlyeshop.catalog.model.dto.out.PublicationPageResponse;
import com.friendlyeshop.catalog.model.dto.out.PublicationResponse;
import com.friendlyeshop.catalog.model.dto.request.PublishCatalogRequest;
import com.friendlyeshop.catalog.model.dto.out.PublishCatalogResponse;
import com.friendlyeshop.catalog.model.dto.out.ProductResponse;
import com.friendlyeshop.catalog.model.dto.in.ProductDetails;
import com.friendlyeshop.catalog.model.enums.Currency;
import com.friendlyeshop.catalog.model.enums.ProductStage;
import com.friendlyeshop.catalog.repository.CategoryRepository;
import com.friendlyeshop.catalog.repository.ProductImageRepository;
import com.friendlyeshop.catalog.repository.ProductRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Sort.Order;

@ExtendWith(MockitoExtension.class)
class PublicationServiceTest {

    @Mock
    private ProductRepository productRepository;

    @Mock
    private ProductImageRepository productImageRepository;

    @Mock
    private CategoryRepository categoryRepository;

    private static final AtomicInteger PUBLIC_ID_SEQUENCE = new AtomicInteger();

    private static final ProductSlugGenerator SLUG_GENERATOR = new ProductSlugGenerator();

    private PublicationService service;

    @BeforeEach
    void setUp() {
        ProductIdentityFactory identityFactory =
                new ProductIdentityFactory(new ProductPublicIdGenerator(productRepository), SLUG_GENERATOR);
        service = new PublicationService(productRepository, productImageRepository, categoryRepository,
                new ProductResponseMapper(new CatalogProperties("https://api.fes.test")),
                new ProductLookup(productRepository), new PublicationReferenceParser(), identityFactory,
                new ProductRegistrar(productRepository));
    }

    @Test
    void appliesDefaultPageAndSizeWhenParametersAreMissing() {
        when(productRepository.findPublished(any(), anyInt(), any(Pageable.class))).thenReturn(Page.empty());

        PublicationPageResponse response = service.list(null, null, null, null);

        assertThat(response.page()).isEqualTo(1);
        assertThat(response.size()).isEqualTo(24);
        Pageable requested = capturedPageable();
        assertThat(requested.getPageNumber()).isZero();
        assertThat(requested.getPageSize()).isEqualTo(24);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "abc", "0", "-3", "3.5"})
    void fallsBackToDefaultPageForInvalidValues(String rawPage) {
        when(productRepository.findPublished(any(), anyInt(), any(Pageable.class))).thenReturn(Page.empty());

        PublicationPageResponse response = service.list(null, rawPage, "10", null);

        assertThat(response.page()).isEqualTo(1);
        assertThat(response.size()).isEqualTo(10);
        assertThat(capturedPageable().getPageNumber()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "abc", "0", "-3"})
    void fallsBackToDefaultSizeForInvalidValues(String rawSize) {
        when(productRepository.findPublished(any(), anyInt(), any(Pageable.class))).thenReturn(Page.empty());

        PublicationPageResponse response = service.list(null, null, rawSize, null);

        assertThat(response.size()).isEqualTo(24);
        assertThat(capturedPageable().getPageSize()).isEqualTo(24);
    }

    @Test
    void keepsValidPageAndSize() {
        when(productRepository.findPublished(any(), anyInt(), any(Pageable.class))).thenReturn(Page.empty());

        PublicationPageResponse response = service.list(null, "3", "50", null);

        assertThat(response.page()).isEqualTo(3);
        assertThat(response.size()).isEqualTo(50);
        Pageable requested = capturedPageable();
        assertThat(requested.getPageNumber()).isEqualTo(2);
        assertThat(requested.getPageSize()).isEqualTo(50);
    }

    @Test
    void requestsFirstPageWithStableOrderAndReturnsTotals() {
        Product newest = publishedProduct("Recien publicado");
        Product older = publishedProduct("Mas antiguo");
        PageRequest firstPage = PageRequest.of(0, 24);
        when(productRepository.findPublished(eq(ProductStage.PUBLISHED), eq(0), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(newest, older), firstPage, 30));
        when(productImageRepository.findByProductIdIn(List.of(newest.getId(), older.getId()))).thenReturn(List.of());

        PublicationPageResponse response = service.list(null, null, null, null);

        Pageable pageable = capturedPageable();
        assertThat(pageable.getPageNumber()).isZero();
        assertThat(pageable.getPageSize()).isEqualTo(24);
        assertThat(pageable.getSort()).isEqualTo(Sort.by(Order.desc("createdAt"), Order.asc("id")));
        assertThat(response.items()).extracting(PublicationResponse::name)
                .containsExactly("Recien publicado", "Mas antiguo");
        assertThat(response.items()).extracting(PublicationResponse::slug)
                .containsExactly("recien-publicado", "mas-antiguo");
        assertThat(response.items()).extracting(PublicationResponse::publicId)
                .containsExactly(newest.getPublicId(), older.getPublicId());
        assertThat(response.totalItems()).isEqualTo(30);
        assertThat(response.totalPages()).isEqualTo(2);
        assertThat(response.page()).isEqualTo(1);
    }

    @Test
    void doesNotInvokeAnyWriteOperation() {
        when(productRepository.findPublished(any(), anyInt(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 24), 0));

        service.list(null, null, null, null);

        verify(productRepository, never()).save(any(Product.class));
        verify(productRepository, never()).saveAndFlush(any(Product.class));
        verify(productRepository, never()).saveAll(any());
        verify(productRepository, never()).delete(any(Product.class));
        verify(productRepository, never()).deleteById(any(UUID.class));
        verify(productRepository, never()).deleteAll();
    }

    @Test
    void clampsRequestedPageToTheLastAvailablePage() {
        List<Product> lastPageProducts = List.of(publishedProduct("Uno"), publishedProduct("Dos"),
                publishedProduct("Tres"), publishedProduct("Cuatro"), publishedProduct("Cinco"),
                publishedProduct("Seis"));
        when(productRepository.findPublished(eq(ProductStage.PUBLISHED), eq(0), any(Pageable.class)))
                .thenAnswer(invocation -> {
                    Pageable requested = invocation.getArgument(2);
                    return requested.getPageNumber() == 4
                            ? new PageImpl<Product>(List.of(), requested, 30)
                            : new PageImpl<>(lastPageProducts, requested, 30);
                });
        when(productImageRepository.findByProductIdIn(lastPageProducts.stream().map(Product::getId).toList()))
                .thenReturn(List.of());

        PublicationPageResponse response = service.list(null, "5", "24", null);

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(productRepository, times(2)).findPublished(eq(ProductStage.PUBLISHED), eq(0), captor.capture());
        assertThat(captor.getAllValues()).extracting(Pageable::getPageNumber).containsExactly(4, 1);
        assertThat(response.page()).isEqualTo(2);
        assertThat(response.totalPages()).isEqualTo(2);
        assertThat(response.totalItems()).isEqualTo(30);
        assertThat(response.items()).extracting(PublicationResponse::name).containsExactly("Uno", "Dos", "Tres",
                "Cuatro", "Cinco", "Seis");
    }

    @Test
    void returnsEmptyPageWithZeroTotals() {
        when(productRepository.findPublished(eq(ProductStage.PUBLISHED), eq(0), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(6, 10), 0));

        PublicationPageResponse response = service.list(" ", "7", "10", null);

        assertThat(response.items()).isEmpty();
        assertThat(response.totalItems()).isZero();
        assertThat(response.totalPages()).isZero();
        assertThat(response.page()).isEqualTo(7);
        assertThat(response.size()).isEqualTo(10);
        verifyNoInteractions(productImageRepository);
    }

    @Test
    void ignoresBlankNameAndUsesTheUnfilteredQuery() {
        when(productRepository.findPublished(eq(ProductStage.PUBLISHED), eq(0), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 24), 0));

        service.list("   ", null, null, null);

        verify(productRepository).findPublished(eq(ProductStage.PUBLISHED), eq(0), any(Pageable.class));
        verify(productRepository, never()).findPublishedByName(any(), anyInt(), any(), any());
    }

    @Test
    void sendsTheTrimmedNameToTheFilteredQuery() {
        when(productRepository.findPublishedByName(eq(ProductStage.PUBLISHED), eq(0), eq("Café"),
                any(Pageable.class))).thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 24), 0));

        service.list("  Café  ", null, null, null);

        verify(productRepository).findPublishedByName(eq(ProductStage.PUBLISHED), eq(0), eq("Café"),
                any(Pageable.class));
        verify(productRepository, never()).findPublished(any(), anyInt(), any(Pageable.class));
    }

    @Test
    void ignoresBlankSellerAccountIdAndUsesTheUnfilteredQuery() {
        when(productRepository.findPublished(eq(ProductStage.PUBLISHED), eq(0), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 24), 0));

        service.list(null, null, null, "   ");

        verify(productRepository).findPublished(eq(ProductStage.PUBLISHED), eq(0), any(Pageable.class));
        verify(productRepository, never()).findPublishedBySeller(any(), anyInt(), any(), any());
        verify(productRepository, never()).findPublishedBySellerAndName(any(), anyInt(), any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"101", "150"})
    void clipsSizeAboveTheMaximum(String rawSize) {
        when(productRepository.findPublished(any(), anyInt(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 100), 0));

        PublicationPageResponse response = service.list(null, null, rawSize, null);

        assertThat(response.size()).isEqualTo(100);
        assertThat(capturedPageable().getPageSize()).isEqualTo(100);
    }

    @Test
    void roundsTotalPagesUpFromTotalItems() {
        Product product = publishedProduct("Unico en la primera pagina");
        when(productRepository.findPublished(eq(ProductStage.PUBLISHED), eq(0), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(product), PageRequest.of(0, 24), 25));
        when(productImageRepository.findByProductIdIn(List.of(product.getId()))).thenReturn(List.of());

        PublicationPageResponse response = service.list(null, null, null, null);

        assertThat(response.totalItems()).isEqualTo(25);
        assertThat(response.totalPages()).isEqualTo(2);
        assertThat(response.page()).isEqualTo(1);
    }

    @Test
    void groupsImagesByProductAndBuildsPublicUrls() {
        Product withImage = publishedProduct("Con imagen");
        Product withoutImage = publishedProduct("Sin imagen");
        UUID imageId = UUID.randomUUID();
        ProductImage image = ProductImage.of(imageId, withImage.getId(), "products/a/b", "image/png");
        when(productRepository.findPublished(eq(ProductStage.PUBLISHED), eq(0), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(withImage, withoutImage), PageRequest.of(0, 24), 2));
        when(productImageRepository.findByProductIdIn(List.of(withImage.getId(), withoutImage.getId())))
                .thenReturn(List.of(image));

        PublicationPageResponse response = service.list(null, null, null, null);

        assertThat(response.items().get(0).images()).singleElement().satisfies(publicImage -> {
            assertThat(publicImage.id()).isEqualTo(imageId);
            assertThat(publicImage.url()).isEqualTo("https://api.fes.test/catalog/images/" + imageId);
        });
        assertThat(response.items().get(1).images()).isEmpty();
    }

    @Test
    void usesTheSellerQueryWhenOnlySellerIsGiven() {
        UUID seller = UUID.randomUUID();
        Product product = publishedProduct("Del vendedor");
        when(productRepository.findPublishedBySeller(eq(ProductStage.PUBLISHED), eq(0), eq(seller),
                any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(product), PageRequest.of(0, 24), 1));
        when(productImageRepository.findByProductIdIn(List.of(product.getId()))).thenReturn(List.of());

        PublicationPageResponse response = service.list(null, null, null, seller.toString());

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(productRepository).findPublishedBySeller(eq(ProductStage.PUBLISHED), eq(0), eq(seller),
                captor.capture());
        assertThat(captor.getValue().getSort().isSorted()).isFalse();
        assertThat(response.items()).extracting(PublicationResponse::name).containsExactly("Del vendedor");
        assertThat(response.items()).extracting(PublicationResponse::slug).containsExactly("del-vendedor");
        assertThat(response.items()).extracting(PublicationResponse::publicId)
                .containsExactly(product.getPublicId());
        assertThat(response.totalItems()).isEqualTo(1);
        assertThat(response.totalPages()).isEqualTo(1);
        verify(productRepository, never()).findPublished(any(), anyInt(), any());
        verify(productRepository, never()).findPublishedByName(any(), anyInt(), any(), any());
        verify(productRepository, never()).findPublishedBySellerAndName(any(), anyInt(), any(), any(), any());
    }

    @Test
    void reportsWhetherTheSellerHasCategories() {
        UUID seller = UUID.randomUUID();
        Product product = publishedProduct("Del vendedor");
        when(categoryRepository.existsByOwnerAccountId(seller)).thenReturn(true);
        when(productRepository.findPublishedBySeller(eq(ProductStage.PUBLISHED), eq(0), eq(seller),
                any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(product), PageRequest.of(0, 24), 1));
        when(productImageRepository.findByProductIdIn(List.of(product.getId()))).thenReturn(List.of());

        PublicationPageResponse response = service.list(null, null, null, seller.toString());

        assertThat(response.hasCategories()).isTrue();
    }

    @Test
    void usesTheSellerAndNameQueryWhenBothFiltersAreGiven() {
        UUID seller = UUID.randomUUID();
        Product product = publishedProduct("Café del vendedor");
        when(productRepository.findPublishedBySellerAndName(eq(ProductStage.PUBLISHED), eq(0), eq(seller),
                eq("Café"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(product), PageRequest.of(0, 24), 1));
        when(productImageRepository.findByProductIdIn(List.of(product.getId()))).thenReturn(List.of());

        PublicationPageResponse response = service.list("  Café  ", null, null, seller.toString());

        verify(productRepository).findPublishedBySellerAndName(eq(ProductStage.PUBLISHED), eq(0), eq(seller),
                eq("Café"), any(Pageable.class));
        assertThat(response.totalItems()).isEqualTo(1);
        assertThat(response.totalPages()).isEqualTo(1);
        verify(productRepository, never()).findPublishedBySeller(any(), anyInt(), any(), any());
        verify(productRepository, never()).findPublished(any(), anyInt(), any());
    }

    @Test
    void computesSellerTotalsAndPagesFromTheFilteredPage() {
        UUID seller = UUID.randomUUID();
        Product product = publishedProduct("Del vendedor");
        when(productRepository.findPublishedBySeller(eq(ProductStage.PUBLISHED), eq(0), eq(seller),
                any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(product), PageRequest.of(0, 24), 50));
        when(productImageRepository.findByProductIdIn(List.of(product.getId()))).thenReturn(List.of());

        PublicationPageResponse response = service.list(null, null, null, seller.toString());

        assertThat(response.totalItems()).isEqualTo(50);
        assertThat(response.totalPages()).isEqualTo(3);
        assertThat(response.page()).isEqualTo(1);
    }

    @Test
    void clampsRequestedSellerPageToTheLastAvailableSellerPage() {
        UUID seller = UUID.randomUUID();
        List<Product> lastPageProducts = List.of(publishedProduct("Uno"), publishedProduct("Dos"),
                publishedProduct("Tres"), publishedProduct("Cuatro"), publishedProduct("Cinco"),
                publishedProduct("Seis"));
        when(productRepository.findPublishedBySeller(eq(ProductStage.PUBLISHED), eq(0), eq(seller),
                any(Pageable.class))).thenAnswer(invocation -> {
                    Pageable requested = invocation.getArgument(3);
                    return requested.getPageNumber() == 4
                            ? new PageImpl<Product>(List.of(), requested, 30)
                            : new PageImpl<>(lastPageProducts, requested, 30);
                });
        when(productImageRepository.findByProductIdIn(lastPageProducts.stream().map(Product::getId).toList()))
                .thenReturn(List.of());

        PublicationPageResponse response = service.list(null, "5", "24", seller.toString());

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(productRepository, times(2)).findPublishedBySeller(eq(ProductStage.PUBLISHED), eq(0), eq(seller),
                captor.capture());
        assertThat(captor.getAllValues()).extracting(Pageable::getPageNumber).containsExactly(4, 1);
        assertThat(response.page()).isEqualTo(2);
        assertThat(response.totalPages()).isEqualTo(2);
        assertThat(response.totalItems()).isEqualTo(30);
        assertThat(response.items()).extracting(PublicationResponse::name).containsExactly("Uno", "Dos", "Tres",
                "Cuatro", "Cinco", "Seis");
    }

    @Test
    void returnsEmptyPageWithoutQueryingForAnInvalidSellerAccountId() {
        PublicationPageResponse response = service.list(null, "2", "10", "not-a-uuid");

        assertThat(response.items()).isEmpty();
        assertThat(response.page()).isEqualTo(2);
        assertThat(response.size()).isEqualTo(10);
        assertThat(response.totalItems()).isZero();
        assertThat(response.totalPages()).isZero();
        verifyNoInteractions(productRepository, productImageRepository);
    }

    @Test
    void returnsEmptyPageWhenTheSellerHasNoVisiblePublications() {
        UUID seller = UUID.randomUUID();
        when(productRepository.findPublishedBySeller(eq(ProductStage.PUBLISHED), eq(0), eq(seller),
                any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 24), 0));

        PublicationPageResponse response = service.list(null, null, null, seller.toString());

        assertThat(response.items()).isEmpty();
        assertThat(response.totalItems()).isZero();
        assertThat(response.totalPages()).isZero();
        verify(productRepository).findPublishedBySeller(eq(ProductStage.PUBLISHED), eq(0), eq(seller),
                any(Pageable.class));
        verifyNoInteractions(productImageRepository);
    }

    @Test
    void returnsEmptyPageWhenNoSellerPublicationMatchesTheName() {
        UUID seller = UUID.randomUUID();
        when(productRepository.findPublishedBySellerAndName(eq(ProductStage.PUBLISHED), eq(0), eq(seller),
                eq("cafe"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 24), 0));

        PublicationPageResponse response = service.list("cafe", null, null, seller.toString());

        assertThat(response.items()).isEmpty();
        assertThat(response.totalItems()).isZero();
        assertThat(response.totalPages()).isZero();
        verifyNoInteractions(productImageRepository);
    }

    private static Product publishedProduct(String name) {
        Product product = newProduct(UUID.randomUUID(),
                new ProductDetails(name, null, new BigDecimal("10.00"), Currency.ARS, 5));
        product.publish();
        return product;
    }

    private Pageable capturedPageable() {
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(productRepository).findPublished(eq(ProductStage.PUBLISHED), eq(0), captor.capture());
        return captor.getValue();
    }

    @Test
    void publishesValidDraft() {
        Product product = ownedProduct("Zapatillas", new BigDecimal("10.00"));
        stubFound(product);

        ProductResponse response = service.publish(product.getOwnerAccountId(), product.getId());

        assertThat(response.stage()).isEqualTo(ProductStage.PUBLISHED);
    }

    @Test
    void keepsPublicationWhenPublishingAgain() {
        Product product = ownedProduct("Zapatillas", new BigDecimal("10.00"));
        product.publish();
        stubFound(product);

        ProductResponse response = service.publish(product.getOwnerAccountId(), product.getId());

        assertThat(response.stage()).isEqualTo(ProductStage.PUBLISHED);
    }

    @Test
    void rejectsPublishingWithoutOwner() {
        Product product = newProduct(null,
                new ProductDetails("Zapatillas", null, new BigDecimal("10.00"), Currency.ARS, null));
        stubFound(product);

        assertThatThrownBy(() -> service.publish(product.getOwnerAccountId(), product.getId()))
                .isInstanceOf(InvalidProductException.class);
        assertThat(product.getStage()).isEqualTo(ProductStage.DRAFT);
    }

    @Test
    void rejectsPublishingWithoutName() {
        Product product = ownedProduct("  ", new BigDecimal("10.00"));
        stubFound(product);

        assertThatThrownBy(() -> service.publish(product.getOwnerAccountId(), product.getId()))
                .isInstanceOf(InvalidProductException.class);
        assertThat(product.getStage()).isEqualTo(ProductStage.DRAFT);
    }

    @Test
    void rejectsPublishingWithoutPrice() {
        Product product = ownedProduct("Zapatillas", null);
        stubFound(product);

        assertThatThrownBy(() -> service.publish(product.getOwnerAccountId(), product.getId()))
                .isInstanceOf(InvalidProductException.class);
        assertThat(product.getStage()).isEqualTo(ProductStage.DRAFT);
    }

    @Test
    void unpublishesKeepingOwner() {
        Product product = ownedProduct("Zapatillas", new BigDecimal("10.00"));
        product.publish();
        stubFound(product);

        ProductResponse response = service.unpublish(product.getOwnerAccountId(), product.getId());

        assertThat(response.stage()).isEqualTo(ProductStage.DRAFT);
        assertThat(response.ownerAccountId()).isEqualTo(product.getOwnerAccountId());
    }

    @Test
    void publishesOwnerlessItemsAndAccountDrafts() {
        UUID owner = UUID.randomUUID();
        Product draft = newProduct(owner,
                new ProductDetails("Borrador", null, new BigDecimal("5.00"), Currency.ARS, null));
        when(productRepository.findByOwnerAccountIdAndStageAndDeletedAtIsNull(owner, ProductStage.DRAFT))
                .thenReturn(List.of(draft));
        lenient().when(productRepository.saveAndFlush(any(Product.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        PublishCatalogRequest request = new PublishCatalogRequest(
                List.of(new PublicationRequest("Nuevo", new BigDecimal("8.00"), Currency.USD, 3)));

        PublishCatalogResponse response = service.publishCatalog(owner, request);

        assertThat(response.published()).isEqualTo(2);
        assertThat(draft.getStage()).isEqualTo(ProductStage.PUBLISHED);
        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).saveAndFlush(captor.capture());
        Product created = captor.getValue();
        assertThat(created.getOwnerAccountId()).isEqualTo(owner);
        assertThat(created.getStage()).isEqualTo(ProductStage.PUBLISHED);
        assertThat(created.getPublicId()).matches("^[0-9A-Za-z]{12}$");
        assertThat(created.getSlug()).isEqualTo("nuevo");
    }

    @Test
    void retriesOwnerlessItemCreationWithNewPublicIdWhenUniqueIndexCollides() {
        UUID owner = UUID.randomUUID();
        when(productRepository.findByOwnerAccountIdAndStageAndDeletedAtIsNull(owner, ProductStage.DRAFT))
                .thenReturn(List.of());
        when(productRepository.saveAndFlush(any(Product.class)))
                .thenThrow(new DataIntegrityViolationException(
                        "duplicate key value violates unique constraint \"products_public_id_unique_idx\""))
                .thenAnswer(invocation -> invocation.getArgument(0));
        PublishCatalogRequest request = new PublishCatalogRequest(
                List.of(new PublicationRequest("Nuevo", new BigDecimal("8.00"), Currency.USD, 3)));

        PublishCatalogResponse response = service.publishCatalog(owner, request);

        assertThat(response.published()).isEqualTo(1);
        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productRepository, times(2)).saveAndFlush(captor.capture());
        Product firstAttempt = captor.getAllValues().get(0);
        Product secondAttempt = captor.getAllValues().get(1);
        assertThat(secondAttempt.getPublicId()).matches("^[0-9A-Za-z]{12}$");
        assertThat(secondAttempt.getPublicId()).isNotEqualTo(firstAttempt.getPublicId());
        assertThat(secondAttempt.getStage()).isEqualTo(ProductStage.PUBLISHED);
    }

    @Test
    void propagatesUnrelatedPersistenceErrorsWhenPublishingOwnerlessItems() {
        UUID owner = UUID.randomUUID();
        when(productRepository.saveAndFlush(any(Product.class)))
                .thenThrow(new DataIntegrityViolationException("another constraint"));
        PublishCatalogRequest request = new PublishCatalogRequest(
                List.of(new PublicationRequest("Nuevo", new BigDecimal("8.00"), Currency.USD, 3)));

        assertThatThrownBy(() -> service.publishCatalog(owner, request))
                .isInstanceOf(DataIntegrityViolationException.class);
        verify(productRepository, times(1)).saveAndFlush(any(Product.class));
    }

    @Test
    void publishesZeroWhenThereIsNothingToPublish() {
        UUID owner = UUID.randomUUID();
        when(productRepository.findByOwnerAccountIdAndStageAndDeletedAtIsNull(owner, ProductStage.DRAFT))
                .thenReturn(List.of());

        PublishCatalogResponse response = service.publishCatalog(owner, new PublishCatalogRequest(List.of()));

        assertThat(response.published()).isZero();
    }

    @Test
    void rejectsPublishingForeignProduct() {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(id, owner)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.publish(owner, id)).isInstanceOf(ProductNotFoundException.class);
    }

    @Test
    void returnsVisiblePublicationDetailByPublicId() {
        Product product = publishedProduct("Café molido");
        UUID imageId = UUID.randomUUID();
        ProductImage image = ProductImage.of(imageId, product.getId(), "products/a/b", "image/png");
        when(productRepository.findPublicByPublicId(product.getPublicId(), ProductStage.PUBLISHED, 0))
                .thenReturn(Optional.of(product));
        when(productImageRepository.findByProductId(product.getId())).thenReturn(List.of(image));

        PublicationDetailResponse response = service.detail(product.getPublicId());

        assertThat(response.id()).isEqualTo(product.getId());
        assertThat(response.name()).isEqualTo("Café molido");
        assertThat(response.price()).isEqualByComparingTo("10.00");
        assertThat(response.currency()).isEqualTo(Currency.ARS);
        assertThat(response.stock()).isEqualTo(5);
        assertThat(response.sellerAccountId()).isEqualTo(product.getOwnerAccountId());
        assertThat(response.slug()).isEqualTo("cafe-molido");
        assertThat(response.publicId()).isEqualTo(product.getPublicId());
        assertThat(response.images()).singleElement()
                .satisfies(publicImage -> assertThat(publicImage.url())
                        .isEqualTo("https://api.fes.test/catalog/images/" + imageId));
    }

    @Test
    void resolvesSlugPrefixedReferenceByItsPublicIdReturningCurrentSlug() {
        Product product = publishedProduct("Zapatillas nuevas");
        when(productRepository.findPublicByPublicId(product.getPublicId(), ProductStage.PUBLISHED, 0))
                .thenReturn(Optional.of(product));
        when(productImageRepository.findByProductId(product.getId())).thenReturn(List.of());

        PublicationDetailResponse response = service.detail("zapatillas-viejas-" + product.getPublicId());

        assertThat(response.slug()).isEqualTo("zapatillas-nuevas");
        assertThat(response.publicId()).isEqualTo(product.getPublicId());
    }

    @Test
    void returnsNullDescriptionWhenAbsent() {
        Product product = publishedProduct("Zapatillas");
        when(productRepository.findPublicByPublicId(product.getPublicId(), ProductStage.PUBLISHED, 0))
                .thenReturn(Optional.of(product));
        when(productImageRepository.findByProductId(product.getId())).thenReturn(List.of());

        PublicationDetailResponse response = service.detail(product.getPublicId());

        assertThat(response.description()).isNull();
        assertThat(response.images()).isEmpty();
    }

    @Test
    void throwsNotFoundWhenPublicationDoesNotExistOrIsNotVisible() {
        String publicId = "1234567890ab";
        when(productRepository.findPublicByPublicId(publicId, ProductStage.PUBLISHED, 0))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.detail(publicId))
                .isInstanceOf(ProductNotFoundException.class)
                .hasMessage("La publicación no existe");
        verifyNoInteractions(productImageRepository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "550e8400-e29b-41d4-a716-446655440000", "short"})
    void throwsNotFoundForInvalidReferenceFormats(String ref) {
        assertThatThrownBy(() -> service.detail(ref))
                .isInstanceOf(ProductNotFoundException.class)
                .hasMessage("La publicación no existe");
        verifyNoInteractions(productRepository, productImageRepository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1234567890a$", "slug-", "-1234567890ab", "1234567890abc"})
    void throwsNotFoundForMalformedReferenceSegments(String ref) {
        assertThatThrownBy(() -> service.detail(ref))
                .isInstanceOf(ProductNotFoundException.class)
                .hasMessage("La publicación no existe");
        verifyNoInteractions(productRepository, productImageRepository);
    }

    @Test
    void returnsCategoryInVisiblePublicationDetailAndReflectsRenames() {
        Product product = publishedProduct("Café molido");
        Category category = Category.create(product.getOwnerAccountId(), "Bebidas");
        product.assignCategory(category);
        when(productRepository.findPublicByPublicId(product.getPublicId(), ProductStage.PUBLISHED, 0))
                .thenReturn(Optional.of(product));
        when(productImageRepository.findByProductId(product.getId())).thenReturn(List.of());

        PublicationDetailResponse beforeRename = service.detail(product.getPublicId());
        category.rename("Despensa");
        PublicationDetailResponse afterRename = service.detail(product.getPublicId());

        assertThat(beforeRename.category()).isNotNull();
        assertThat(beforeRename.category().id()).isEqualTo(category.getId());
        assertThat(beforeRename.category().name()).isEqualTo("Bebidas");
        assertThat(afterRename.category().name()).isEqualTo("Despensa");
        verify(productRepository, never()).save(any(Product.class));
    }

    @Test
    void detailDoesNotInvokeAnyWriteOperation() {
        Product product = publishedProduct("Zapatillas");
        when(productRepository.findPublicByPublicId(product.getPublicId(), ProductStage.PUBLISHED, 0))
                .thenReturn(Optional.of(product));
        when(productImageRepository.findByProductId(product.getId())).thenReturn(List.of());

        service.detail(product.getPublicId());

        verify(productRepository, never()).save(any(Product.class));
        verify(productRepository, never()).saveAndFlush(any(Product.class));
        verify(productRepository, never()).saveAll(any());
        verify(productRepository, never()).delete(any(Product.class));
        verify(productRepository, never()).deleteById(any(UUID.class));
        verify(productRepository, never()).deleteAll();
    }

    private Product ownedProduct(String name, BigDecimal price) {
        return newProduct(UUID.randomUUID(), new ProductDetails(name, null, price, Currency.ARS, null));
    }

    private static Product newProduct(UUID ownerAccountId, ProductDetails details) {
        String publicId = String.format("%012d", PUBLIC_ID_SEQUENCE.incrementAndGet());
        return Product.openNew(ownerAccountId, details, publicId, SLUG_GENERATOR.fromName(details.name()));
    }

    private void stubFound(Product product) {
        when(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(
                product.getId(), product.getOwnerAccountId())).thenReturn(Optional.of(product));
        lenient().when(productImageRepository.findByProductId(product.getId())).thenReturn(List.of());
    }
}
