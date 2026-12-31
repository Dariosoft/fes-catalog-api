package com.friendlyeshop.catalog.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class MigrationV8StockAdjustmentsTest {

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
    void appliesV1ToV8AndCreatesBothAdjustmentTablesAndIndex() throws SQLException {
        migrateToLatest();

        try (Connection connection = openConnection()) {
            assertThat(tableExists(connection, "stock_adjustments")).isTrue();
            assertThat(tableExists(connection, "stock_adjustment_items")).isTrue();
            assertThat(indexExists(connection, "stock_adjustments_order_id_idx")).isTrue();
            assertThat(appliedMigrationCount(connection)).isEqualTo(8);
        }
    }

    @Test
    void enforcesAdjustmentStatusAndReasonCoherence() throws SQLException {
        migrateToLatest();

        try (Connection connection = openConnection()) {
            assertThatThrownBy(() -> insertAdjustment(connection, UUID.randomUUID(), "REJECTED", null))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> insertAdjustment(connection, UUID.randomUUID(), "APPLIED", "OUT_OF_STOCK"))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> insertAdjustment(connection, UUID.randomUUID(), "REJECTED", "UNKNOWN"))
                    .isInstanceOf(SQLException.class);
            insertAdjustment(connection, UUID.randomUUID(), "APPLIED", null);
            insertAdjustment(connection, UUID.randomUUID(), "REJECTED", "OUT_OF_STOCK");
        }
    }

    @Test
    void enforcesCommandIdPrimaryKeyAndItemOutcomeCoherence() throws SQLException {
        migrateToLatest();
        UUID commandId = UUID.randomUUID();

        try (Connection connection = openConnection()) {
            insertAdjustment(connection, commandId, "APPLIED", null);
            assertThatThrownBy(() -> insertAdjustment(connection, commandId, "APPLIED", null))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> insertItem(connection, commandId, UUID.randomUUID(), "APPLIED", "OUT_OF_STOCK"))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> insertItem(connection, commandId, UUID.randomUUID(), "REJECTED", null))
                    .isInstanceOf(SQLException.class);

            UUID productId = UUID.randomUUID();
            insertItem(connection, commandId, productId, "APPLIED", null);
            assertThatThrownBy(() -> insertItem(connection, commandId, productId, "REJECTED", "OUT_OF_STOCK"))
                    .isInstanceOf(SQLException.class);
        }
    }

    private Connection openConnection() throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    private void migrateToLatest() {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    private boolean tableExists(Connection connection, String table) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "select count(*) from information_schema.tables where table_schema = 'public' and table_name = ?")) {
            statement.setString(1, table);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getInt(1) == 1;
            }
        }
    }

    private boolean indexExists(Connection connection, String index) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "select count(*) from pg_indexes where schemaname = 'public' and indexname = ?")) {
            statement.setString(1, index);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getInt(1) == 1;
            }
        }
    }

    private int appliedMigrationCount(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery(
                        "select count(*) from flyway_schema_history where success = true")) {
            result.next();
            return result.getInt(1);
        }
    }

    private void insertAdjustment(Connection connection, UUID commandId, String status, String reason)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                insert into stock_adjustments (command_id, order_id, status, reason, processed_at)
                values (?, ?, ?, ?, ?)
                """)) {
            statement.setObject(1, commandId);
            statement.setObject(2, UUID.randomUUID());
            statement.setString(3, status);
            statement.setString(4, reason);
            statement.setTimestamp(5, Timestamp.from(Instant.now()));
            statement.executeUpdate();
        }
    }

    private void insertItem(Connection connection, UUID commandId, UUID productId, String outcome, String reason)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                insert into stock_adjustment_items (command_id, product_id, delta, outcome, reason)
                values (?, ?, 1, ?, ?)
                """)) {
            statement.setObject(1, commandId);
            statement.setObject(2, productId);
            statement.setString(3, outcome);
            statement.setString(4, reason);
            statement.executeUpdate();
        }
    }
}
