package com.friendlyeshop.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.friendlyeshop.catalog.exception.CategoryNotFoundException;
import com.friendlyeshop.catalog.model.Category;
import com.friendlyeshop.catalog.repository.CategoryRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CategoryLookupTest {

    @Mock
    private CategoryRepository categoryRepository;

    @Test
    void findOwnedReturnsOwnedCategory() {
        CategoryLookup lookup = new CategoryLookup(categoryRepository);
        UUID owner = UUID.randomUUID();
        Category category = Category.create(owner, "Zapatillas");
        when(categoryRepository.findByIdAndOwnerAccountId(category.getId(), owner))
                .thenReturn(Optional.of(category));

        assertThat(lookup.findOwned(owner, category.getId())).isSameAs(category);
    }

    @Test
    void findOwnedRejectsUnknownOrForeignCategory() {
        CategoryLookup lookup = new CategoryLookup(categoryRepository);
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(categoryRepository.findByIdAndOwnerAccountId(id, owner)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> lookup.findOwned(owner, id))
                .isInstanceOf(CategoryNotFoundException.class)
                .hasMessage("La categoría no existe para la cuenta");
    }

    @Test
    void findOwnedOrNullReturnsOwnedCategory() {
        CategoryLookup lookup = new CategoryLookup(categoryRepository);
        UUID owner = UUID.randomUUID();
        Category category = Category.create(owner, "Zapatillas");
        when(categoryRepository.findByIdAndOwnerAccountId(category.getId(), owner))
                .thenReturn(Optional.of(category));

        assertThat(lookup.findOwnedOrNull(owner, category.getId().toString())).isSameAs(category);
    }

    @Test
    void findOwnedOrNullTrimsValidUuid() {
        CategoryLookup lookup = new CategoryLookup(categoryRepository);
        UUID owner = UUID.randomUUID();
        Category category = Category.create(owner, "Zapatillas");
        when(categoryRepository.findByIdAndOwnerAccountId(category.getId(), owner))
                .thenReturn(Optional.of(category));

        assertThat(lookup.findOwnedOrNull(owner, "  " + category.getId() + "  ")).isSameAs(category);
    }

    @Test
    void findOwnedOrNullReturnsNullForMissingMalformedUnknownOrForeignIds() {
        CategoryLookup lookup = new CategoryLookup(categoryRepository);
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(categoryRepository.findByIdAndOwnerAccountId(id, owner)).thenReturn(Optional.empty());

        assertThat(lookup.findOwnedOrNull(owner, null)).isNull();
        assertThat(lookup.findOwnedOrNull(owner, "")).isNull();
        assertThat(lookup.findOwnedOrNull(owner, "   ")).isNull();
        assertThat(lookup.findOwnedOrNull(owner, "not-a-uuid")).isNull();
        assertThat(lookup.findOwnedOrNull(owner, id.toString())).isNull();
    }

    @Test
    void findOwnedOrNullDoesNotQueryRepositoryForAbsentOrMalformedIds() {
        CategoryLookup lookup = new CategoryLookup(categoryRepository);

        lookup.findOwnedOrNull(UUID.randomUUID(), null);
        lookup.findOwnedOrNull(UUID.randomUUID(), "  ");
        lookup.findOwnedOrNull(UUID.randomUUID(), "not-a-uuid");

        verifyNoInteractions(categoryRepository);
    }
}
