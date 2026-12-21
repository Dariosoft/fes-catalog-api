package com.friendlyeshop.catalog.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.friendlyeshop.catalog.model.Category;
import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.model.dto.in.ProductDetails;
import com.friendlyeshop.catalog.model.enums.Currency;
import com.friendlyeshop.catalog.model.enums.ProductStage;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Testcontainers
class CategoryRepositoryIntegrationTest {

    private static final AtomicInteger PUBLIC_ID_SEQUENCE = new AtomicInteger();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    void persistsAndListsCategoriesByOwnerOrderedBySortOrderThenName() {
        UUID owner = UUID.randomUUID();
        categoryRepository.saveAllAndFlush(List.of(
                Category.create(owner, "Zapatillas", 2),
                Category.create(owner, "Accesorios", 1),
                Category.create(owner, "Otros", 2),
                Category.create(UUID.randomUUID(), "Ajeno", 1)));
        entityManager.clear();

        List<Category> categories = categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(owner);

        assertThat(categories).extracting(Category::getName).containsExactly("Accesorios", "Otros", "Zapatillas");
        assertThat(categories).allSatisfy(category -> {
            assertThat(category.getId()).isNotNull();
            assertThat(category.getCreatedAt()).isNotNull();
            assertThat(category.getUpdatedAt()).isNotNull();
        });
    }

    @Test
    void persistsCategoryColorsAndEnabledFlags() {
        UUID owner = UUID.randomUUID();
        Category category = Category.create(owner, "Zapatillas", 1);
        category.updateColors("#ffffff", "#123456", false, true);

        Category saved = categoryRepository.saveAndFlush(category);
        entityManager.clear();

        Category reloaded = categoryRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getBackgroundColor()).isEqualTo("#ffffff");
        assertThat(reloaded.getBorderColor()).isEqualTo("#123456");
        assertThat(reloaded.isBackgroundColorEnabled()).isFalse();
        assertThat(reloaded.isBorderColorEnabled()).isTrue();
    }

    @Test
    void findsCategoryByIdScopedToOwner() {
        UUID owner = UUID.randomUUID();
        Category category = categoryRepository.saveAndFlush(Category.create(owner, "Zapatillas"));

        assertThat(categoryRepository.findByIdAndOwnerAccountId(category.getId(), owner)).isPresent();
        assertThat(categoryRepository.findByIdAndOwnerAccountId(category.getId(), UUID.randomUUID())).isEmpty();
    }

    @Test
    void findsCategoryByNameIgnoringCaseAndIsolatesAccounts() {
        UUID owner = UUID.randomUUID();
        UUID otherOwner = UUID.randomUUID();
        Category own = categoryRepository.saveAndFlush(Category.create(owner, "Zapatillas"));
        Category other = categoryRepository.saveAndFlush(Category.create(otherOwner, "Calzado"));

        assertThat(categoryRepository.findByOwnerAccountIdAndNameIgnoreCase(owner, "zapatillas"))
                .containsSame(own);
        assertThat(categoryRepository.findByOwnerAccountIdAndNameIgnoreCase(owner, "ZAPATILLAS"))
                .containsSame(own);
        assertThat(categoryRepository.findByOwnerAccountIdAndNameIgnoreCase(owner, "Calzado")).isEmpty();
        assertThat(categoryRepository.findByOwnerAccountIdAndNameIgnoreCase(otherOwner, "Calzado"))
                .containsSame(other);
    }

    @Test
    void rejectsDuplicateCategoryNameIgnoringCaseWithinTheSameAccount() {
        UUID owner = UUID.randomUUID();
        categoryRepository.saveAndFlush(Category.create(owner, "Zapatillas"));

        assertThatThrownBy(() -> categoryRepository.saveAndFlush(Category.create(owner, "zapatillas")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void allowsTheSameCategoryNameInDifferentAccounts() {
        categoryRepository.saveAndFlush(Category.create(UUID.randomUUID(), "Zapatillas"));
        Category other = Category.create(UUID.randomUUID(), "Zapatillas");

        assertThat(categoryRepository.saveAndFlush(other).getId()).isNotNull();
    }

    @Test
    void clearCategoryLeavesProductsWithoutCategoryAndPreservesOtherColumns() {
        UUID owner = UUID.randomUUID();
        Category category = categoryRepository.saveAndFlush(Category.create(owner, "Zapatillas"));
        Product first = product(owner,
                new ProductDetails("Primero", "Descripción", new BigDecimal("10.00"), Currency.ARS, 3));
        first.publish();
        first.assignCategory(category);
        Product second = product(owner,
                new ProductDetails("Segundo", null, new BigDecimal("20.00"), Currency.USD, 5));
        second.assignCategory(category);
        Product untouched = product(owner,
                new ProductDetails("Sin categoria", null, new BigDecimal("30.00"), Currency.ARS, 1));
        productRepository.saveAllAndFlush(List.of(first, second, untouched));
        entityManager.clear();

        int cleared = productRepository.clearCategory(category.getId());
        entityManager.clear();

        assertThat(cleared).isEqualTo(2);
        Product reloadedFirst = productRepository.findById(first.getId()).orElseThrow();
        assertThat(reloadedFirst.getCategory()).isNull();
        assertThat(reloadedFirst.getName()).isEqualTo("Primero");
        assertThat(reloadedFirst.getDescription()).isEqualTo("Descripción");
        assertThat(reloadedFirst.getPrice()).isEqualByComparingTo("10.00");
        assertThat(reloadedFirst.getCurrency()).isEqualTo(Currency.ARS);
        assertThat(reloadedFirst.getStock()).isEqualTo(3);
        assertThat(reloadedFirst.getStage()).isEqualTo(ProductStage.PUBLISHED);
        assertThat(reloadedFirst.getDeletedAt()).isNull();
        Product reloadedSecond = productRepository.findById(second.getId()).orElseThrow();
        assertThat(reloadedSecond.getCategory()).isNull();
        assertThat(reloadedSecond.getName()).isEqualTo("Segundo");
        Product reloadedUntouched = productRepository.findById(untouched.getId()).orElseThrow();
        assertThat(reloadedUntouched.getCategory()).isNull();
        assertThat(reloadedUntouched.getDeletedAt()).isNull();
    }

    @Test
    void clearCategoryKeepsDeletedAtWhenClearingCategory() {
        UUID owner = UUID.randomUUID();
        Category category = categoryRepository.saveAndFlush(Category.create(owner, "Zapatillas"));
        Product product = product(owner,
                new ProductDetails("Borrado", null, new BigDecimal("10.00"), Currency.ARS, 1));
        Instant deletedAt = Instant.parse("2026-10-01T12:00:00Z");
        product.assignCategory(category);
        product.deleteLogically(deletedAt);
        productRepository.saveAndFlush(product);
        entityManager.clear();

        productRepository.clearCategory(category.getId());
        entityManager.clear();

        Product reloaded = productRepository.findById(product.getId()).orElseThrow();
        assertThat(reloaded.getCategory()).isNull();
        assertThat(reloaded.getDeletedAt()).isEqualTo(deletedAt);
    }

    private static Product product(UUID owner, ProductDetails details) {
        String publicId = String.format("%012d", PUBLIC_ID_SEQUENCE.incrementAndGet());
        return Product.openNew(owner, details, publicId, "producto");
    }
}
