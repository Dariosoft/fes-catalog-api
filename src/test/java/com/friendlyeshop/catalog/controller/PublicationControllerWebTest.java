package com.friendlyeshop.catalog.controller;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.friendlyeshop.catalog.exception.InvalidProductException;
import com.friendlyeshop.catalog.exception.ProductNotFoundException;
import com.friendlyeshop.catalog.model.dto.out.CategoryResponse;
import com.friendlyeshop.catalog.model.dto.out.ProductImageResponse;
import com.friendlyeshop.catalog.model.dto.out.ProductResponse;
import com.friendlyeshop.catalog.model.dto.out.PublishCatalogResponse;
import com.friendlyeshop.catalog.model.dto.out.PublicationDetailResponse;
import com.friendlyeshop.catalog.model.dto.out.PublicationPageResponse;
import com.friendlyeshop.catalog.model.dto.out.PublicationResponse;
import com.friendlyeshop.catalog.model.enums.Currency;
import com.friendlyeshop.catalog.model.enums.ProductStage;
import com.friendlyeshop.catalog.service.PublicationService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(PublicationController.class)
class PublicationControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PublicationService publicationService;

    @Test
    void listsPublicationsWithoutCredentials() throws Exception {
        UUID imageId = UUID.randomUUID();
        PublicationResponse item = new PublicationResponse(UUID.randomUUID(), "Café molido",
                new BigDecimal("1234.50"), Currency.ARS, 7, List.of(new ProductImageResponse(imageId,
                        "https://api.fes.test/catalog/images/" + imageId)), null, "cafe-molido",
                "7dK2mQ9xPz1A");
        when(publicationService.list(null, null, null, null))
                .thenReturn(new PublicationPageResponse(List.of(item), 1, 24, 57, 3));

        mockMvc.perform(get("/catalog/publication"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(24))
                .andExpect(jsonPath("$.totalItems").value(57))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.items[0].id").value(item.id().toString()))
                .andExpect(jsonPath("$.items[0].name").value("Café molido"))
                .andExpect(jsonPath("$.items[0].price").value(1234.50))
                .andExpect(jsonPath("$.items[0].currency").value("ARS"))
                .andExpect(jsonPath("$.items[0].stock").value(7))
                .andExpect(jsonPath("$.items[0].images[0].id").value(imageId.toString()))
                .andExpect(jsonPath("$.items[0].images[0].url")
                        .value("https://api.fes.test/catalog/images/" + imageId))
                .andExpect(jsonPath("$.items[0].ownerAccountId").doesNotExist())
                .andExpect(jsonPath("$.items[0].stage").doesNotExist())
                .andExpect(jsonPath("$.items[0].category").value(nullValue()))
                .andExpect(jsonPath("$.items[0].slug").value("cafe-molido"))
                .andExpect(jsonPath("$.items[0].publicId").value("7dK2mQ9xPz1A"));
    }

    @Test
    void listsPublicationsWithCategoryKeepingOtherFields() throws Exception {
        UUID categoryId = UUID.randomUUID();
        PublicationResponse item = new PublicationResponse(UUID.randomUUID(), "Café molido",
                new BigDecimal("1234.50"), Currency.ARS, 7, List.of(), new CategoryResponse(categoryId, "Bebidas", 1),
                "cafe-molido", "7dK2mQ9xPz1A");
        when(publicationService.list(null, null, null, null))
                .thenReturn(new PublicationPageResponse(List.of(item), 1, 24, 1, 1));

        mockMvc.perform(get("/catalog/publication"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(item.id().toString()))
                .andExpect(jsonPath("$.items[0].name").value("Café molido"))
                .andExpect(jsonPath("$.items[0].price").value(1234.50))
                .andExpect(jsonPath("$.items[0].currency").value("ARS"))
                .andExpect(jsonPath("$.items[0].stock").value(7))
                .andExpect(jsonPath("$.items[0].images").isEmpty())
                .andExpect(jsonPath("$.items[0].category.id").value(categoryId.toString()))
                .andExpect(jsonPath("$.items[0].category.name").value("Bebidas"))
                .andExpect(jsonPath("$.items[0].ownerAccountId").doesNotExist())
                .andExpect(jsonPath("$.items[0].stage").doesNotExist())
                .andExpect(jsonPath("$.items[0].slug").value("cafe-molido"))
                .andExpect(jsonPath("$.items[0].publicId").value("7dK2mQ9xPz1A"));
    }

    @Test
    void forwardsNameAndPaginationParameters() throws Exception {
        when(publicationService.list("cafe", "2", "12", null)).thenReturn(page());

        mockMvc.perform(get("/catalog/publication")
                        .param("name", "cafe")
                        .param("page", "2")
                        .param("size", "12"))
                .andExpect(status().isOk());

        verify(publicationService).list("cafe", "2", "12", null);
    }

    @Test
    void keepsNonNumericParametersOutOfTheBadRequestPath() throws Exception {
        when(publicationService.list(null, "abc", "0", null)).thenReturn(page());

        mockMvc.perform(get("/catalog/publication")
                        .param("page", "abc")
                        .param("size", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(24));
    }

    @Test
    void forwardsSellerAccountIdToTheService() throws Exception {
        UUID seller = UUID.randomUUID();
        when(publicationService.list(null, null, null, seller.toString())).thenReturn(page());

        mockMvc.perform(get("/catalog/publication").param("sellerAccountId", seller.toString()))
                .andExpect(status().isOk());

        verify(publicationService).list(null, null, null, seller.toString());
    }

    @Test
    void keepsInvalidSellerAccountIdOutOfTheBadRequestPath() throws Exception {
        when(publicationService.list(null, null, null, "not-a-uuid"))
                .thenReturn(new PublicationPageResponse(List.of(), 1, 24, 0, 0));

        mockMvc.perform(get("/catalog/publication").param("sellerAccountId", "not-a-uuid"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(0))
                .andExpect(jsonPath("$.totalPages").value(0));
    }

    @Test
    void keepsTheResponseShapeWhenFilteringBySeller() throws Exception {
        UUID seller = UUID.randomUUID();
        PublicationResponse item = new PublicationResponse(UUID.randomUUID(), "Café molido",
                new BigDecimal("1234.50"), Currency.ARS, 7, List.of(), null, "cafe-molido", "7dK2mQ9xPz1A");
        when(publicationService.list(null, null, null, seller.toString()))
                .thenReturn(new PublicationPageResponse(List.of(item), 1, 24, 1, 1));

        mockMvc.perform(get("/catalog/publication").param("sellerAccountId", seller.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(item.id().toString()))
                .andExpect(jsonPath("$.items[0].name").value("Café molido"))
                .andExpect(jsonPath("$.items[0].price").value(1234.50))
                .andExpect(jsonPath("$.items[0].currency").value("ARS"))
                .andExpect(jsonPath("$.items[0].stock").value(7))
                .andExpect(jsonPath("$.items[0].images").isEmpty())
                .andExpect(jsonPath("$.items[0].ownerAccountId").doesNotExist())
                .andExpect(jsonPath("$.items[0].stage").doesNotExist())
                .andExpect(jsonPath("$.items[0].slug").value("cafe-molido"))
                .andExpect(jsonPath("$.items[0].publicId").value("7dK2mQ9xPz1A"))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(24))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.totalPages").value(1));
    }

    @Test
    void returnsEmptyItemsArrayWhenThereAreNoProducts() throws Exception {
        when(publicationService.list(null, null, null, null))
                .thenReturn(new PublicationPageResponse(List.of(), 1, 24, 0, 0));

        mockMvc.perform(get("/catalog/publication"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.totalItems").value(0))
                .andExpect(jsonPath("$.totalPages").value(0));
    }

    @Test
    void returnsEmptyImagesArrayForProductWithoutImages() throws Exception {
        when(publicationService.list(null, null, null, null)).thenReturn(new PublicationPageResponse(
                List.of(new PublicationResponse(UUID.randomUUID(), "Zapatillas", new BigDecimal("10.00"),
                        Currency.USD, 2, List.of(), null, "zapatillas", "7dK2mQ9xPz1A")),
                1, 24, 1, 1));

        mockMvc.perform(get("/catalog/publication"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].images").isEmpty());
    }

    @Test
    void returnsTheClampedPageReportedByTheService() throws Exception {
        when(publicationService.list(null, "5", null, null))
                .thenReturn(new PublicationPageResponse(List.of(), 2, 24, 30, 2));

        mockMvc.perform(get("/catalog/publication").param("page", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(24))
                .andExpect(jsonPath("$.totalItems").value(30))
                .andExpect(jsonPath("$.totalPages").value(2));
    }

    @Test
    void returnsPublicationDetailByPublicIdWithoutCredentials() throws Exception {
        UUID id = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        UUID imageId = UUID.randomUUID();
        String publicId = "7dK2mQ9xPz1A";
        PublicationDetailResponse detail = new PublicationDetailResponse(id, "Café molido",
                new BigDecimal("1234.50"), Currency.ARS, 7, "Café de tueste medio", seller,
                List.of(new ProductImageResponse(imageId, "https://api.fes.test/catalog/images/" + imageId)), null,
                "cafe-molido", publicId);
        when(publicationService.detail(publicId)).thenReturn(detail);

        mockMvc.perform(get("/catalog/publication/{ref}", publicId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.name").value("Café molido"))
                .andExpect(jsonPath("$.price").value(1234.50))
                .andExpect(jsonPath("$.currency").value("ARS"))
                .andExpect(jsonPath("$.stock").value(7))
                .andExpect(jsonPath("$.description").value("Café de tueste medio"))
                .andExpect(jsonPath("$.sellerAccountId").value(seller.toString()))
                .andExpect(jsonPath("$.slug").value("cafe-molido"))
                .andExpect(jsonPath("$.publicId").value(publicId))
                .andExpect(jsonPath("$.images[0].id").value(imageId.toString()))
                .andExpect(jsonPath("$.images[0].url")
                        .value("https://api.fes.test/catalog/images/" + imageId))
                .andExpect(jsonPath("$.stage").doesNotExist())
                .andExpect(jsonPath("$.ownerAccountId").doesNotExist())
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.credentials").doesNotExist())
                .andExpect(jsonPath("$.category").value(nullValue()));
    }

    @Test
    void returnsPublicationDetailBySlugAndPublicIdReturningCurrentSlug() throws Exception {
        UUID id = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        String publicId = "7dK2mQ9xPz1A";
        String ref = "zapatillas-viejas-" + publicId;
        PublicationDetailResponse detail = new PublicationDetailResponse(id, "Zapatillas nuevas",
                new BigDecimal("1234.50"), Currency.ARS, 7, null, seller, List.of(), null,
                "zapatillas-nuevas", publicId);
        when(publicationService.detail(ref)).thenReturn(detail);

        mockMvc.perform(get("/catalog/publication/{ref}", ref))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slug").value("zapatillas-nuevas"))
                .andExpect(jsonPath("$.publicId").value(publicId))
                .andExpect(jsonPath("$.sellerAccountId").value(seller.toString()));
        verify(publicationService).detail(ref);
    }

    @Test
    void returnsPublicationDetailWithCategoryKeepingOtherFields() throws Exception {
        UUID id = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        String publicId = "7dK2mQ9xPz1A";
        PublicationDetailResponse detail = new PublicationDetailResponse(id, "Café molido",
                new BigDecimal("1234.50"), Currency.ARS, 7, "Café de tueste medio", seller, List.of(),
                new CategoryResponse(categoryId, "Bebidas", 1), "cafe-molido", publicId);
        when(publicationService.detail(publicId)).thenReturn(detail);

        mockMvc.perform(get("/catalog/publication/{ref}", publicId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.name").value("Café molido"))
                .andExpect(jsonPath("$.price").value(1234.50))
                .andExpect(jsonPath("$.currency").value("ARS"))
                .andExpect(jsonPath("$.stock").value(7))
                .andExpect(jsonPath("$.description").value("Café de tueste medio"))
                .andExpect(jsonPath("$.sellerAccountId").value(seller.toString()))
                .andExpect(jsonPath("$.images").isEmpty())
                .andExpect(jsonPath("$.category.id").value(categoryId.toString()))
                .andExpect(jsonPath("$.category.name").value("Bebidas"));
    }

    @Test
    void serializesNullDescriptionAndEmptyImages() throws Exception {
        UUID id = UUID.randomUUID();
        String publicId = "7dK2mQ9xPz1A";
        PublicationDetailResponse detail = new PublicationDetailResponse(id, "Zapatillas",
                new BigDecimal("10.00"), Currency.USD, null, null, UUID.randomUUID(), List.of(), null,
                "zapatillas", publicId);
        when(publicationService.detail(publicId)).thenReturn(detail);

        mockMvc.perform(get("/catalog/publication/{ref}", publicId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value(nullValue()))
                .andExpect(jsonPath("$.stock").value(nullValue()))
                .andExpect(jsonPath("$.images").isEmpty())
                .andExpect(jsonPath("$.category").value(nullValue()));
    }

    @Test
    void returnsNotFoundForUnknownOrInvisiblePublication() throws Exception {
        String publicId = "7dK2mQ9xPz1A";
        when(publicationService.detail(publicId))
                .thenThrow(new ProductNotFoundException("La publicación no existe"));

        mockMvc.perform(get("/catalog/publication/{ref}", publicId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("producto_no_encontrado"));
    }

    @Test
    void returnsNotFoundInsteadOfBadRequestForUuidOrInvalidReferences() throws Exception {
        String uuid = "550e8400-e29b-41d4-a716-446655440000";
        when(publicationService.detail(uuid))
                .thenThrow(new ProductNotFoundException("La publicación no existe"));
        when(publicationService.detail("short"))
                .thenThrow(new ProductNotFoundException("La publicación no existe"));

        mockMvc.perform(get("/catalog/publication/{ref}", uuid))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("producto_no_encontrado"));
        mockMvc.perform(get("/catalog/publication/{ref}", "short"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("producto_no_encontrado"));
    }

    @Test
    void publishesProduct() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(publicationService.publish(owner, id)).thenReturn(productResponse());

        mockMvc.perform(post("/catalog/publication/publish/{id}", id).param("ownerAccountId", owner.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stage").value("draft"));
    }

    @Test
    void unpublishesProduct() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(publicationService.unpublish(owner, id)).thenReturn(productResponse());

        mockMvc.perform(
                        post("/catalog/publication/unpublish/{id}", id).param("ownerAccountId", owner.toString()))
                .andExpect(status().isOk());
    }

    @Test
    void rejectsPublicationConflict() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(publicationService.publish(owner, id)).thenThrow(new InvalidProductException("sin dueño"));

        mockMvc.perform(post("/catalog/publication/publish/{id}", id).param("ownerAccountId", owner.toString()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("conflicto_de_publicacion"));
    }

    @Test
    void publishesCatalog() throws Exception {
        UUID owner = UUID.randomUUID();
        when(publicationService.publishCatalog(eq(owner), any())).thenReturn(new PublishCatalogResponse(2));

        mockMvc.perform(post("/catalog/publication/publish-catalog")
                        .param("ownerAccountId", owner.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"products\":[{\"name\":\"Nuevo\",\"price\":8.00,\"currency\":\"USD\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.published").value(2));
    }

    @Test
    void publishesCatalogWithNoProducts() throws Exception {
        UUID owner = UUID.randomUUID();
        when(publicationService.publishCatalog(eq(owner), any())).thenReturn(new PublishCatalogResponse(0));

        mockMvc.perform(post("/catalog/publication/publish-catalog")
                        .param("ownerAccountId", owner.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.published").value(0));
    }

    @Test
    void noLongerServesThePreviousPublicationPaths() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();

        mockMvc.perform(get("/catalog/products/published"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/catalog/publish"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/catalog/publish").param("ownerAccountId", owner.toString()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/catalog/publish/products/{id}", id).param("ownerAccountId", owner.toString()))
                .andExpect(status().isNotFound());
    }

    private ProductResponse productResponse() {
        return new ProductResponse(UUID.randomUUID(), UUID.randomUUID(), "Zapatillas", null,
                new BigDecimal("10.00"), Currency.ARS, 3, ProductStage.DRAFT, List.of(), Instant.now(), Instant.now(),
                null);
    }

    private PublicationPageResponse page() {
        return new PublicationPageResponse(
                List.of(new PublicationResponse(UUID.randomUUID(), "Zapatillas", new BigDecimal("10.00"),
                        Currency.ARS, 2, List.of(), null, "zapatillas", "7dK2mQ9xPz1A")),
                1, 24, 1, 1);
    }
}
