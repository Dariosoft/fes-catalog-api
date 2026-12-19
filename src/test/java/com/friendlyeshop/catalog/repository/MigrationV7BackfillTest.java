package com.friendlyeshop.catalog.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class MigrationV7BackfillTest {

    private static final String BASE62_PUBLIC_ID = "^[0-9A-Za-z]{12}$";

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @BeforeEach
    void resetSchema() throws SQLException {
        try (Connection connection = openConnection(); Statement statement = connection.createStatement()) {
            statement.execute("drop schema public cascade");
            statement.execute("create schema public");
        }
    }

    @Test
    void backfillsAllProductStatesAndConservesData() throws SQLException {
        migrateTo("6");
        UUID owner = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        ProductSeed draft = new ProductSeed(UUID.randomUUID(), owner, "Zapatillas Running",
                new BigDecimal("10.00"), "ARS", 5, "draft", null, "Descripcion", categoryId);
        ProductSeed published = new ProductSeed(UUID.randomUUID(), owner, "Café molido 500 g",
                new BigDecimal("1234.50"), "USD", 7, "published", null, "Tueste medio", null);
        ProductSeed deleted = new ProductSeed(UUID.randomUUID(), owner, "Producto Eliminado",
                new BigDecimal("1.00"), "ARS", 0, "published", Instant.parse("2026-10-01T12:00:00Z"), null, null);
        ProductSeed ownerless = new ProductSeed(UUID.randomUUID(), null, "Ñandú & Cía!!",
                new BigDecimal("2.00"), "ARS", null, "draft", null, null, null);
        ProductSeed symbolsOnly = new ProductSeed(UUID.randomUUID(), owner, "!!!",
                new BigDecimal("3.00"), "ARS", 1, "draft", null, null, null);
        ProductSeed duplicateName = new ProductSeed(UUID.randomUUID(), owner, "Zapatillas Running",
                new BigDecimal("4.00"), "ARS", 2, "draft", null, null, null);
        List<ProductSeed> seeds = List.of(draft, published, deleted, ownerless, symbolsOnly, duplicateName);
        try (Connection connection = openConnection()) {
            insertCategory(connection, categoryId, owner);
            for (ProductSeed seed : seeds) {
                insertProductAtV6(connection, seed);
            }
            insertProductImage(connection, published.id());
        }

        migrateTo("7");

        try (Connection connection = openConnection()) {
            Map<UUID, BackfilledRow> rows = loadBackfilledRows(connection);
            assertThat(rows).hasSize(seeds.size());
            assertThat(rows.values()).allSatisfy(row -> {
                assertThat(row.publicId()).matches(BASE62_PUBLIC_ID);
                assertThat(row.slug()).isNotBlank();
            });
            assertThat(rows.values().stream().map(BackfilledRow::publicId).distinct().count())
                    .isEqualTo(seeds.size());

            assertThat(rows.get(draft.id()).slug()).isEqualTo("zapatillas-running");
            assertThat(rows.get(published.id()).slug()).isEqualTo("cafe-molido-500-g");
            assertThat(rows.get(deleted.id()).slug()).isEqualTo("producto-eliminado");
            assertThat(rows.get(ownerless.id()).slug()).isEqualTo("nandu-cia");
            assertThat(rows.get(symbolsOnly.id()).slug()).isEqualTo("producto");
            assertThat(rows.get(duplicateName.id()).slug()).isEqualTo("zapatillas-running");

            assertConserved(draft, rows.get(draft.id()));
            assertConserved(published, rows.get(published.id()));
            assertConserved(deleted, rows.get(deleted.id()));
            assertConserved(ownerless, rows.get(ownerless.id()));
            assertThat(countProductImages(connection, published.id())).isEqualTo(1);
        }
    }

    @Test
    void enforcesFormatUniquenessAndNonEmptySlugWhileAllowingRepeatedSlugs() throws SQLException {
        migrateTo("7");
        UUID owner = UUID.randomUUID();
        try (Connection connection = openConnection()) {
            insertProductWithIdentity(connection, new IdentitySeed(UUID.randomUUID(), owner, "Primero",
                    "aaaaaaaaaaaa", "slug-compartido"));
            insertProductWithIdentity(connection, new IdentitySeed(UUID.randomUUID(), owner, "Segundo",
                    "bbbbbbbbbbbb", "slug-compartido"));

            assertThatThrownBy(() -> insertProductWithIdentity(connection, new IdentitySeed(UUID.randomUUID(),
                    owner, "Corto", "short", "slug-valido")))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> insertProductWithIdentity(connection, new IdentitySeed(UUID.randomUUID(),
                    owner, "Caracter raro", "abc_defghijk", "slug-valido")))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> insertProductWithIdentity(connection, new IdentitySeed(UUID.randomUUID(),
                    owner, "Duplicado", "aaaaaaaaaaaa", "otro-slug")))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> insertProductWithIdentity(connection, new IdentitySeed(UUID.randomUUID(),
                    owner, "Slug vacio", "cccccccccccc", "")))
                    .isInstanceOf(SQLException.class);

            assertThat(countRowsWithSlug(connection, "slug-compartido")).isEqualTo(2);
        }
    }

    private Connection openConnection() throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    private void migrateTo(String target) {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .load()
                .migrate();
    }

    private void insertCategory(Connection connection, UUID categoryId, UUID owner) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                insert into categories (id, owner_account_id, name, sort_order, created_at, updated_at)
                values (?, ?, ?, 1, NOW(), NOW())
                """)) {
            statement.setObject(1, categoryId);
            statement.setObject(2, owner);
            statement.setString(3, "Calzado");
            statement.executeUpdate();
        }
    }

    private void insertProductAtV6(Connection connection, ProductSeed seed) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                insert into products (id, owner_account_id, name, price, currency, stock, stage, deleted_at,
                    description, category_id, version, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, NOW(), NOW())
                """)) {
            statement.setObject(1, seed.id());
            statement.setObject(2, seed.ownerAccountId());
            statement.setString(3, seed.name());
            statement.setBigDecimal(4, seed.price());
            statement.setString(5, seed.currency());
            statement.setObject(6, seed.stock());
            statement.setString(7, seed.stage());
            statement.setTimestamp(8, seed.deletedAt() == null ? null : Timestamp.from(seed.deletedAt()));
            statement.setString(9, seed.description());
            statement.setObject(10, seed.categoryId());
            statement.executeUpdate();
        }
    }

    private void insertProductWithIdentity(Connection connection, IdentitySeed seed) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                insert into products (id, owner_account_id, name, price, currency, stock, stage, description,
                    version, created_at, updated_at, public_id, slug)
                values (?, ?, ?, 10.00, 'ARS', 1, 'draft', null, 0, NOW(), NOW(), ?, ?)
                """)) {
            statement.setObject(1, seed.id());
            statement.setObject(2, seed.ownerAccountId());
            statement.setString(3, seed.name());
            statement.setString(4, seed.publicId());
            statement.setString(5, seed.slug());
            statement.executeUpdate();
        }
    }

    private void insertProductImage(Connection connection, UUID productId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                insert into product_images (id, product_id, object_key, content_type, created_at)
                values (?, ?, 'products/x/y', 'image/png', NOW())
                """)) {
            statement.setObject(1, UUID.randomUUID());
            statement.setObject(2, productId);
            statement.executeUpdate();
        }
    }

    private Map<UUID, BackfilledRow> loadBackfilledRows(Connection connection) throws SQLException {
        Map<UUID, BackfilledRow> rows = new HashMap<>();
        try (PreparedStatement statement = connection.prepareStatement("""
                select id, owner_account_id, name, price, currency, stock, stage, deleted_at, description,
                    category_id, public_id, slug
                from products
                """);
                ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                UUID id = result.getObject("id", UUID.class);
                Timestamp deletedAt = result.getTimestamp("deleted_at");
                rows.put(id, new BackfilledRow(
                        result.getObject("owner_account_id", UUID.class),
                        result.getString("name"),
                        result.getBigDecimal("price"),
                        result.getString("currency"),
                        (Integer) result.getObject("stock"),
                        result.getString("stage"),
                        deletedAt == null ? null : deletedAt.toInstant(),
                        result.getString("description"),
                        result.getObject("category_id", UUID.class),
                        result.getString("public_id"),
                        result.getString("slug")));
            }
        }
        return rows;
    }

    private void assertConserved(ProductSeed seed, BackfilledRow row) {
        assertThat(row.ownerAccountId()).isEqualTo(seed.ownerAccountId());
        assertThat(row.name()).isEqualTo(seed.name());
        assertThat(row.price()).isEqualByComparingTo(seed.price());
        assertThat(row.currency()).isEqualTo(seed.currency());
        assertThat(row.stock()).isEqualTo(seed.stock());
        assertThat(row.stage()).isEqualTo(seed.stage());
        assertThat(row.deletedAt()).isEqualTo(seed.deletedAt());
        assertThat(row.description()).isEqualTo(seed.description());
        assertThat(row.categoryId()).isEqualTo(seed.categoryId());
    }

    private int countProductImages(Connection connection, UUID productId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "select count(*) from product_images where product_id = ?")) {
            statement.setObject(1, productId);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getInt(1);
            }
        }
    }

    private int countRowsWithSlug(Connection connection, String slug) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "select count(*) from products where slug = ?")) {
            statement.setString(1, slug);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getInt(1);
            }
        }
    }

    private record ProductSeed(UUID id, UUID ownerAccountId, String name, BigDecimal price, String currency,
            Integer stock, String stage, Instant deletedAt, String description, UUID categoryId) {
    }

    private record IdentitySeed(UUID id, UUID ownerAccountId, String name, String publicId, String slug) {
    }

    private record BackfilledRow(UUID ownerAccountId, String name, BigDecimal price, String currency, Integer stock,
            String stage, Instant deletedAt, String description, UUID categoryId, String publicId, String slug) {
    }
}
