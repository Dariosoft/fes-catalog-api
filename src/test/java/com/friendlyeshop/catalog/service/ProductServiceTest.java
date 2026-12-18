package com.friendlyeshop.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.friendlyeshop.catalog.model.dto.in.ProductImageContentDetails;
import com.friendlyeshop.catalog.client.storage.ImageStorage;
import com.friendlyeshop.catalog.client.storage.StoredImage;
import com.friendlyeshop.catalog.config.CatalogProperties;
import com.friendlyeshop.catalog.exception.InvalidProductException;
import com.friendlyeshop.catalog.exception.ProductNotFoundException;
import com.friendlyeshop.catalog.mapper.ProductResponseMapper;
import com.friendlyeshop.catalog.model.dto.in.ProductDetails;
import com.friendlyeshop.catalog.model.enums.Currency;
import com.friendlyeshop.catalog.model.Category;
import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.model.enums.ProductStage;
import com.friendlyeshop.catalog.model.dto.request.ProductRequest;
import com.friendlyeshop.catalog.model.dto.out.ProductResponse;
import com.friendlyeshop.catalog.repository.ProductImageRepository;
import com.friendlyeshop.catalog.repository.ProductRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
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
        service = new ProductService(productRepository, productImageRepository, imageStorage, mapper,
                new ProductLookup(productRepository), categoryService);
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
    void listsOwnedProducts() {
        UUID owner = UUID.randomUUID();
        Product product = Product.openNew(owner,
                new ProductDetails("Zapatillas", null, new BigDecimal("5.00"), Currency.ARS, null));
        Page<Product> page = new PageImpl<>(List.of(product));
        when(productRepository.findByOwnerAccountIdAndDeletedAtIsNull(eq(owner), any(Pageable.class)))
                .thenReturn(page);
        lenient().when(productImageRepository.findByProductId(product.getId())).thenReturn(List.of());

        List<ProductResponse> responses = service.list(owner, null);

        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).ownerAccountId()).isEqualTo(owner);
    }

    @Test
    void listsEmptyWhenAccountHasNoProducts() {
        UUID owner = UUID.randomUUID();
        when(productRepository.findByOwnerAccountIdAndDeletedAtIsNull(eq(owner), any(Pageable.class)))
                .thenReturn(Page.empty());

        List<ProductResponse> responses = service.list(owner, null);

        assertThat(responses).isEmpty();
    }

    @Test
    void filtersByNameWhenProvided() {
        UUID owner = UUID.randomUUID();
        when(productRepository.findByOwnerAccountIdAndNameContainingIgnoreCaseAndDeletedAtIsNull(
                        eq(owner), eq("mat"), any(Pageable.class)))
                .thenReturn(Page.empty());

        List<ProductResponse> responses = service.list(owner, "mat");

        assertThat(responses).isEmpty();
        verify(productRepository)
                .findByOwnerAccountIdAndNameContainingIgnoreCaseAndDeletedAtIsNull(
                        eq(owner), eq("mat"), any(Pageable.class));
    }

    @Test
    void listReturnsCategoryReflectingRenamesWithoutWrites() {
        UUID owner = UUID.randomUUID();
        Product product = Product.openNew(owner,
                new ProductDetails("Zapatillas", null, new BigDecimal("5.00"), Currency.ARS, null));
        Category category = Category.create(owner, "Calzado");
        product.assignCategory(category);
        Page<Product> page = new PageImpl<>(List.of(product));
        when(productRepository.findByOwnerAccountIdAndDeletedAtIsNull(eq(owner), any(Pageable.class)))
                .thenReturn(page);
        when(productImageRepository.findByProductId(product.getId())).thenReturn(List.of());

        ProductResponse beforeRename = service.list(owner, null).get(0);
        category.rename("Zapatillas");
        ProductResponse afterRename = service.list(owner, null).get(0);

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
        Product product = Product.openNew(owner,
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
    }

    @Test
    void deletesLogicallyOwnedProduct() {
        UUID owner = UUID.randomUUID();
        Product product = Product.openNew(owner,
                new ProductDetails("Zapatillas", null, new BigDecimal("5.00"), Currency.ARS, null));
        when(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(product.getId(), owner))
                .thenReturn(Optional.of(product));

        service.deleteLogically(owner, product.getId());

        assertThat(product.isDeleted()).isTrue();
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
        verify(productRepository).save(captor.capture());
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
        verify(productRepository).save(captor.capture());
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
        verify(productRepository).save(captor.capture());
        assertThat(captor.getValue().getCategory()).isSameAs(category);
    }

    @Test
    void createsProductWithoutCategoryWhenResolverReturnsNull() {
        UUID owner = UUID.randomUUID();
        when(categoryService.resolveForProduct(owner, "unknown", "Zapatillas")).thenReturn(null);
        stubSaves();

        service.create(owner, formWithCategory("unknown", "Zapatillas"));

        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).save(captor.capture());
        assertThat(captor.getValue().getCategory()).isNull();
    }

    @Test
    void createsOwnerlessProductWithoutCategory() {
        when(categoryService.resolveForProduct(null, null, null)).thenReturn(null);
        stubSaves();

        service.create(null, formWithCategory(null, null));

        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).save(captor.capture());
        assertThat(captor.getValue().getOwnerAccountId()).isNull();
        assertThat(captor.getValue().getCategory()).isNull();
    }

    @Test
    void createsOwnerlessProductTreatingBlankCategoryFieldsAsAbsence() {
        when(categoryService.resolveForProduct(null, "  ", "   ")).thenReturn(null);
        stubSaves();

        service.create(null, formWithCategory("  ", "   "));

        verify(productRepository).save(any(Product.class));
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
        Product product = Product.openNew(owner,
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
        Product product = Product.openNew(owner,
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
        Product product = Product.openNew(owner,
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

    private void stubSaves() {
        lenient().when(productRepository.save(any(Product.class))).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(productImageRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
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

        @Override
        public StoredImage store(UUID productId, UUID imageId, MultipartFile file) {
            storedCount++;
            return new StoredImage("products/%s/%s".formatted(productId, imageId), file.getContentType());
        }

        @Override
        public ProductImageContentDetails load(String objectKey) {
            throw new UnsupportedOperationException();
        }
    }
}
