package com.friendlyeshop.catalog.model.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.friendlyeshop.catalog.model.Category;
import com.friendlyeshop.catalog.model.dto.out.CategoryResponse;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CategoryResponseTest {

    private static final UUID OWNER = UUID.randomUUID();

    @Test
    void mapsCategoryToIdNameAndOrder() {
        Category category = Category.create(OWNER, "Zapatillas", 4);

        CategoryResponse response = CategoryResponse.from(category);

        assertThat(response.id()).isEqualTo(category.getId());
        assertThat(response.name()).isEqualTo("Zapatillas");
        assertThat(response.order()).isEqualTo(4);
    }

    @Test
    void exposesOnlyIdAndNameFields() {
        assertThat(Arrays.stream(CategoryResponse.class.getRecordComponents()).map(component -> component.getName()))
                .containsExactly("id", "name", "order");
    }
}
