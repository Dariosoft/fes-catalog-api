package com.friendlyeshop.catalog.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.friendlyeshop.catalog.model.dto.in.ProductDetails;
import com.friendlyeshop.catalog.model.enums.Currency;
import com.friendlyeshop.catalog.model.Category;
import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.model.ProductImage;
import com.friendlyeshop.catalog.model.StockReservation;
import com.friendlyeshop.catalog.model.enums.ProductStage;
import com.friendlyeshop.catalog.model.enums.RejectionReason;
import com.friendlyeshop.catalog.model.enums.ReservationStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Testcontainers
class ProductRepositoryIntegrationTest {

    private static final AtomicInteger PUBLIC_ID_SEQUENCE = new AtomicInteger();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private ProductImageRepository productImageRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private StockReservationRepository stockReservationRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    void migrationCreatesSchemaWithoutTenantColumn() {
        @SuppressWarnings("null")
        List<String> columns = entityManager
                .createNativeQuery("select column_name from information_schema.columns where table_name = 'products'")
                .getResultList()
                .stream()
                .map(Object::toString)
                .toList();

        assertThat(columns).contains("owner_account_id", "stage", "currency", "deleted_at", "version");
        assertThat(columns).doesNotContain("tenant_id");
    }

    @Test
    void migrationCreatesCategoriesTableAndNullableCategoryColumn() {
        List<Object[]> categoryColumns = entityManager.createNativeQuery("""
                select column_name, is_nullable, character_maximum_length
                from information_schema.columns
                where table_name = 'categories'
                """).getResultList();
        Map<String, Object[]> byName = new HashMap<>();
        categoryColumns.forEach(column -> byName.put((String) column[0], column));

        assertThat(byName).containsKeys("id", "owner_account_id", "name", "sort_order",
                "background_color", "border_color", "background_color_enabled", "border_color_enabled",
                "created_at", "updated_at");
        assertThat(byName.get("owner_account_id")[1]).isEqualTo("NO");
        assertThat(((Number) byName.get("name")[2]).intValue()).isEqualTo(30);
        assertThat(byName.get("name")[1]).isEqualTo("NO");

        Object[] productCategory = (Object[]) entityManager.createNativeQuery("""
                select data_type, is_nullable
                from information_schema.columns
                where table_name = 'products' and column_name = 'category_id'
                """).getSingleResult();

        assertThat(productCategory[0]).isEqualTo("uuid");
        assertThat(productCategory[1]).isEqualTo("YES");
    }

    @Test
    void existingProductsRemainWithoutCategoryAfterMigration() {
        Product product = product(UUID.randomUUID(),
                new ProductDetails("Zapatillas", null, new BigDecimal("10.00"), Currency.ARS, null));
        productRepository.saveAndFlush(product);

        Object categoryId = entityManager.createNativeQuery("select category_id from products where id = :id")
                .setParameter("id", product.getId())
                .getSingleResult();

        assertThat(categoryId).isNull();
    }

    @Test
    void persistsProductWithNullableOwnerAndLowercaseStage() {
        Product product = product(null,
                new ProductDetails("Zapatillas", null, new BigDecimal("10.00"), Currency.ARS, null));
        productRepository.saveAndFlush(product);

        Object stage = entityManager.createNativeQuery("select stage from products where id = :id")
                .setParameter("id", product.getId())
                .getSingleResult();

        assertThat(stage).isEqualTo("draft");
        assertThat(productRepository.findById(product.getId()).orElseThrow().getOwnerAccountId()).isNull();
    }

    @Test
    void persistsAndFindsImagesByProduct() {
        Product product = product(UUID.randomUUID(),
                new ProductDetails("Zapatillas", null, new BigDecimal("10.00"), Currency.USD, 2));
        productRepository.saveAndFlush(product);
        ProductImage image = ProductImage.of(UUID.randomUUID(), product.getId(), "products/x/y", "image/png");
        productImageRepository.saveAndFlush(image);

        List<ProductImage> images = productImageRepository.findByProductId(product.getId());

        assertThat(images).hasSize(1);
        assertThat(images.get(0).getObjectKey()).isEqualTo("products/x/y");
    }

    @SuppressWarnings("null")
    @Test
    void listExcludesDeletedAndOtherAccounts() {
        UUID owner = UUID.randomUUID();
        Product own = product(owner,
                new ProductDetails("Mio", null, new BigDecimal("1.00"), Currency.ARS, null));
        Product other = product(UUID.randomUUID(),
                new ProductDetails("Ajeno", null, new BigDecimal("2.00"), Currency.ARS, null));
        Product deleted = product(owner,
                new ProductDetails("Borrado", null, new BigDecimal("3.00"), Currency.ARS, null));
        deleted.deleteLogically(Instant.now());
        productRepository.saveAllAndFlush(List.of(own, other, deleted));

        List<Product> result = productRepository
                .findByOwnerAccountIdAndDeletedAtIsNull(owner, Pageable.unpaged())
                .getContent();

        assertThat(result).extracting(Product::getName).containsExactly("Mio");
    }

    @Test
    void findByIdIsScopedToOwner() {
        UUID owner = UUID.randomUUID();
        Product own = product(owner,
                new ProductDetails("Mio", null, new BigDecimal("1.00"), Currency.ARS, null));
        productRepository.saveAndFlush(own);

        assertThat(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(own.getId(), owner)).isPresent();
        assertThat(productRepository.findByIdAndOwnerAccountIdAndDeletedAtIsNull(own.getId(), UUID.randomUUID()))
                .isEmpty();
    }

    @SuppressWarnings("null")
    @Test
    void findsAccountDraftsOnly() {
        UUID owner = UUID.randomUUID();
        Product draft = product(owner,
                new ProductDetails("Borrador", null, new BigDecimal("1.00"), Currency.ARS, null));
        Product published = product(owner,
                new ProductDetails("Publicado", null, new BigDecimal("2.00"), Currency.ARS, null));
        published.publish();
        productRepository.saveAllAndFlush(List.of(draft, published));

        List<Product> result = productRepository
                .findByOwnerAccountIdAndStageAndDeletedAtIsNull(owner, ProductStage.DRAFT);

        assertThat(result).extracting(Product::getName).containsExactly("Borrador");
    }

    @SuppressWarnings("null")
    @Test
    void findPublishedReturnsOnlyPubliclyVisibleProducts() {
        UUID owner = UUID.randomUUID();
        Product visible = publishedProduct(owner, "Visible", 3);
        Product otherVendor = publishedProduct(UUID.randomUUID(), "Otro vendedor", 8);
        Product draft = product(owner,
                new ProductDetails("Borrador", null, new BigDecimal("10.00"), Currency.ARS, 5));
        Product deleted = publishedProduct(owner, "Borrado", 5);
        deleted.deleteLogically(Instant.now());
        Product withoutStock = publishedProduct(owner, "Sin stock informado", null);
        Product zeroStock = publishedProduct(owner, "Sin stock cero", 0);
        Product withoutOwner = publishedProduct(owner, "Sin duenio", 4);
        productRepository.saveAllAndFlush(
                List.of(visible, otherVendor, draft, deleted, withoutStock, zeroStock, withoutOwner));
        entityManager.createNativeQuery("update products set owner_account_id = null where id = :id")
                .setParameter("id", withoutOwner.getId())
                .executeUpdate();
        entityManager.clear();

        List<Product> result = productRepository
                .findPublished(ProductStage.PUBLISHED, 0, Pageable.unpaged())
                .getContent();

        assertThat(result).extracting(Product::getName)
                .containsExactlyInAnyOrder("Visible", "Otro vendedor", "Sin stock informado");
    }

    @SuppressWarnings("null")
    @Test
    void findPublishedByNameIgnoresCaseButKeepsAccentsSignificant() {
        UUID owner = UUID.randomUUID();
        Product sneakers = publishedProduct(owner, "Zapatillas Running", 3);
        Product coffee = publishedProduct(owner, "Café molido", 2);
        productRepository.saveAllAndFlush(List.of(sneakers, coffee));

        List<Product> byCase = productRepository
                .findPublishedByName(ProductStage.PUBLISHED, 0, "zapatillas running", Pageable.unpaged())
                .getContent();
        List<Product> byAccent = productRepository
                .findPublishedByName(ProductStage.PUBLISHED, 0, "cafe molido", Pageable.unpaged())
                .getContent();

        assertThat(byCase).extracting(Product::getName).containsExactly("Zapatillas Running");
        assertThat(byAccent).isEmpty();
    }

    @SuppressWarnings("null")
    @Test
    void findPublishedBySellerReturnsOnlyVisibleProductsOfThatSeller() {
        UUID seller = UUID.randomUUID();
        Product visible = publishedProduct(seller, "Visible", 3);
        Product withoutStock = publishedProduct(seller, "Sin stock informado", null);
        Product draft = product(seller,
                new ProductDetails("Borrador", null, new BigDecimal("10.00"), Currency.ARS, 3));
        Product deleted = publishedProduct(seller, "Borrado", 3);
        deleted.deleteLogically(Instant.now());
        Product zeroStock = publishedProduct(seller, "Sin stock cero", 0);
        Product otherSeller = publishedProduct(UUID.randomUUID(), "Otro vendedor", 8);
        productRepository.saveAllAndFlush(
                List.of(visible, withoutStock, draft, deleted, zeroStock, otherSeller));
        entityManager.clear();

        var page = productRepository.findPublishedBySeller(ProductStage.PUBLISHED, 0, seller, Pageable.unpaged());

        assertThat(page.getContent()).extracting(Product::getName)
                .containsExactlyInAnyOrder("Visible", "Sin stock informado");
        assertThat(page.getTotalElements()).isEqualTo(2);
    }

    @Test
    void findPublishedBySellerReturnsEmptyForUnknownSeller() {
        productRepository.saveAndFlush(publishedProduct(UUID.randomUUID(), "Visible", 3));
        entityManager.clear();

        var page = productRepository.findPublishedBySeller(ProductStage.PUBLISHED, 0, UUID.randomUUID(),
                Pageable.unpaged());

        assertThat(page.getContent()).isEmpty();
        assertThat(page.getTotalElements()).isZero();
    }

    @SuppressWarnings("null")
    @Test
    void findPublishedBySellerAndNameCombinesFiltersIgnoringCaseButKeepingAccents() {
        UUID seller = UUID.randomUUID();
        Product sneakers = publishedProduct(seller, "Zapatillas Running", 3);
        Product coffee = publishedProduct(seller, "Café molido", 2);
        Product otherSellerSneakers = publishedProduct(UUID.randomUUID(), "Zapatillas Urbanas", 4);
        productRepository.saveAllAndFlush(List.of(sneakers, coffee, otherSellerSneakers));
        entityManager.clear();

        var byCase = productRepository.findPublishedBySellerAndName(ProductStage.PUBLISHED, 0, seller,
                "zapatillas running", Pageable.unpaged());
        var byAccent = productRepository.findPublishedBySellerAndName(ProductStage.PUBLISHED, 0, seller,
                "cafe molido", Pageable.unpaged());
        var withoutAccentName = productRepository.findPublishedBySellerAndName(ProductStage.PUBLISHED, 0, seller,
                "ZAPATILLAS", Pageable.unpaged());

        assertThat(byCase.getContent()).extracting(Product::getName).containsExactly("Zapatillas Running");
        assertThat(byAccent.getContent()).isEmpty();
        assertThat(withoutAccentName.getContent()).extracting(Product::getName)
                .containsExactly("Zapatillas Running");
        assertThat(withoutAccentName.getTotalElements()).isEqualTo(1);
    }

    @SuppressWarnings("unchecked")
    @Test
    void findPublishedBySellerAndNameKeepsStableOrderAcrossPages() {
        UUID seller = UUID.randomUUID();
        Instant base = Instant.parse("2026-01-01T00:00:00Z");
        Product oldest = publishedProduct(seller, "Camiseta vieja", 1);
        Product tiedFirst = publishedProduct(seller, "Camiseta empate uno", 1);
        Product tiedSecond = publishedProduct(seller, "Camiseta empate dos", 1);
        Product newest = publishedProduct(seller, "Camiseta nueva", 1);
        productRepository.saveAllAndFlush(List.of(oldest, tiedFirst, tiedSecond, newest));
        setCreatedAt(oldest, base);
        setCreatedAt(tiedFirst, base.plusSeconds(10));
        setCreatedAt(tiedSecond, base.plusSeconds(10));
        setCreatedAt(newest, base.plusSeconds(20));
        entityManager.clear();

        List<Product> firstPage = productRepository
                .findPublishedBySellerAndName(ProductStage.PUBLISHED, 0, seller, "camiseta",
                        PageRequest.of(0, 2))
                .getContent();
        List<Product> secondPage = productRepository
                .findPublishedBySellerAndName(ProductStage.PUBLISHED, 0, seller, "camiseta",
                        PageRequest.of(1, 2))
                .getContent();

        List<Object> expectedOrder = entityManager.createNativeQuery("""
                select id from products
                where stage = 'published' and deleted_at is null and owner_account_id = :seller
                  and (stock is null or stock > 0)
                  and lower(name) like lower(concat('%', 'camiseta', '%'))
                order by created_at desc, id asc
                """).setParameter("seller", seller).getResultList();
        List<String> pagedOrder = Stream.concat(firstPage.stream(), secondPage.stream())
                .map(product -> product.getId().toString())
                .toList();

        assertThat(pagedOrder).containsExactlyElementsOf(expectedOrder.stream().map(Object::toString).toList());
        assertThat(firstPage).extracting(Product::getName).first().isEqualTo("Camiseta nueva");
        assertThat(secondPage).extracting(Product::getName).last().isEqualTo("Camiseta vieja");
    }

    @Test
    void findPublishedBySellerOrdersByCategoryOrderAcrossPagesWithUncategorizedLast() {
        UUID seller = UUID.randomUUID();
        Category zapatillas = categoryRepository.saveAndFlush(Category.create(seller, "Zapatillas", 1));
        Category accesorios = categoryRepository.saveAndFlush(Category.create(seller, "Accesorios", 2));
        Product zapatillaOld = publishedProduct(seller, "Zapatilla vieja", 1);
        zapatillaOld.assignCategory(zapatillas);
        Product zapatillaNew = publishedProduct(seller, "Zapatilla nueva", 1);
        zapatillaNew.assignCategory(zapatillas);
        Product accesorioOld = publishedProduct(seller, "Accesorio viejo", 1);
        accesorioOld.assignCategory(accesorios);
        Product accesorioNew = publishedProduct(seller, "Accesorio nuevo", 1);
        accesorioNew.assignCategory(accesorios);
        Product sinCategoriaOld = publishedProduct(seller, "Sin categoria viejo", 1);
        Product sinCategoriaNew = publishedProduct(seller, "Sin categoria nuevo", 1);
        productRepository.saveAllAndFlush(List.of(zapatillaOld, zapatillaNew, accesorioOld, accesorioNew,
                sinCategoriaOld, sinCategoriaNew));
        Instant base = Instant.parse("2026-01-01T00:00:00Z");
        setCreatedAt(zapatillaOld, base);
        setCreatedAt(zapatillaNew, base.plusSeconds(10));
        setCreatedAt(accesorioOld, base);
        setCreatedAt(accesorioNew, base.plusSeconds(10));
        setCreatedAt(sinCategoriaOld, base);
        setCreatedAt(sinCategoriaNew, base.plusSeconds(10));
        entityManager.clear();

        List<Product> firstPage = productRepository
                .findPublishedBySeller(ProductStage.PUBLISHED, 0, seller, PageRequest.of(0, 3))
                .getContent();
        List<Product> secondPage = productRepository
                .findPublishedBySeller(ProductStage.PUBLISHED, 0, seller, PageRequest.of(1, 3))
                .getContent();

        assertThat(firstPage).extracting(Product::getName)
                .containsExactly("Zapatilla nueva", "Zapatilla vieja", "Accesorio nuevo");
        assertThat(secondPage).extracting(Product::getName)
                .containsExactly("Accesorio viejo", "Sin categoria nuevo", "Sin categoria viejo");
    }

    @Test
    void findsImagesForSeveralProductsInOneCall() {
        Product first = publishedProduct(UUID.randomUUID(), "Primero", 1);
        Product second = publishedProduct(UUID.randomUUID(), "Segundo", 2);
        productRepository.saveAllAndFlush(List.of(first, second));
        productImageRepository.saveAllAndFlush(List.of(
                ProductImage.of(UUID.randomUUID(), first.getId(), "products/p/1", "image/png"),
                ProductImage.of(UUID.randomUUID(), second.getId(), "products/p/2", "image/jpeg")));

        List<ProductImage> images = productImageRepository
                .findByProductIdIn(List.of(first.getId(), second.getId()));
        List<ProductImage> missing = productImageRepository.findByProductIdIn(List.of(UUID.randomUUID()));

        assertThat(images).extracting(ProductImage::getObjectKey)
                .containsExactlyInAnyOrder("products/p/1", "products/p/2");
        assertThat(missing).isEmpty();
    }

    @Test
    void findPublishedExcludesDraftAndUnpublishedProducts() {
        UUID owner = UUID.randomUUID();
        Product draft = product(owner,
                new ProductDetails("Borrador nuevo", null, new BigDecimal("10.00"), Currency.ARS, 3));
        Product unpublished = publishedProduct(owner, "Despublicado", 3);
        unpublished.unpublish();
        productRepository.saveAllAndFlush(List.of(draft, unpublished));

        List<Product> result = productRepository
                .findPublished(ProductStage.PUBLISHED, 0, Pageable.unpaged())
                .getContent();

        assertThat(result).isEmpty();
    }

    @Test
    void schemaRejectsNegativeStockSoItCanNeverReachThePublicReading() {
        Product negative = product(UUID.randomUUID(),
                new ProductDetails("Stock negativo", null, new BigDecimal("10.00"), Currency.ARS, -1));
        negative.publish();

        assertThatThrownBy(() -> productRepository.saveAndFlush(negative))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @SuppressWarnings("unchecked")
    @Test
    void ordersByCreationDateDescendingWithStableIdTiebreakAcrossPages() {
        UUID owner = UUID.randomUUID();
        Instant base = Instant.parse("2026-01-01T00:00:00Z");
        Product oldest = publishedProduct(owner, "Mas viejo", 1);
        Product tiedFirst = publishedProduct(owner, "Empate uno", 1);
        Product tiedSecond = publishedProduct(owner, "Empate dos", 1);
        Product newest = publishedProduct(owner, "Mas nuevo", 1);
        productRepository.saveAllAndFlush(List.of(oldest, tiedFirst, tiedSecond, newest));
        setCreatedAt(oldest, base);
        setCreatedAt(tiedFirst, base.plusSeconds(10));
        setCreatedAt(tiedSecond, base.plusSeconds(10));
        setCreatedAt(newest, base.plusSeconds(20));
        entityManager.clear();

        Sort sort = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"));
        List<Product> firstPage = productRepository
                .findPublished(ProductStage.PUBLISHED, 0, PageRequest.of(0, 2, sort))
                .getContent();
        List<Product> secondPage = productRepository
                .findPublished(ProductStage.PUBLISHED, 0, PageRequest.of(1, 2, sort))
                .getContent();

        List<Object> expectedOrder = entityManager.createNativeQuery("""
                select id from products
                where stage = 'published' and deleted_at is null and owner_account_id is not null
                  and (stock is null or stock > 0)
                order by created_at desc, id asc
                """).getResultList();
        List<String> pagedOrder = Stream.concat(firstPage.stream(), secondPage.stream())
                .map(product -> product.getId().toString())
                .toList();

        assertThat(pagedOrder).containsExactlyElementsOf(expectedOrder.stream().map(Object::toString).toList());
        assertThat(firstPage).extracting(Product::getName).first().isEqualTo("Mas nuevo");
        assertThat(secondPage).extracting(Product::getName).last().isEqualTo("Mas viejo");
    }

    @Test
    void migrationAddsNullableDescriptionColumn() {
        Object[] column = (Object[]) entityManager.createNativeQuery("""
                select data_type, character_maximum_length, is_nullable
                from information_schema.columns
                where table_name = 'products' and column_name = 'description'
                """).getSingleResult();

        assertThat(column[0]).isEqualTo("character varying");
        assertThat(((Number) column[1]).intValue()).isEqualTo(1000);
        assertThat(column[2]).isEqualTo("YES");
    }

    @Test
    void persistsAndRetrievesDescription() {
        Product product = product(UUID.randomUUID(),
                new ProductDetails("Café", "  Café de tueste medio  ", new BigDecimal("10.00"), Currency.ARS, 3));
        productRepository.saveAndFlush(product);
        entityManager.clear();

        Product reloaded = productRepository.findById(product.getId()).orElseThrow();

        assertThat(reloaded.getDescription()).isEqualTo("Café de tueste medio");
    }

    @Test
    void existsByPublicIdReturnsTrueForExistingAndFalseForMissing() {
        Product product = product(UUID.randomUUID(),
                new ProductDetails("Zapatillas", null, new BigDecimal("10.00"), Currency.ARS, 3));
        productRepository.saveAndFlush(product);
        entityManager.clear();

        assertThat(productRepository.existsByPublicId(product.getPublicId())).isTrue();
        assertThat(productRepository.existsByPublicId("zzzzzzzzzzzz")).isFalse();
    }

    @Test
    void rejectsTwoProductsWithTheSamePublicIdAtDatabaseLevel() {
        UUID owner = UUID.randomUUID();
        Product first = Product.openNew(owner,
                new ProductDetails("Primero", null, new BigDecimal("10.00"), Currency.ARS, 3),
                "ABCdef123456", "primero");
        Product second = Product.openNew(owner,
                new ProductDetails("Segundo", null, new BigDecimal("20.00"), Currency.ARS, 3),
                "ABCdef123456", "segundo");
        productRepository.saveAndFlush(first);

        assertThatThrownBy(() -> productRepository.saveAndFlush(second))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void findPublicByPublicIdReturnsPublishedProductWithPositiveStock() {
        Product visible = publishedProductWithDescription(UUID.randomUUID(), "Visible", 3, "Descripción");
        productRepository.saveAndFlush(visible);
        entityManager.clear();

        assertThat(productRepository.findPublicByPublicId(visible.getPublicId(), ProductStage.PUBLISHED, 0))
                .isPresent()
                .get()
                .extracting(Product::getDescription)
                .isEqualTo("Descripción");
    }

    @Test
    void findPublicByPublicIdReturnsPublishedProductWithoutStockInformation() {
        Product withoutStock = publishedProduct(UUID.randomUUID(), "Sin stock informado", null);
        productRepository.saveAndFlush(withoutStock);
        entityManager.clear();

        assertThat(productRepository.findPublicByPublicId(withoutStock.getPublicId(), ProductStage.PUBLISHED, 0))
                .isPresent();
    }

    @Test
    void findPublicByPublicIdHidesDraftUnpublishedDeletedOwnerlessAndZeroStock() {
        UUID owner = UUID.randomUUID();
        Product draft = product(owner,
                new ProductDetails("Borrador", null, new BigDecimal("10.00"), Currency.ARS, 3));
        Product unpublished = publishedProduct(owner, "Despublicado", 3);
        unpublished.unpublish();
        Product deleted = publishedProduct(owner, "Borrado", 3);
        deleted.deleteLogically(Instant.now());
        Product ownerless = publishedProduct(owner, "Sin dueño", 3);
        Product zeroStock = publishedProduct(owner, "Sin stock cero", 0);
        productRepository.saveAllAndFlush(List.of(draft, unpublished, deleted, ownerless, zeroStock));
        entityManager.createNativeQuery("update products set owner_account_id = null where id = :id")
                .setParameter("id", ownerless.getId())
                .executeUpdate();
        entityManager.clear();

        assertThat(productRepository.findPublicByPublicId(draft.getPublicId(), ProductStage.PUBLISHED, 0))
                .isEmpty();
        assertThat(productRepository.findPublicByPublicId(unpublished.getPublicId(), ProductStage.PUBLISHED, 0))
                .isEmpty();
        assertThat(productRepository.findPublicByPublicId(deleted.getPublicId(), ProductStage.PUBLISHED, 0))
                .isEmpty();
        assertThat(productRepository.findPublicByPublicId(ownerless.getPublicId(), ProductStage.PUBLISHED, 0))
                .isEmpty();
        assertThat(productRepository.findPublicByPublicId(zeroStock.getPublicId(), ProductStage.PUBLISHED, 0))
                .isEmpty();
        assertThat(productRepository.findPublicByPublicId("zzzzzzzzzzzz", ProductStage.PUBLISHED, 0)).isEmpty();
    }

    @SuppressWarnings("unchecked")
    @Test
    void migrationCreatesStockReservationsTableWithExpectedColumns() {
        List<Object[]> columns = entityManager.createNativeQuery("""
                select column_name, is_nullable
                from information_schema.columns
                where table_name = 'stock_reservations'
                """).getResultList();
        Map<String, String> nullability = new HashMap<>();
        columns.forEach(column -> nullability.put((String) column[0], (String) column[1]));

        assertThat(nullability).containsKeys("order_id", "event_id", "status", "reason",
                "reserved_at", "rejected_at", "created_at", "updated_at");
        assertThat(nullability.get("order_id")).isEqualTo("NO");
        assertThat(nullability.get("status")).isEqualTo("NO");
        assertThat(nullability.get("event_id")).isEqualTo("YES");
        assertThat(nullability.get("reason")).isEqualTo("YES");
    }

    @Test
    void persistsAndFindsReservedStockReservation() {
        UUID orderId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        Instant reservedAt = Instant.parse("2026-11-25T12:00:00Z");
        stockReservationRepository.saveAndFlush(StockReservation.reserved(eventId, orderId, reservedAt));
        entityManager.clear();

        StockReservation reloaded = stockReservationRepository.findById(orderId).orElseThrow();

        assertThat(reloaded.getStatus()).isEqualTo(ReservationStatus.RESERVED);
        assertThat(reloaded.getEventId()).isEqualTo(eventId);
        assertThat(reloaded.getReason()).isNull();
        assertThat(reloaded.getReservedAt()).isEqualTo(reservedAt);
        assertThat(reloaded.getRejectedAt()).isNull();
    }

    @Test
    void persistsAndFindsRejectedStockReservation() {
        UUID orderId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        Instant rejectedAt = Instant.parse("2026-11-25T12:00:00Z");
        stockReservationRepository.saveAndFlush(
                StockReservation.rejected(eventId, orderId, RejectionReason.OUT_OF_STOCK, rejectedAt));
        entityManager.clear();

        StockReservation reloaded = stockReservationRepository.findById(orderId).orElseThrow();

        assertThat(reloaded.getStatus()).isEqualTo(ReservationStatus.REJECTED);
        assertThat(reloaded.getReason()).isEqualTo(RejectionReason.OUT_OF_STOCK);
        assertThat(reloaded.getRejectedAt()).isEqualTo(rejectedAt);
        assertThat(reloaded.getReservedAt()).isNull();
    }

    @Test
    void rejectsTwoReservationsForTheSameOrder() {
        UUID orderId = UUID.randomUUID();
        stockReservationRepository.saveAndFlush(
                StockReservation.reserved(UUID.randomUUID(), orderId, Instant.now()));
        entityManager.clear();

        assertThatThrownBy(() -> stockReservationRepository.saveAndFlush(
                StockReservation.reserved(UUID.randomUUID(), orderId, Instant.now())))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void rejectsReservedReservationWithReasonAtDatabaseLevel() {
        assertThatThrownBy(() -> entityManager.createNativeQuery("""
                insert into stock_reservations (order_id, status, reason, reserved_at)
                values (:orderId, 'RESERVED', 'OUT_OF_STOCK', NOW())
                """).setParameter("orderId", UUID.randomUUID()).executeUpdate())
                .isInstanceOf(PersistenceException.class);
    }

    @Test
    void rejectsRejectedReservationWithoutReasonAtDatabaseLevel() {
        assertThatThrownBy(() -> entityManager.createNativeQuery("""
                insert into stock_reservations (order_id, status, rejected_at)
                values (:orderId, 'REJECTED', NOW())
                """).setParameter("orderId", UUID.randomUUID()).executeUpdate())
                .isInstanceOf(PersistenceException.class);
    }

    @SuppressWarnings("null")
    @Test
    void panelQueriesReturnProductsWithAndWithoutCategory() {
        UUID owner = UUID.randomUUID();
        Category category = categoryRepository.saveAndFlush(Category.create(owner, "Calzado"));
        Product withCategory = product(owner,
                new ProductDetails("Con categoria", null, new BigDecimal("10.00"), Currency.ARS, 2));
        withCategory.assignCategory(category);
        Product withoutCategory = product(owner,
                new ProductDetails("Sin categoria", null, new BigDecimal("20.00"), Currency.ARS, 1));
        productRepository.saveAllAndFlush(List.of(withCategory, withoutCategory));
        entityManager.clear();

        List<Product> panel = productRepository
                .findByOwnerAccountIdAndDeletedAtIsNull(owner, Pageable.unpaged())
                .getContent();

        assertThat(panel).extracting(Product::getName)
                .containsExactlyInAnyOrder("Con categoria", "Sin categoria");
        Product loadedWithCategory = panel.stream()
                .filter(product -> product.getName().equals("Con categoria"))
                .findFirst()
                .orElseThrow();
        assertThat(loadedWithCategory.getCategory()).isNotNull();
        assertThat(loadedWithCategory.getCategory().getId()).isEqualTo(category.getId());
        assertThat(loadedWithCategory.getCategory().getName()).isEqualTo("Calzado");
        assertThat(loadedWithCategory.getPublicId()).matches("^[0-9A-Za-z]{12}$");
        assertThat(loadedWithCategory.getSlug()).isEqualTo("producto");
        Product loadedWithoutCategory = panel.stream()
                .filter(product -> product.getName().equals("Sin categoria"))
                .findFirst()
                .orElseThrow();
        assertThat(loadedWithoutCategory.getCategory()).isNull();

        Product byId = productRepository
                .findByIdAndOwnerAccountIdAndDeletedAtIsNull(withCategory.getId(), owner)
                .orElseThrow();
        assertThat(byId.getCategory()).isNotNull();
        assertThat(byId.getCategory().getName()).isEqualTo("Calzado");
    }

    @SuppressWarnings("null")
    @Test
    void publicQueriesReturnProductsWithAndWithoutCategory() {
        UUID owner = UUID.randomUUID();
        Category category = categoryRepository.saveAndFlush(Category.create(owner, "Calzado"));
        Product visibleWithCategory = publishedProduct(owner, "Con categoria", 3);
        visibleWithCategory.assignCategory(category);
        Product visibleWithoutCategory = publishedProduct(owner, "Sin categoria", 3);
        Product draftWithCategory = product(owner,
                new ProductDetails("Borrador", null, new BigDecimal("10.00"), Currency.ARS, 3));
        draftWithCategory.assignCategory(category);
        productRepository.saveAllAndFlush(List.of(visibleWithCategory, visibleWithoutCategory, draftWithCategory));
        entityManager.clear();

        List<Product> published = productRepository
                .findPublished(ProductStage.PUBLISHED, 0, Pageable.unpaged())
                .getContent();

        assertThat(published).extracting(Product::getName)
                .containsExactlyInAnyOrder("Con categoria", "Sin categoria");
        Product loadedWithCategory = published.stream()
                .filter(product -> product.getName().equals("Con categoria"))
                .findFirst()
                .orElseThrow();
        assertThat(loadedWithCategory.getCategory()).isNotNull();
        assertThat(loadedWithCategory.getCategory().getId()).isEqualTo(category.getId());
        assertThat(loadedWithCategory.getCategory().getName()).isEqualTo("Calzado");
        Product loadedWithoutCategory = published.stream()
                .filter(product -> product.getName().equals("Sin categoria"))
                .findFirst()
                .orElseThrow();
        assertThat(loadedWithoutCategory.getCategory()).isNull();

        Product publicDetailWithCategory = productRepository
                .findPublicByPublicId(visibleWithCategory.getPublicId(), ProductStage.PUBLISHED, 0)
                .orElseThrow();
        assertThat(publicDetailWithCategory.getCategory()).isNotNull();
        assertThat(publicDetailWithCategory.getCategory().getName()).isEqualTo("Calzado");
        Product publicDetailWithoutCategory = productRepository
                .findPublicByPublicId(visibleWithoutCategory.getPublicId(), ProductStage.PUBLISHED, 0)
                .orElseThrow();
        assertThat(publicDetailWithoutCategory.getCategory()).isNull();
    }

    @Test
    void findByIdForUpdateReturnsTheProductInsideATransaction() {
        Product product = publishedProduct(UUID.randomUUID(), "Bloqueado", 4);
        productRepository.saveAndFlush(product);
        entityManager.clear();

        Product locked = productRepository.findByIdForUpdate(product.getId()).orElseThrow();

        assertThat(locked.getName()).isEqualTo("Bloqueado");
        assertThat(locked.getStock()).isEqualTo(4);
    }

    private static Product product(UUID owner, ProductDetails details) {
        return Product.openNew(owner, details, nextPublicId(), "producto");
    }

    private static String nextPublicId() {
        return String.format("%012d", PUBLIC_ID_SEQUENCE.incrementAndGet());
    }

    private static Product publishedProductWithDescription(UUID owner, String name, Integer stock,
            String description) {
        Product product = product(owner,
                new ProductDetails(name, description, new BigDecimal("10.00"), Currency.ARS, stock));
        product.publish();
        return product;
    }

    private void setCreatedAt(Product product, Instant createdAt) {
        entityManager.createNativeQuery("update products set created_at = :createdAt where id = :id")
                .setParameter("createdAt", createdAt)
                .setParameter("id", product.getId())
                .executeUpdate();
    }

    private static Product publishedProduct(UUID owner, String name, Integer stock) {
        Product product = product(owner,
                new ProductDetails(name, null, new BigDecimal("10.00"), Currency.ARS, stock));
        product.publish();
        return product;
    }
}
