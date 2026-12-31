package com.friendlyeshop.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.friendlyeshop.catalog.model.dto.in.ProductImageContentDetails;
import com.friendlyeshop.catalog.client.storage.ImageStorage;
import com.friendlyeshop.catalog.client.storage.StoredImage;
import com.friendlyeshop.catalog.config.CatalogProperties;
import com.friendlyeshop.catalog.exception.InvalidProductException;
import com.friendlyeshop.catalog.exception.InvalidProductImageException;
import com.friendlyeshop.catalog.exception.ProductNotFoundException;
import com.friendlyeshop.catalog.mapper.ProductResponseMapper;
import com.friendlyeshop.catalog.model.dto.in.ProductDetails;
import com.friendlyeshop.catalog.model.enums.Currency;
import com.friendlyeshop.catalog.model.Category;
import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.model.ProductImage;
import com.friendlyeshop.catalog.model.enums.ProductStage;
import com.friendlyeshop.catalog.model.dto.request.ProductRequest;
import com.friendlyeshop.catalog.model.dto.out.ProductLookupResponse;
import com.friendlyeshop.catalog.model.dto.out.ProductPageResponse;
import com.friendlyeshop.catalog.model.dto.out.ProductResponse;
import com.friendlyeshop.catalog.repository.ProductImageRepository;
import com.friendlyeshop.catalog.repository.ProductRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

@ExtendWith(MockitoExtension.class)
class ProductServiceTest {

    @Mock
    private ProductRepository productRepository;

    @Mock
    private ProductImageRepository productImageRepository;

    @Mock
    private CategoryService categoryService;

    private final FakeImageStorage imageStorage = new FakeImageStorage();

    private ProductService service;

    @BeforeEach
    void setUp() {
        ProductResponseMapper mapper = new ProductResponseMapper(new CatalogProperties("https://api.fes.test"));
        ProductSlugGenerator slugGenerator = new ProductSlugGenerator();
        ProductIdentityFactory identityFactory =
                new ProductIdentityFactory(new ProductPublicIdGenerator(productRepository), slugGenerator);
        service = new ProductService(productRepository, productImageRepository, imageStorage, mapper,
                new ProductLookup(productRepository), categoryService, identityFactory, slugGenerator,
                new ProductRegistrar(productRepository));
    }

    @Test
    void createsDraftWithImages() {
        UUID owner = UUID.randomUUID();
        MockMultipartFile file = new MockMultipartFile("images", "photo.png", "image/png", "data".getBytes());
        stubSaves();

        ProductResponse response = service.create(owner, form(List.of(file)));

        assertThat(response.ownerAccountId()).isEqualTo(owner);
        assertThat(response.stage()).isEqualTo(ProductStage.DRAFT);
        assertThat(response.images()).hasSize(1);
        assertThat(imageStorage.storedCount).isEqualTo(1);
        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getPublicId()).matches("^[0-9A-Za-z]{12}$");
        assertThat(captor.getValue().getSlug()).isEqualTo("zapatillas");
    }

    @Test
    void createsDraftWithoutImages() {
        stubSaves();

        ProductResponse response = service.create(UUID.randomUUID(), form(List.of()));

        assertThat(response.images()).isEmpty();
        assertThat(imageStorage.storedCount).isZero();
    }

    @Test
    void createsDraftWithoutOwner() {
        stubSaves();

        ProductResponse response = service.create(null, form(List.of()));

        assertThat(response.ownerAccountId()).isNull();
    }

    @Test
    void rejectsMissingCurrency() {
        ProductRequest form = new ProductRequest("Zapatillas", null, new BigDecimal("10.00"), null, null, List.of(),
                null, null);

        assertThatThrownBy(() -> service.create(UUID.randomUUID(), form))
                .isInstanceOf(InvalidProductException.class);
    }

    @Test
    void rejectsImagesWithUnsupportedContentType() {
        MockMultipartFile file = new MockMultipartFile("images", "notes.txt", "text/plain", "data".getBytes());

        assertThatThrownBy(() -> service.create(UUID.randomUUID(), form(List.of(file))))
                .isInstanceOf(InvalidProductImageException.class)
                .hasMessage("Cada imagen debe ser PNG, JPG o WebP.");
        assertThat(imageStorage.storedCount).isZero();
    }

    @Test
    void rejectsImagesBiggerThanTenMegabytes() {
        MockMultipartFile file = new MockMultipartFile(
                "images", "photo.png", "image/png", new byte[10_485_761]);

        assertThatThrownBy(() -> service.create(UUID.randomUUID(), form(List.of(file))))
                .isInstanceOf(InvalidProductImageException.class)
                .hasMessage("Cada imagen no puede superar los 10 MB.");
        assertThat(imageStorage.storedCount).isZero();
    }

    @Test
    void listsOwnedProducts() {
        UUID owner = UUID.randomUUID();
        Product product = newProduct(owner,
                new ProductDetails("Zapatillas", null, new BigDecimal("5.00"), Currency.ARS, null));
        Page<Product> page = new PageImpl<>(List.of(product), PageRequest.of(0, 24), 1);
        when(productRepository.findByOwnerAccountIdAndDeletedAtIsNull(eq(owner), any(Pageable.class)))
                .thenReturn(page);
        lenient().when(productImageRepository.findByProductIdIn(List.of(product.getId()))).thenReturn(List.of());

        ProductPageResponse response = service.list(owner, null, null, null);

        assertThat(response.items()).hasSize(1);
        assertThat(response.items().get(0).ownerAccountId()).isEqualTo(owner);
        assertThat(response.page()).isEqualTo(1);
        assertThat(response.size()).isEqualTo(24);
        assertThat(response.totalItems()).isEqualTo(1);
        assertThat(response.totalPages()).isEqualTo(1);
    }

    @Test
    void listsEmptyWhenAccountHasNoProducts() {
        UUID owner = UUID.randomUUID();
        when(productRepository.findByOwnerAccountIdAndDeletedAtIsNull(eq(owner), any(Pageable.class)))
                .thenReturn(Page.empty());

        ProductPageResponse response = service.list(owner, null, null, null);

        assertThat(response.items()).isEmpty();
        assertThat(response.totalItems()).isZero();
        assertThat(response.totalPages()).isZero();
        verifyNoInteractions(productImageRepository);
    }

    @Test
    void filtersByNameWhenProvided() {
        UUID owner = UUID.randomUUID();
        when(productRepository.findByOwnerAccountIdAndNameContainingIgnoreCaseAndDeletedAtIsNull(
                        eq(owner), eq("mat"), any(Pageable.class)))
                .thenReturn(Page.empty());

        ProductPageResponse response = service.list(owner, "  mat  ", null, null);

        assertThat(response.items()).isEmpty();
        verify(productRepository)
                .findByOwnerAccountIdAndNameContainingIgnoreCaseAndDeletedAtIsNull(
                        eq(owner), eq("mat"), any(Pageable.class));
    }

    @Test
    void usesTheUnfilteredQueryForBlankName() {
        UUID owner = UUID.randomUUID();
        when(productRepository.findByOwnerAccountIdAndDeletedAtIsNull(eq(owner), any(Pageable.class)))
                .thenReturn(Page.empty());

        service.list(owner, "   ", null, null);

        verify(productRepository).findByOwnerAccountIdAndDeletedAtIsNull(eq(owner), any(Pageable.class));
        verify(productRepository, never())
                .findByOwnerAccountIdAndNameContainingIgnoreCaseAndDeletedAtIsNull(any(), any(), any());
    }

    @Test
    void appliesDefaultPageSizeAndStableSort() {
        UUID owner = UUID.randomUUID();
        when(productRepository.findByOwnerAccountIdAndDeletedAtIsNull(eq(owner), any(Pageable.class)))
                .thenReturn(Page.empty());

        ProductPageResponse response = service.list(owner, null, null, null);

        assertThat(response.page()).isEqualTo(1);
        assertThat(response.size()).isEqualTo(24);
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(productRepository).findByOwnerAccountIdAndDeletedAtIsNull(eq(owner), captor.capture());
        assertThat(captor.getValue().getPageNumber()).isZero();
        assertThat(captor.getValue().getPageSize()).isEqualTo(24);
        assertThat(captor.getValue().getSort())
                .isEqualTo(Sort.by(Order.desc("createdAt"), Order.asc("id")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "abc", "0", "-3"})
    void fallsBackToDefaultsForInvalidPaginationValues(String rawValue) {
        UUID owner = UUID.randomUUID();
        when(productRepository.findByOwnerAccountIdAndDeletedAtIsNull(eq(owner), any(Pageable.class)))
                .thenReturn(Page.empty());

        ProductPageResponse response = service.list(owner, null, rawValue, rawValue);

        assertThat(response.page()).isEqualTo(1);
        assertThat(response.size()).isEqualTo(24);
    }

    @Test
    void clipsSizeAboveTheMaximum() {
        UUID owner = UUID.randomUUID();
        when(productRepository.findByOwnerAccountIdAndDeletedAtIsNull(eq(owner), any(Pageable.class)))
                .thenReturn(Page.empty());

        ProductPageResponse response = service.list(owner, null, null, "500");

        assertThat(response.size()).isEqualTo(100);
    }

    @Test
    void keepsValidPageAndSize() {
        UUID owner = UUID.randomUUID();
        when(productRepository.findByOwnerAccountIdAndDeletedAtIsNull(eq(owner), any(Pageable.class)))
                .thenReturn(Page.empty());

        ProductPageResponse response = service.list(owner, null, "3", "12");

        assertThat(response.page()).isEqualTo(3);
        assertThat(response.size()).isEqualTo(12);
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(productRepository).findByOwnerAccountIdAndDeletedAtIsNull(eq(owner), captor.capture());
        assertThat(captor.getValue().getPageNumber()).isEqualTo(2);
        assertThat(captor.getValue().getPageSize()).isEqualTo(12);
    }

    @Test
    void clampsRequestedPageToTheLastAvailablePage() {
        UUID owner = UUID.randomUUID();
        List<Product> lastPageProducts = List.of(
                newProduct(owner, new ProductDetails("Uno", null, new BigDecimal("1.00"), Currency.ARS, null)),
                newProduct(owner, new ProductDetails("Dos", null, new BigDecimal("2.00"), Currency.ARS, null)),
                newProduct(owner, new ProductDetails("Tres", null, new BigDecimal("3.00"), Currency.ARS, null)),
                newProduct(owner, new ProductDetails("Cuatro", null, new BigDecimal("4.00"), Currency.ARS, null)),
                newProduct(owner, new ProductDetails("Cinco", null, new BigDecimal("5.00"), Currency.ARS, null)),
                newProduct(owner, new ProductDetails("Seis", null, new BigDecimal("6.00"), Currency.ARS, null)));
        when(productRepository.findByOwnerAccountIdAndDeletedAtIsNull(eq(owner), any(Pageable.class)))
                .thenAnswer(invocation -> {
                    Pageable requested = invocation.getArgument(1);
                    return requested.getPageNumber() == 4
                            ? new PageImpl<Product>(List.of(), requested, 30)
                            : new PageImpl<>(lastPageProducts, requested, 30);
                });
        when(productImageRepository.findByProductIdIn(
                        lastPageProducts.stream().map(Product::getId).toList()))
                .thenReturn(List.of());

        ProductPageResponse response = service.list(owner, null, "5", "24");

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(productRepository, times(2))
                .findByOwnerAccountIdAndDeletedAtIsNull(eq(owner), captor.capture());
        assertThat(captor.getAllValues()).extracting(Pageable::getPageNumber).containsExactly(4, 1);
        assertThat(response.page()).isEqualTo(2);
        assertThat(response.totalPages()).isEqualTo(2);
        assertThat(response.totalItems()).isEqualTo(30);
        assertThat(response.items()).hasSize(6);
    }

    @Test
    void listReturnsCategoryReflectingRenamesWithoutWrites() {
        UUID owner = UUID.randomUUID();
        Product product = newProduct(owner,
                new ProductDetails("Zapatillas", null, new BigDecimal("5.00"), Currency.ARS, null));
        Category category = Category.create(owner, "Calzado");
        product.assignCategory(category);
        Page<Product> page = new PageImpl<>(List.of(product), PageRequest.of(0, 24), 1);
        when(productRepository.findByOwnerAccountIdAndDeletedAtIsNull(eq(owner), any(Pageable.class)))
                .thenReturn(page);
        when(productImageRepository.findByProductIdIn(List.of(product.getId()))).thenReturn(List.of());

        ProductResponse beforeRename = service.list(owner, null, null, null).items().get(0);
        category.rename("Zapatillas");
        ProductResponse afterRename = service.list(owner, null, null, null).items().get(0);

        assertThat(beforeRename.category()).isNotNull();
        assertThat(beforeRename.category().id()).isEqualTo(category.getId());
        assertThat(beforeRename.category().name()).isEqualTo("Calzado");
        assertThat(afterRename.category().name()).isEqualTo("Zapatillas");
        verify(productRepository, never()).save(any(Product.class));
        verify(productRepository, never()).saveAll(any());
        verify(productRepository, never()).delete(any(Product.class));
        verify(productRepository, never()).deleteById(any(UUID.class));
        verify(productRepository, never()).deleteAll();
    }

    @Test
    void updatesOwnedProduct() {
        UUID owner = UUID.randomUUID();
        Product product = newProduct(owner,
                new ProductDetails("Viejo", null, new BigDecimal("5.00"), Currency.ARS, 1));
        when(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(product.getId(), owner))
                .thenReturn(Optional.of(product));
        lenient().when(productImageRepository.findByProductId(product.getId())).thenReturn(List.of());
        stubSaves();

        ProductResponse response = service.update(owner, product.getId(),
                new ProductRequest("Nuevo", null, new BigDecimal("9.00"), Currency.USD, 2, List.of(), null, null));

        assertThat(response.name()).isEqualTo("Nuevo");
        assertThat(response.currency()).isEqualTo(Currency.USD);
        assertThat(response.stock()).isEqualTo(2);
        assertThat(product.getSlug()).isEqualTo("nuevo");
        assertThat(product.getPublicId()).isEqualTo("7dK2mQ9xPz1A");
    }

    @Test
    void updateRemovesOmittedImagesFromDatabaseAndStorage() {
        UUID owner = UUID.randomUUID();
        Product product = newProduct(owner,
                new ProductDetails("Zapatillas", null, new BigDecimal("5.00"), Currency.ARS, 1));
        UUID keptId = UUID.randomUUID();
        UUID removedId = UUID.randomUUID();
        ProductImage kept = ProductImage.of(keptId, product.getId(), "products/kept", "image/webp");
        ProductImage removed = ProductImage.of(removedId, product.getId(), "products/removed", "image/webp");
        when(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(product.getId(), owner))
                .thenReturn(Optional.of(product));
        when(productImageRepository.findByProductId(product.getId())).thenReturn(List.of(kept, removed));
        stubSaves();

        ProductRequest request = new ProductRequest("Zapatillas", null, new BigDecimal("9.00"),
                Currency.ARS, 2, List.of(), null, null, List.of(removedId));

        ProductResponse response = service.update(owner, product.getId(), request);

        assertThat(response.images()).extracting(image -> image.id()).containsExactly(keptId);
        verify(productImageRepository).deleteAll(List.of(removed));
        assertThat(imageStorage.deletedKeys).containsExactly("products/removed");
    }

    @Test
    void updateKeepsSlugAndPublicIdWhenNameDoesNotChange() {
        UUID owner = UUID.randomUUID();
        Product product = newProduct(owner,
                new ProductDetails("Zapatillas", null, new BigDecimal("5.00"), Currency.ARS, 1));
        when(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(product.getId(), owner))
                .thenReturn(Optional.of(product));
        lenient().when(productImageRepository.findByProductId(product.getId())).thenReturn(List.of());

        service.update(owner, product.getId(),
                new ProductRequest("Zapatillas", null, new BigDecimal("9.00"), Currency.USD, 2, List.of(),
                        null, null));

        assertThat(product.getSlug()).isEqualTo("producto");
        assertThat(product.getPublicId()).isEqualTo("7dK2mQ9xPz1A");
    }

    @Test
    void retriesCreationWithNewPublicIdWhenUniqueIndexCollides() {
        UUID owner = UUID.randomUUID();
        when(productRepository.saveAndFlush(any(Product.class)))
                .thenThrow(new DataIntegrityViolationException(
                        "duplicate key value violates unique constraint \"products_public_id_unique_idx\""))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ProductResponse response = service.create(owner, form(List.of()));

        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productRepository, times(2)).saveAndFlush(captor.capture());
        List<Product> attempts = captor.getAllValues();
        assertThat(attempts).hasSize(2);
        assertThat(attempts.get(0).getPublicId()).matches("^[0-9A-Za-z]{12}$");
        assertThat(attempts.get(1).getPublicId()).matches("^[0-9A-Za-z]{12}$");
        assertThat(attempts.get(1).getPublicId()).isNotEqualTo(attempts.get(0).getPublicId());
        assertThat(response.name()).isEqualTo("Zapatillas");
    }

    @Test
    void propagatesUnrelatedPersistenceErrorsWithoutRetrying() {
        UUID owner = UUID.randomUUID();
        when(productRepository.saveAndFlush(any(Product.class)))
                .thenThrow(new DataIntegrityViolationException("another constraint"));

        assertThatThrownBy(() -> service.create(owner, form(List.of())))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("another constraint");
        verify(productRepository, times(1)).saveAndFlush(any(Product.class));
    }

    @Test
    void deletesLogicallyOwnedProductAndItsImages() {
        UUID owner = UUID.randomUUID();
        Product product = newProduct(owner,
                new ProductDetails("Zapatillas", null, new BigDecimal("5.00"), Currency.ARS, null));
        ProductImage first = ProductImage.of(UUID.randomUUID(), product.getId(), "products/first", "image/webp");
        ProductImage second = ProductImage.of(UUID.randomUUID(), product.getId(), "products/second", "image/webp");
        when(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(product.getId(), owner))
                .thenReturn(Optional.of(product));
        when(productImageRepository.findByProductId(product.getId())).thenReturn(List.of(first, second));

        service.deleteLogically(owner, product.getId());

        assertThat(product.isDeleted()).isTrue();
        verify(productImageRepository).deleteAll(List.of(first, second));
        assertThat(imageStorage.deletedKeys).containsExactly("products/first", "products/second");
    }

    @Test
    void rejectsDeletingForeignProduct() {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(id, owner)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.deleteLogically(owner, id))
                .isInstanceOf(ProductNotFoundException.class);
    }

    @Test
    void rejectsUpdateForForeignAccount() {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(id, owner)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(owner, id, form(List.of())))
                .isInstanceOf(ProductNotFoundException.class);
    }

    @Test
    void createsProductWithCategoryResolvedById() {
        UUID owner = UUID.randomUUID();
        Category category = Category.create(owner, "Zapatillas");
        when(categoryService.resolveForProduct(owner, category.getId().toString(), null)).thenReturn(category);
        stubSaves();

        service.create(owner, formWithCategory(category.getId().toString(), null));

        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getCategory()).isSameAs(category);
    }

    @Test
    void createsProductWithCategoryResolvedByName() {
        UUID owner = UUID.randomUUID();
        Category category = Category.create(owner, "Calzado");
        when(categoryService.resolveForProduct(owner, null, "Calzado")).thenReturn(category);
        stubSaves();

        service.create(owner, formWithCategory(null, "Calzado"));

        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getCategory()).isSameAs(category);
    }

    @Test
    void givesBothCategoryFieldsToResolver() {
        UUID owner = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        Category category = Category.create(owner, "Zapatillas");
        when(categoryService.resolveForProduct(owner, categoryId.toString(), "Calzado")).thenReturn(category);
        stubSaves();

        service.create(owner, formWithCategory(categoryId.toString(), "Calzado"));

        verify(categoryService).resolveForProduct(owner, categoryId.toString(), "Calzado");
        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getCategory()).isSameAs(category);
    }

    @Test
    void createsProductWithoutCategoryWhenResolverReturnsNull() {
        UUID owner = UUID.randomUUID();
        when(categoryService.resolveForProduct(owner, "unknown", "Zapatillas")).thenReturn(null);
        stubSaves();

        service.create(owner, formWithCategory("unknown", "Zapatillas"));

        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getCategory()).isNull();
    }

    @Test
    void createsOwnerlessProductWithoutCategory() {
        when(categoryService.resolveForProduct(null, null, null)).thenReturn(null);
        stubSaves();

        service.create(null, formWithCategory(null, null));

        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getOwnerAccountId()).isNull();
        assertThat(captor.getValue().getCategory()).isNull();
    }

    @Test
    void createsOwnerlessProductTreatingBlankCategoryFieldsAsAbsence() {
        when(categoryService.resolveForProduct(null, "  ", "   ")).thenReturn(null);
        stubSaves();

        service.create(null, formWithCategory("  ", "   "));

        verify(productRepository).saveAndFlush(any(Product.class));
    }

    @Test
    void rejectsOwnerlessProductWithCategoryIdWithoutSaving() {
        assertThatThrownBy(() -> service.create(null, formWithCategory(UUID.randomUUID().toString(), null)))
                .isInstanceOf(InvalidProductException.class)
                .hasMessage("El producto debe tener un dueño para tener una categoría");
        verifyNoInteractions(categoryService);
        verify(productRepository, never()).save(any(Product.class));
    }

    @Test
    void rejectsOwnerlessProductWithCategoryNameWithoutSaving() {
        assertThatThrownBy(() -> service.create(null, formWithCategory(null, "Zapatillas")))
                .isInstanceOf(InvalidProductException.class)
                .hasMessage("El producto debe tener un dueño para tener una categoría");
        verifyNoInteractions(categoryService);
        verify(productRepository, never()).save(any(Product.class));
    }

    @Test
    void updatesProductWithResolvedCategory() {
        UUID owner = UUID.randomUUID();
        Product product = newProduct(owner,
                new ProductDetails("Viejo", null, new BigDecimal("5.00"), Currency.ARS, 1));
        Category category = Category.create(owner, "Zapatillas");
        when(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(product.getId(), owner))
                .thenReturn(Optional.of(product));
        when(categoryService.resolveForProduct(owner, category.getId().toString(), null)).thenReturn(category);
        lenient().when(productImageRepository.findByProductId(product.getId())).thenReturn(List.of());
        stubSaves();

        service.update(owner, product.getId(), formWithCategory(category.getId().toString(), null));

        assertThat(product.getCategory()).isSameAs(category);
    }

    @Test
    void updatesProductClearingCategoryWhenNoCategoryDataArrives() {
        UUID owner = UUID.randomUUID();
        Product product = newProduct(owner,
                new ProductDetails("Viejo", null, new BigDecimal("5.00"), Currency.ARS, 1));
        product.assignCategory(Category.create(owner, "Zapatillas"));
        when(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(product.getId(), owner))
                .thenReturn(Optional.of(product));
        when(categoryService.resolveForProduct(owner, null, null)).thenReturn(null);
        lenient().when(productImageRepository.findByProductId(product.getId())).thenReturn(List.of());
        stubSaves();

        service.update(owner, product.getId(), formWithCategory(null, null));

        assertThat(product.getCategory()).isNull();
    }

    @Test
    void updatesProductReplacingCategoryWithNullForInvalidCategoryIdWithoutError() {
        UUID owner = UUID.randomUUID();
        Product product = newProduct(owner,
                new ProductDetails("Viejo", null, new BigDecimal("5.00"), Currency.ARS, 1));
        product.assignCategory(Category.create(owner, "Zapatillas"));
        when(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(product.getId(), owner))
                .thenReturn(Optional.of(product));
        when(categoryService.resolveForProduct(owner, "foreign-id", "Calzado")).thenReturn(null);
        lenient().when(productImageRepository.findByProductId(product.getId())).thenReturn(List.of());
        stubSaves();

        service.update(owner, product.getId(), formWithCategory("foreign-id", "Calzado"));

        assertThat(product.getCategory()).isNull();
        verify(categoryService).resolveForProduct(owner, "foreign-id", "Calzado");
    }

    @Test
    void rejectsOwnerlessUpdateWithCategoryWithoutCallingRepository() {
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> service.update(null, id, formWithCategory(null, "Zapatillas")))
                .isInstanceOf(InvalidProductException.class)
                .hasMessage("El producto debe tener un dueño para tener una categoría");
        verifyNoInteractions(categoryService, productRepository);
    }

    @Test
    void lookupReturnsCurrentPublishedFields() {
        UUID owner = UUID.randomUUID();
        Product product = newProduct(owner,
                new ProductDetails("Café molido", null, new BigDecimal("1200.00"), Currency.ARS, 15));
        product.publish();
        when(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(product.getId(), owner))
                .thenReturn(Optional.of(product));

        ProductLookupResponse response = service.lookup(owner, product.getId());

        assertThat(response.id()).isEqualTo(product.getId());
        assertThat(response.ownerAccountId()).isEqualTo(owner);
        assertThat(response.name()).isEqualTo("Café molido");
        assertThat(response.price()).isEqualByComparingTo("1200.00");
        assertThat(response.currency()).isEqualTo(Currency.ARS);
        assertThat(response.stock()).isEqualTo(15);
        assertThat(response.stage()).isEqualTo(ProductStage.PUBLISHED);
        verify(productRepository, never()).save(any(Product.class));
        verify(productRepository, never()).saveAndFlush(any(Product.class));
    }

    @Test
    void lookupReturnsNullStockAndDraftStageWithoutMutatingTheProduct() {
        UUID owner = UUID.randomUUID();
        Product product = newProduct(owner,
                new ProductDetails("Café molido", null, new BigDecimal("1200.00"), Currency.USD, null));
        when(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(product.getId(), owner))
                .thenReturn(Optional.of(product));

        ProductLookupResponse response = service.lookup(owner, product.getId());

        assertThat(response.stock()).isNull();
        assertThat(response.stage()).isEqualTo(ProductStage.DRAFT);
        assertThat(product.getStock()).isNull();
        assertThat(product.getStage()).isEqualTo(ProductStage.DRAFT);
        assertThat(product.getPrice()).isEqualByComparingTo("1200.00");
        assertThat(product.getCurrency()).isEqualTo(Currency.USD);
    }

    @Test
    void lookupRejectsMissingDeletedOrForeignProducts() {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(id, owner)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.lookup(owner, id))
                .isInstanceOf(ProductNotFoundException.class);
    }

    private void stubSaves() {
        lenient().when(productRepository.saveAndFlush(any(Product.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(productImageRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static Product newProduct(UUID owner, ProductDetails details) {
        return Product.openNew(owner, details, "7dK2mQ9xPz1A", "producto");
    }

    private ProductRequest form(List<MultipartFile> images) {
        return new ProductRequest("Zapatillas", null, new BigDecimal("10.00"), Currency.ARS, 3, images, null, null);
    }

    private ProductRequest formWithCategory(String categoryId, String categoryName) {
        return new ProductRequest("Zapatillas", null, new BigDecimal("10.00"), Currency.ARS, 3, List.of(),
                categoryId, categoryName);
    }

    private static final class FakeImageStorage implements ImageStorage {

        private int storedCount;

        private final List<String> deletedKeys = new ArrayList<>();

        @Override
        public StoredImage store(UUID productId, UUID imageId, MultipartFile file) {
            storedCount++;
            return new StoredImage("products/%s/%s".formatted(productId, imageId), file.getContentType());
        }

        @Override
        public ProductImageContentDetails load(String objectKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void delete(String objectKey) {
            deletedKeys.add(objectKey);
        }
    }
}
