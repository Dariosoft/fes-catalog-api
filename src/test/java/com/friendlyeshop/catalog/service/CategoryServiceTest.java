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
import com.friendlyeshop.catalog.model.dto.request.CategoryRequest;
import com.friendlyeshop.catalog.repository.CategoryRepository;
import com.friendlyeshop.catalog.repository.ProductRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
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
    void createsNewCategoryWithTrimmedName() {
        UUID owner = UUID.randomUUID();
        when(categoryRepository.findByOwnerAccountIdAndNameIgnoreCase(owner, "Zapatillas"))
                .thenReturn(Optional.empty());
        when(categoryRepository.save(any(Category.class))).thenAnswer(invocation -> invocation.getArgument(0));

        CategoryResponse response = service.create(owner, new CategoryRequest("  Zapatillas  "));

        assertThat(response.id()).isNotNull();
        assertThat(response.name()).isEqualTo("Zapatillas");
        assertThat(response.order()).isEqualTo(1);
        verify(categoryRepository).save(any(Category.class));
    }

    @Test
    void reusesExistingCategoryIgnoringCaseAndSpaces() {
        UUID owner = UUID.randomUUID();
        Category existing = Category.create(owner, "Zapatillas");
        when(categoryRepository.findByOwnerAccountIdAndNameIgnoreCase(owner, "zapatillas"))
                .thenReturn(Optional.of(existing));

        CategoryResponse response = service.create(owner, new CategoryRequest("  zapatillas  "));

        assertThat(response.id()).isEqualTo(existing.getId());
        assertThat(response.name()).isEqualTo("Zapatillas");
        verify(categoryRepository, never()).save(any(Category.class));
    }

    @Test
    void renamesOwnedCategory() {
        UUID owner = UUID.randomUUID();
        Category category = Category.create(owner, "Zapatillas");
        when(categoryRepository.findByIdAndOwnerAccountId(category.getId(), owner))
                .thenReturn(Optional.of(category));
        when(categoryRepository.findByOwnerAccountIdAndNameIgnoreCase(owner, "Calzado"))
                .thenReturn(Optional.empty());

        CategoryResponse response = service.rename(owner, category.getId(), new CategoryRequest("  Calzado  "));

        assertThat(response.id()).isEqualTo(category.getId());
        assertThat(response.name()).isEqualTo("Calzado");
        assertThat(category.getName()).isEqualTo("Calzado");
    }

    @Test
    void allowsRenamingCategoryToItsOwnName() {
        UUID owner = UUID.randomUUID();
        Category category = Category.create(owner, "Zapatillas");
        when(categoryRepository.findByIdAndOwnerAccountId(category.getId(), owner))
                .thenReturn(Optional.of(category));
        when(categoryRepository.findByOwnerAccountIdAndNameIgnoreCase(owner, "Zapatillas"))
                .thenReturn(Optional.of(category));

        CategoryResponse response = service.rename(owner, category.getId(), new CategoryRequest("Zapatillas"));

        assertThat(response.id()).isEqualTo(category.getId());
        assertThat(response.name()).isEqualTo("Zapatillas");
    }

    @Test
    void rejectsRenameConflictWithoutChangingCategory() {
        UUID owner = UUID.randomUUID();
        Category category = Category.create(owner, "Zapatillas");
        Category other = Category.create(owner, "Calzado");
        when(categoryRepository.findByIdAndOwnerAccountId(category.getId(), owner))
                .thenReturn(Optional.of(category));
        when(categoryRepository.findByOwnerAccountIdAndNameIgnoreCase(owner, "calzado"))
                .thenReturn(Optional.of(other));

        assertThatThrownBy(() -> service.rename(owner, category.getId(), new CategoryRequest("calzado")))
                .isInstanceOf(CategoryConflictException.class)
                .hasMessage("Ya existe una categoría con ese nombre");
        assertThat(category.getName()).isEqualTo("Zapatillas");
        verify(categoryRepository, never()).save(any(Category.class));
    }

    @Test
    void rejectsRenamingUnknownOrForeignCategory() {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(categoryRepository.findByIdAndOwnerAccountId(id, owner)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.rename(owner, id, new CategoryRequest("Calzado")))
                .isInstanceOf(CategoryNotFoundException.class)
                .hasMessage("La categoría no existe para la cuenta");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsAbsentOrBlankNameOnCreate(String rawName) {
        UUID owner = UUID.randomUUID();

        assertThatThrownBy(() -> service.create(owner, new CategoryRequest(rawName)))
                .isInstanceOf(InvalidCategoryException.class)
                .hasMessage("El nombre de la categoría es obligatorio");
        verifyNoInteractions(categoryRepository);
    }

    @Test
    void rejectsTooLongNameOnCreate() {
        UUID owner = UUID.randomUUID();

        assertThatThrownBy(() -> service.create(owner, new CategoryRequest("a".repeat(31))))
                .isInstanceOf(InvalidCategoryException.class)
                .hasMessage("El nombre de la categoría no puede superar los 30 caracteres");
        verifyNoInteractions(categoryRepository);
    }

    @Test
    void acceptsNameOfExactlyThirtyCharacters() {
        UUID owner = UUID.randomUUID();
        String name = "a".repeat(30);
        when(categoryRepository.findByOwnerAccountIdAndNameIgnoreCase(owner, name)).thenReturn(Optional.empty());
        when(categoryRepository.save(any(Category.class))).thenAnswer(invocation -> invocation.getArgument(0));

        CategoryResponse response = service.create(owner, new CategoryRequest(name));

        assertThat(response.name()).isEqualTo(name);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsAbsentOrBlankNameOnRename(String rawName) {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> service.rename(owner, id, new CategoryRequest(rawName)))
                .isInstanceOf(InvalidCategoryException.class)
                .hasMessage("El nombre de la categoría es obligatorio");
        verifyNoInteractions(categoryRepository);
    }

    @Test
    void rejectsTooLongNameOnRename() {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> service.rename(owner, id, new CategoryRequest("a".repeat(31))))
                .isInstanceOf(InvalidCategoryException.class)
                .hasMessage("El nombre de la categoría no puede superar los 30 caracteres");
        verifyNoInteractions(categoryRepository);
    }

    @Test
    void deletesOwnedCategoryWithProducts() {
        UUID owner = UUID.randomUUID();
        Category category = Category.create(owner, "Zapatillas");
        when(categoryRepository.findByIdAndOwnerAccountId(category.getId(), owner))
                .thenReturn(Optional.of(category));
        when(productRepository.clearCategory(category.getId())).thenReturn(2);

        service.delete(owner, category.getId());

        verify(productRepository).clearCategory(category.getId());
        verify(categoryRepository).delete(category);
    }

    @Test
    void deletesOwnedCategoryWithoutProducts() {
        UUID owner = UUID.randomUUID();
        Category category = Category.create(owner, "Zapatillas");
        when(categoryRepository.findByIdAndOwnerAccountId(category.getId(), owner))
                .thenReturn(Optional.of(category));
        when(productRepository.clearCategory(category.getId())).thenReturn(0);

        service.delete(owner, category.getId());

        verify(productRepository).clearCategory(category.getId());
        verify(categoryRepository).delete(category);
    }

    @Test
    void rejectsDeletingUnknownOrForeignCategory() {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(categoryRepository.findByIdAndOwnerAccountId(id, owner)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(owner, id))
                .isInstanceOf(CategoryNotFoundException.class)
                .hasMessage("La categoría no existe para la cuenta");
        verifyNoInteractions(productRepository);
        verify(categoryRepository, never()).delete(any(Category.class));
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

        Category resolved = service.resolveForProduct(owner, "not-a-uuid", "Zapatillas");

        assertThat(resolved).isNull();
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
    void resolvesNewCategoryWhenCategoryNameIsUnknown() {
        UUID owner = UUID.randomUUID();
        when(categoryRepository.findByOwnerAccountIdAndNameIgnoreCase(owner, "Calzado"))
                .thenReturn(Optional.empty());
        when(categoryRepository.save(any(Category.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Category resolved = service.resolveForProduct(owner, "  ", "  Calzado  ");

        assertThat(resolved.getId()).isNotNull();
        assertThat(resolved.getName()).isEqualTo("Calzado");
        assertThat(resolved.getOwnerAccountId()).isEqualTo(owner);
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

    @Test
    void assignsNextSortOrderWhenCreatingNewCategory() {
        UUID owner = UUID.randomUUID();
        Category existing = Category.create(owner, "Accesorios", 4);
        when(categoryRepository.findByOwnerAccountIdAndNameIgnoreCase(owner, "Zapatillas"))
                .thenReturn(Optional.empty());
        when(categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(owner))
                .thenReturn(List.of(existing));
        when(categoryRepository.save(any(Category.class))).thenAnswer(invocation -> invocation.getArgument(0));

        CategoryResponse response = service.create(owner, new CategoryRequest("Zapatillas"));

        assertThat(response.order()).isEqualTo(5);
    }

    @Test
    void savesOrderNamesAndColorsForEveryOwnedCategory() {
        UUID owner = UUID.randomUUID();
        Category first = Category.create(owner, "Zapatillas", 1);
        Category second = Category.create(owner, "Accesorios", 2);
        when(categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(owner))
                .thenReturn(List.of(first, second));

        List<CategoryResponse> responses = service.saveOrder(owner, List.of(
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
    }

    @Test
    void rejectsInvalidCategoryColors() {
        UUID owner = UUID.randomUUID();
        Category category = Category.create(owner, "Zapatillas", 1);
        when(categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(owner))
                .thenReturn(List.of(category));

        assertThatThrownBy(() -> service.saveOrder(owner, List.of(
                new CategoryOrderItemRequest(category.getId(), "Zapatillas", 1, "white", null))))
                .isInstanceOf(InvalidCategoryException.class)
                .hasMessage("El color de fondo de la categoría es inválido");
        assertThatThrownBy(() -> service.saveOrder(owner, List.of(
                new CategoryOrderItemRequest(category.getId(), "Zapatillas", 1, null, "#12"))))
                .isInstanceOf(InvalidCategoryException.class)
                .hasMessage("El color del marco de la categoría es inválido");
        verify(categoryRepository, never()).saveAll(any());
    }

    @Test
    void createsNewCategoriesAndDeletesOmittedOnesWhenSaving() {
        UUID owner = UUID.randomUUID();
        Category removed = Category.create(owner, "Accesorios", 1);
        Category kept = Category.create(owner, "Zapatillas", 2);
        when(categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(owner))
                .thenReturn(List.of(removed, kept));
        when(categoryRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        List<CategoryResponse> responses = service.saveOrder(owner, List.of(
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
    void rejectsOrderWithDuplicateNamesOrForeignCategory() {
        UUID owner = UUID.randomUUID();
        Category first = Category.create(owner, "Zapatillas", 1);
        Category second = Category.create(owner, "Accesorios", 2);
        when(categoryRepository.findByOwnerAccountIdOrderBySortOrderAscNameAsc(owner))
                .thenReturn(List.of(first, second));

        assertThatThrownBy(() -> service.saveOrder(owner, List.of(
                new CategoryOrderItemRequest(first.getId(), "Ofertas", 1),
                new CategoryOrderItemRequest(second.getId(), "ofertas", 2))))
                .isInstanceOf(CategoryConflictException.class)
                .hasMessage("Ya existe una categoría con ese nombre");
        assertThatThrownBy(() -> service.saveOrder(owner, List.of(
                new CategoryOrderItemRequest(UUID.randomUUID(), "Ofertas", 1))))
                .isInstanceOf(CategoryNotFoundException.class)
                .hasMessage("La categoría no existe para la cuenta");
    }
}
