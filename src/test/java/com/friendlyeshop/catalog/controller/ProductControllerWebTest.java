package com.friendlyeshop.catalog.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.friendlyeshop.catalog.exception.ProductNotFoundException;
import com.friendlyeshop.catalog.exception.StorageUnavailableException;
import com.friendlyeshop.catalog.model.enums.Currency;
import com.friendlyeshop.catalog.model.enums.ProductStage;
import com.friendlyeshop.catalog.model.dto.request.ProductRequest;
import com.friendlyeshop.catalog.model.dto.out.CategoryResponse;
import com.friendlyeshop.catalog.model.dto.out.ProductLookupResponse;
import com.friendlyeshop.catalog.model.dto.out.ProductPageResponse;
import com.friendlyeshop.catalog.model.dto.out.ProductResponse;
import com.friendlyeshop.catalog.service.ProductService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(ProductController.class)
class ProductControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ProductService productService;

    @Test
    void listsProductsForAccount() throws Exception {
        UUID owner = UUID.randomUUID();
        when(productService.list(owner, null, null, null)).thenReturn(pageOf(response()));

        mockMvc.perform(get("/catalog/products").param("ownerAccountId", owner.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].name").value("Zapatillas"))
                .andExpect(jsonPath("$.items[0].category").value(nullValue()))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(24))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.totalPages").value(1));
    }

    @Test
    void forwardsNameAndPaginationParameters() throws Exception {
        UUID owner = UUID.randomUUID();
        when(productService.list(owner, "mat", "2", "12")).thenReturn(pageOf());

        mockMvc.perform(get("/catalog/products")
                        .param("ownerAccountId", owner.toString())
                        .param("name", "mat")
                        .param("page", "2")
                        .param("size", "12"))
                .andExpect(status().isOk());

        verify(productService).list(owner, "mat", "2", "12");
    }

    @Test
    void listsProductsWithCategoryKeepingOtherFields() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        ProductResponse product = response();
        ProductResponse withCategory = new ProductResponse(product.id(), product.ownerAccountId(),
                product.name(), product.description(), product.price(), product.currency(), product.stock(),
                product.stage(), product.images(), product.createdAt(), product.updatedAt(),
                new CategoryResponse(categoryId, "Calzado", 1));
        when(productService.list(owner, null, null, null)).thenReturn(pageOf(withCategory));

        mockMvc.perform(get("/catalog/products").param("ownerAccountId", owner.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(withCategory.id().toString()))
                .andExpect(jsonPath("$.items[0].ownerAccountId").value(withCategory.ownerAccountId().toString()))
                .andExpect(jsonPath("$.items[0].name").value("Zapatillas"))
                .andExpect(jsonPath("$.items[0].description").value(nullValue()))
                .andExpect(jsonPath("$.items[0].price").value(10.00))
                .andExpect(jsonPath("$.items[0].currency").value("ARS"))
                .andExpect(jsonPath("$.items[0].stock").value(3))
                .andExpect(jsonPath("$.items[0].stage").value("draft"))
                .andExpect(jsonPath("$.items[0].images").isEmpty())
                .andExpect(jsonPath("$.items[0].category.id").value(categoryId.toString()))
                .andExpect(jsonPath("$.items[0].category.name").value("Calzado"));
    }

    @Test
    void rejectsListingWithoutOwner() throws Exception {
        mockMvc.perform(get("/catalog/products"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));
    }

    @Test
    void createsProductWithImages() throws Exception {
        UUID owner = UUID.randomUUID();
        when(productService.create(any(), any())).thenReturn(response());

        mockMvc.perform(multipart("/catalog/products")
                        .file(new MockMultipartFile("images", "photo.png", "image/png", "data".getBytes()))
                        .param("name", "Zapatillas")
                        .param("price", "10.00")
                        .param("currency", "ARS")
                        .param("stock", "3")
                        .param("ownerAccountId", owner.toString()))
                .andExpect(status().isCreated());

        ArgumentCaptor<ProductRequest> captor = ArgumentCaptor.forClass(ProductRequest.class);
        verify(productService).create(eq(owner), captor.capture());
        assertThat(captor.getValue().images()).hasSize(1);
    }

    @Test
    void bindsCategoryFieldsWhenCreatingProduct() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        when(productService.create(any(), any())).thenReturn(response());

        mockMvc.perform(multipart("/catalog/products")
                        .param("name", "Zapatillas")
                        .param("price", "10.00")
                        .param("currency", "ARS")
                        .param("categoryId", categoryId.toString())
                        .param("categoryName", "Calzado")
                        .param("ownerAccountId", owner.toString()))
                .andExpect(status().isCreated());

        ArgumentCaptor<ProductRequest> captor = ArgumentCaptor.forClass(ProductRequest.class);
        verify(productService).create(eq(owner), captor.capture());
        assertThat(captor.getValue().categoryId()).isEqualTo(categoryId.toString());
        assertThat(captor.getValue().categoryName()).isEqualTo("Calzado");
    }

    @Test
    void bindsCategoryFieldsWhenUpdatingProduct() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        when(productService.update(any(), any(), any())).thenReturn(response());

        mockMvc.perform(multipart(HttpMethod.PUT, "/catalog/products/{id}", id)
                        .param("name", "Nuevas")
                        .param("price", "12.00")
                        .param("currency", "USD")
                        .param("categoryId", categoryId.toString())
                        .param("categoryName", "Calzado")
                        .param("ownerAccountId", owner.toString()))
                .andExpect(status().isOk());

        ArgumentCaptor<ProductRequest> captor = ArgumentCaptor.forClass(ProductRequest.class);
        verify(productService).update(eq(owner), eq(id), captor.capture());
        assertThat(captor.getValue().categoryId()).isEqualTo(categoryId.toString());
        assertThat(captor.getValue().categoryName()).isEqualTo("Calzado");
    }

    @Test
    void createsProductWithoutOwner() throws Exception {
        when(productService.create(isNull(), any())).thenReturn(response());

        mockMvc.perform(multipart("/catalog/products")
                        .param("name", "Zapatillas")
                        .param("price", "10.00")
                        .param("currency", "ARS"))
                .andExpect(status().isCreated());

        verify(productService).create(isNull(), any(ProductRequest.class));
    }

    @Test
    void rejectsInvalidCurrency() throws Exception {
        mockMvc.perform(multipart("/catalog/products")
                        .param("name", "Zapatillas")
                        .param("price", "10.00")
                        .param("currency", "EUR"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));
    }

    @Test
    void forwardsRemovedImageIdsWhenUpdatingProduct() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        UUID imageId = UUID.randomUUID();
        when(productService.update(any(), any(), any())).thenReturn(response());

        mockMvc.perform(multipart(HttpMethod.PUT, "/catalog/products/{id}", id)
                        .param("name", "Nuevas")
                        .param("price", "12.00")
                        .param("currency", "USD")
                        .param("ownerAccountId", owner.toString())
                        .param("removeImageIds", imageId.toString()))
                .andExpect(status().isOk());

        ArgumentCaptor<ProductRequest> captor = ArgumentCaptor.forClass(ProductRequest.class);
        verify(productService).update(eq(owner), eq(id), captor.capture());
        assertThat(captor.getValue().removeImageIds()).containsExactly(imageId);
    }

    @Test
    void updatesProduct() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(productService.update(any(), any(), any())).thenReturn(response());

        mockMvc.perform(multipart(HttpMethod.PUT, "/catalog/products/{id}", id)
                        .param("name", "Nuevas")
                        .param("price", "12.00")
                        .param("currency", "USD")
                        .param("ownerAccountId", owner.toString()))
                .andExpect(status().isOk());

        verify(productService).update(eq(owner), eq(id), any(ProductRequest.class));
    }

    @Test
    void deletesProductLogically() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();

        mockMvc.perform(delete("/catalog/products/{id}", id).param("ownerAccountId", owner.toString()))
                .andExpect(status().isNoContent());

        verify(productService).deleteLogically(owner, id);
    }

    @Test
    void returnsNotFoundForUnknownProduct() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        doThrow(new ProductNotFoundException("no existe")).when(productService).deleteLogically(owner, id);

        mockMvc.perform(delete("/catalog/products/{id}", id).param("ownerAccountId", owner.toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("producto_no_encontrado"));
    }

    @Test
    void reportsStorageUnavailable() throws Exception {
        when(productService.create(any(), any()))
                .thenThrow(new StorageUnavailableException("minio down", new RuntimeException()));

        mockMvc.perform(multipart("/catalog/products")
                        .param("name", "Zapatillas")
                        .param("price", "10.00")
                        .param("currency", "ARS"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("almacenamiento_no_disponible"));
    }

    @Test
    void createsProductWithDescription() throws Exception {
        UUID owner = UUID.randomUUID();
        when(productService.create(any(), any())).thenReturn(responseWithDescription("Café de tueste medio"));

        mockMvc.perform(multipart("/catalog/products")
                        .param("name", "Zapatillas")
                        .param("description", "Café de tueste medio")
                        .param("price", "10.00")
                        .param("currency", "ARS")
                        .param("ownerAccountId", owner.toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.description").value("Café de tueste medio"));

        ArgumentCaptor<ProductRequest> captor = ArgumentCaptor.forClass(ProductRequest.class);
        verify(productService).create(eq(owner), captor.capture());
        assertThat(captor.getValue().description()).isEqualTo("Café de tueste medio");
    }

    @Test
    void updatesProductWithDescription() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(productService.update(any(), any(), any())).thenReturn(responseWithDescription("Nueva"));

        mockMvc.perform(multipart(HttpMethod.PUT, "/catalog/products/{id}", id)
                        .param("name", "Nuevas")
                        .param("description", "Nueva")
                        .param("price", "12.00")
                        .param("currency", "USD")
                        .param("ownerAccountId", owner.toString()))
                .andExpect(status().isOk());

        ArgumentCaptor<ProductRequest> captor = ArgumentCaptor.forClass(ProductRequest.class);
        verify(productService).update(eq(owner), eq(id), captor.capture());
        assertThat(captor.getValue().description()).isEqualTo("Nueva");
    }

    @Test
    void rejectsDescriptionLongerThanTheMaximum() throws Exception {
        mockMvc.perform(multipart("/catalog/products")
                        .param("name", "Zapatillas")
                        .param("description", "a".repeat(1001))
                        .param("price", "10.00")
                        .param("currency", "ARS"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));

        verify(productService, never()).create(any(), any());
    }

    @Test
    void returnsLookupWithAllFieldsForPublishedProduct() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        ProductLookupResponse lookup = new ProductLookupResponse(id, owner, "Café molido",
                new BigDecimal("1200.00"), Currency.ARS, 15, ProductStage.PUBLISHED);
        when(productService.lookup(owner, id)).thenReturn(lookup);

        mockMvc.perform(get("/catalog/products/{id}", id).param("ownerAccountId", owner.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.ownerAccountId").value(owner.toString()))
                .andExpect(jsonPath("$.name").value("Café molido"))
                .andExpect(jsonPath("$.price").value(1200.00))
                .andExpect(jsonPath("$.currency").value("ARS"))
                .andExpect(jsonPath("$.stock").value(15))
                .andExpect(jsonPath("$.stage").value("published"));
    }

    @Test
    void returnsLookupWithNullStockAndDraftStage() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        ProductLookupResponse lookup = new ProductLookupResponse(id, owner, "Café molido",
                new BigDecimal("1200.00"), Currency.USD, null, ProductStage.DRAFT);
        when(productService.lookup(owner, id)).thenReturn(lookup);

        mockMvc.perform(get("/catalog/products/{id}", id).param("ownerAccountId", owner.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stock").value(nullValue()))
                .andExpect(jsonPath("$.stage").value("draft"));
    }

    @Test
    void rejectsLookupWithoutOwnerAccountId() throws Exception {
        UUID id = UUID.randomUUID();

        mockMvc.perform(get("/catalog/products/{id}", id))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));
        verify(productService, never()).lookup(any(), any());
    }

    @Test
    void rejectsLookupWithInvalidOwnerAccountId() throws Exception {
        UUID id = UUID.randomUUID();

        mockMvc.perform(get("/catalog/products/{id}", id).param("ownerAccountId", "invalid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));
        verify(productService, never()).lookup(any(), any());
    }

    @Test
    void rejectsLookupWithInvalidProductId() throws Exception {
        UUID owner = UUID.randomUUID();

        mockMvc.perform(get("/catalog/products/{id}", "invalid").param("ownerAccountId", owner.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));
        verify(productService, never()).lookup(any(), any());
    }

    @Test
    void returnsNotFoundForMissingDeletedOrForeignProduct() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(productService.lookup(owner, id)).thenThrow(new ProductNotFoundException("El producto no existe"));

        mockMvc.perform(get("/catalog/products/{id}", id).param("ownerAccountId", owner.toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("producto_no_encontrado"))
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.name").doesNotExist());
    }

    private ProductPageResponse pageOf(ProductResponse... products) {
        List<ProductResponse> items = List.of(products);
        return ProductPageResponse.from(items, 1, 24, items.size(), items.isEmpty() ? 0 : 1);
    }

    private ProductResponse responseWithDescription(String description) {
        return new ProductResponse(UUID.randomUUID(), UUID.randomUUID(), "Zapatillas", description,
                new BigDecimal("10.00"), Currency.ARS, 3, ProductStage.DRAFT, List.of(), Instant.now(), Instant.now(),
                null);
    }

    private ProductResponse response() {
        return new ProductResponse(UUID.randomUUID(), UUID.randomUUID(), "Zapatillas", null,
                new BigDecimal("10.00"), Currency.ARS, 3, ProductStage.DRAFT, List.of(), Instant.now(), Instant.now(),
                null);
    }
}
