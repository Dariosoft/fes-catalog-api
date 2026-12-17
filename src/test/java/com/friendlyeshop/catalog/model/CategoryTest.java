package com.friendlyeshop.catalog.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CategoryTest {

    private static final UUID OWNER = UUID.randomUUID();

    @Test
    void createsCategoryWithGeneratedIdOwnerNameAndDefaultOrder() {
        Category category = Category.create(OWNER, "Zapatillas");

        assertThat(category.getId()).isNotNull();
        assertThat(category.getOwnerAccountId()).isEqualTo(OWNER);
        assertThat(category.getName()).isEqualTo("Zapatillas");
        assertThat(category.getSortOrder()).isEqualTo(1);
    }

    @Test
    void createsCategoryWithExplicitOrderAndChangesIt() {
        Category category = Category.create(OWNER, "Zapatillas", 3);

        assertThat(category.getSortOrder()).isEqualTo(3);

        category.changeSortOrder(5);

        assertThat(category.getSortOrder()).isEqualTo(5);
    }

    @Test
    void renamesCategoryKeepingIdentityAndOwner() {
        Category category = Category.create(OWNER, "Zapatillas");

        category.rename("Calzado");

        assertThat(category.getName()).isEqualTo("Calzado");
        assertThat(category.getId()).isNotNull();
        assertThat(category.getOwnerAccountId()).isEqualTo(OWNER);
    }

    @Test
    void belongsToMatchesOwner() {
        Category category = Category.create(OWNER, "Zapatillas");

        assertThat(category.belongsTo(OWNER)).isTrue();
        assertThat(category.belongsTo(UUID.randomUUID())).isFalse();
        assertThat(category.belongsTo(null)).isFalse();
    }

    @Test
    void timestampsAreSetOnCreateAndUpdate() {
        Category category = Category.create(OWNER, "Zapatillas");

        category.onCreate();
        Instant createdAt = category.getCreatedAt();

        assertThat(createdAt).isNotNull();
        assertThat(category.getUpdatedAt()).isEqualTo(createdAt);

        category.onUpdate();

        assertThat(category.getUpdatedAt()).isAfterOrEqualTo(createdAt);
    }
}
