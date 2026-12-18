package com.friendlyeshop.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.friendlyeshop.catalog.exception.CategoryConflictException;
import com.friendlyeshop.catalog.exception.CategoryNotFoundException;
import com.friendlyeshop.catalog.exception.InvalidCategoryException;
import com.friendlyeshop.catalog.model.Category;
import com.friendlyeshop.catalog.model.dto.out.CategoryResponse;
import com.friendlyeshop.catalog.model.dto.request.CategoryOrderItemRequest;
import com.friendlyeshop.catalog.repository.CategoryRepository;
import com.friendlyeshop.catalog.repository.ProductRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CategoryServiceTest {

    @Mock
    private CategoryRepository categoryRepository;

    @Mock
    private ProductRepository productRepository;

    private CategoryService service;

    @BeforeEach
    void setUp() {
        service = new CategoryService(categoryRepository, productRepository, new CategoryLookup(categoryRepository));
    }

    @Test
    void listsEmptyAccountCategories() {
        UUID owner = UUID.randomUUID();
        when(categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(owner)).thenReturn(List.of());

        assertThat(service.list(owner)).isEmpty();
    }

    @Test
    void listsCategoriesMappedToResponseInRepositoryOrder() {
        UUID owner = UUID.randomUUID();
        Category first = Category.create(owner, "Accesorios", 1);
        Category second = Category.create(owner, "Zapatillas", 2);
        when(categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(owner))
                .thenReturn(List.of(first, second));

        List<CategoryResponse> responses = service.list(owner);

        assertThat(responses).extracting(CategoryResponse::id)
                .containsExactly(first.getId(), second.getId());
        assertThat(responses).extracting(CategoryResponse::name)
                .containsExactly("Accesorios", "Zapatillas");
        assertThat(responses).extracting(CategoryResponse::order)
                .containsExactly(1, 2);
    }

    @Test
    void persistsOrderNamesColorsAndFlags() {
        UUID owner = UUID.randomUUID();
        Category first = Category.create(owner, "Zapatillas", 1);
        Category second = Category.create(owner, "Accesorios", 2);
        when(categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(owner))
                .thenReturn(List.of(first, second));

        List<CategoryResponse> responses = service.persist(owner, List.of(
                new CategoryOrderItemRequest(second.getId(), "Ofertas", 1,
                        "#FFFFFF", "#123456", false, true),
                new CategoryOrderItemRequest(first.getId(), "Calzado", 2, "#f8f6f3", "#abcdef")));

        assertThat(responses).extracting(CategoryResponse::id)
                .containsExactly(second.getId(), first.getId());
        assertThat(responses).extracting(CategoryResponse::name)
                .containsExactly("Ofertas", "Calzado");
        assertThat(responses).extracting(CategoryResponse::order)
                .containsExactly(1, 2);
        assertThat(responses).extracting(CategoryResponse::backgroundColor)
                .containsExactly("#ffffff", "#f8f6f3");
        assertThat(responses).extracting(CategoryResponse::borderColor)
                .containsExactly("#123456", "#abcdef");
        assertThat(responses).extracting(CategoryResponse::backgroundColorEnabled)
                .containsExactly(false, true);
        assertThat(responses).extracting(CategoryResponse::borderColorEnabled)
                .containsExactly(true, true);
        verify(categoryRepository).saveAll(List.of(second, first));
        verifyNoInteractions(productRepository);
    }

    @Test
    void createsNewCategoriesAndDeletesOmittedOnesWhenPersisting() {
        UUID owner = UUID.randomUUID();
        Category removed = Category.create(owner, "Accesorios", 1);
        Category kept = Category.create(owner, "Zapatillas", 2);
        when(categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(owner))
                .thenReturn(List.of(removed, kept));
        when(categoryRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        List<CategoryResponse> responses = service.persist(owner, List.of(
                new CategoryOrderItemRequest(kept.getId(), "Calzado", 1),
                new CategoryOrderItemRequest(null, "Ofertas", 2)));

        assertThat(responses).extracting(CategoryResponse::name)
                .containsExactly("Calzado", "Ofertas");
        assertThat(responses).extracting(CategoryResponse::order)
                .containsExactly(1, 2);
        verify(productRepository).clearCategory(removed.getId());
        verify(categoryRepository).delete(removed);
        verify(categoryRepository).saveAll(any());
    }

    @Test
    void rejectsNullOrderRequest() {
        UUID owner = UUID.randomUUID();

        assertThatThrownBy(() -> service.persist(owner, null))
                .isInstanceOf(InvalidCategoryException.class)
                .hasMessage("El orden de las categorías es obligatorio");
        verifyNoInteractions(categoryRepository, productRepository);
    }

    @Test
    void rejectsInvalidOrderItems() {
        UUID owner = UUID.randomUUID();
        Category category = Category.create(owner, "Zapatillas", 1);
        when(categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(owner))
                .thenReturn(List.of(category));

        assertThatThrownBy(() -> service.persist(owner, List.of(
                new CategoryOrderItemRequest(category.getId(), "Zapatillas", 0))))
                .isInstanceOf(InvalidCategoryException.class)
                .hasMessage("El orden de las categorías es inválido");
        assertThatThrownBy(() -> service.persist(owner, List.of(
                new CategoryOrderItemRequest(category.getId(), "Zapatillas", 1),
                new CategoryOrderItemRequest(category.getId(), "Otras", 2))))
                .isInstanceOf(InvalidCategoryException.class)
                .hasMessage("El orden contiene categorías duplicadas");
        assertThatThrownBy(() -> service.persist(owner, List.of(
                new CategoryOrderItemRequest(category.getId(), "Zapatillas", 1, "#ffffff", null, true, true),
                new CategoryOrderItemRequest(null, "Otras", 1))))
                .isInstanceOf(InvalidCategoryException.class)
                .hasMessage("El orden contiene posiciones duplicadas");
    }

    @Test
    void rejectsOrderWithDuplicateNamesOrForeignCategory() {
        UUID owner = UUID.randomUUID();
        Category first = Category.create(owner, "Zapatillas", 1);
        Category second = Category.create(owner, "Accesorios", 2);
        when(categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(owner))
                .thenReturn(List.of(first, second));

        assertThatThrownBy(() -> service.persist(owner, List.of(
                new CategoryOrderItemRequest(first.getId(), "Ofertas", 1),
                new CategoryOrderItemRequest(second.getId(), "ofertas", 2))))
                .isInstanceOf(CategoryConflictException.class)
                .hasMessage("Ya existe una categoría con ese nombre");
        assertThatThrownBy(() -> service.persist(owner, List.of(
                new CategoryOrderItemRequest(UUID.randomUUID(), "Ofertas", 1))))
                .isInstanceOf(CategoryNotFoundException.class)
                .hasMessage("La categoría no existe para la cuenta");
    }

    @Test
    void rejectsInvalidNamesAndColorsWhenPersisting() {
        UUID owner = UUID.randomUUID();
        Category category = Category.create(owner, "Zapatillas", 1);
        when(categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(owner))
                .thenReturn(List.of(category));

        assertThatThrownBy(() -> service.persist(owner, List.of(
                new CategoryOrderItemRequest(category.getId(), "   ", 1))))
                .isInstanceOf(InvalidCategoryException.class)
                .hasMessage("El nombre de la categoría es obligatorio");
        assertThatThrownBy(() -> service.persist(owner, List.of(
                new CategoryOrderItemRequest(category.getId(), "a".repeat(31), 1))))
                .isInstanceOf(InvalidCategoryException.class)
                .hasMessage("El nombre de la categoría no puede superar los 30 caracteres");
        assertThatThrownBy(() -> service.persist(owner, List.of(
                new CategoryOrderItemRequest(category.getId(), "Zapatillas", 1, "white", null))))
                .isInstanceOf(InvalidCategoryException.class)
                .hasMessage("El color de fondo de la categoría es inválido");
        assertThatThrownBy(() -> service.persist(owner, List.of(
                new CategoryOrderItemRequest(category.getId(), "Zapatillas", 1, null, "#12"))))
                .isInstanceOf(InvalidCategoryException.class)
                .hasMessage("El color del marco de la categoría es inválido");
        verify(categoryRepository, never()).saveAll(any());
    }

    @Test
    void resolvesOwnedCategoryByIdIgnoringCategoryName() {
        UUID owner = UUID.randomUUID();
        Category category = Category.create(owner, "Zapatillas");
        when(categoryRepository.findByIdAndOwnerAccountId(category.getId(), owner))
                .thenReturn(Optional.of(category));

        Category resolved = service.resolveForProduct(owner, category.getId().toString(), "Calzado");

        assertThat(resolved).isSameAs(category);
        verify(categoryRepository, never()).findByOwnerAccountIdAndNameIgnoreCase(any(), any());
        verify(categoryRepository, never()).save(any(Category.class));
    }

    @Test
    void resolvesNullWhenCategoryIdIsUnknownOrForeignEvenWithCategoryName() {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(categoryRepository.findByIdAndOwnerAccountId(id, owner)).thenReturn(Optional.empty());

        Category resolved = service.resolveForProduct(owner, id.toString(), "Zapatillas");

        assertThat(resolved).isNull();
        verify(categoryRepository, never()).findByOwnerAccountIdAndNameIgnoreCase(any(), any());
        verify(categoryRepository, never()).save(any(Category.class));
    }

    @Test
    void resolvesNullForMalformedCategoryIdIgnoringCategoryName() {
        UUID owner = UUID.randomUUID();

        assertThat(service.resolveForProduct(owner, "not-a-uuid", "Zapatillas")).isNull();
        verifyNoInteractions(categoryRepository);
    }

    @Test
    void resolvesNullWhenNoCategoryDataIsProvided() {
        UUID owner = UUID.randomUUID();

        assertThat(service.resolveForProduct(owner, null, null)).isNull();
        assertThat(service.resolveForProduct(owner, "  ", "   ")).isNull();
        verifyNoInteractions(categoryRepository);
    }

    @Test
    void resolvesExistingCategoryByTrimmedNameIgnoringCase() {
        UUID owner = UUID.randomUUID();
        Category existing = Category.create(owner, "Zapatillas");
        when(categoryRepository.findByOwnerAccountIdAndNameIgnoreCase(owner, "zapatillas"))
                .thenReturn(Optional.of(existing));

        Category resolved = service.resolveForProduct(owner, null, "  zapatillas  ");

        assertThat(resolved).isSameAs(existing);
        verify(categoryRepository, never()).save(any(Category.class));
    }

    @Test
    void resolvesNewCategoryWithNextSortOrderWhenCategoryNameIsUnknown() {
        UUID owner = UUID.randomUUID();
        Category existing = Category.create(owner, "Accesorios", 4);
        when(categoryRepository.findByOwnerAccountIdAndNameIgnoreCase(owner, "Calzado"))
                .thenReturn(Optional.empty());
        when(categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(owner))
                .thenReturn(List.of(existing));
        when(categoryRepository.save(any(Category.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Category resolved = service.resolveForProduct(owner, "  ", "  Calzado  ");

        assertThat(resolved.getId()).isNotNull();
        assertThat(resolved.getName()).isEqualTo("Calzado");
        assertThat(resolved.getOwnerAccountId()).isEqualTo(owner);
        assertThat(resolved.getSortOrder()).isEqualTo(5);
        verify(categoryRepository).save(any(Category.class));
    }

    @Test
    void rejectsTooLongCategoryNameWhenResolvingForProduct() {
        UUID owner = UUID.randomUUID();

        assertThatThrownBy(() -> service.resolveForProduct(owner, null, "a".repeat(31)))
                .isInstanceOf(InvalidCategoryException.class)
                .hasMessage("El nombre de la categoría no puede superar los 30 caracteres");
        verifyNoInteractions(categoryRepository);
    }
}
