package com.friendlyeshop.catalog.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.friendlyeshop.catalog.exception.CategoryConflictException;
import com.friendlyeshop.catalog.exception.CategoryNotFoundException;
import com.friendlyeshop.catalog.exception.InvalidCategoryException;
import com.friendlyeshop.catalog.model.dto.out.CategoryResponse;
import com.friendlyeshop.catalog.service.CategoryService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(CategoryController.class)
class CategoryControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CategoryService categoryService;

    @Test
    void listsCategoriesForAccount() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(categoryService.list(owner)).thenReturn(
                List.of(new CategoryResponse(id, "Zapatillas", 1, "#ffffff", "#123456")));

        mockMvc.perform(get("/catalog/categories").param("ownerAccountId", owner.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(id.toString()))
                .andExpect(jsonPath("$[0].name").value("Zapatillas"))
                .andExpect(jsonPath("$[0].backgroundColor").value("#ffffff"))
                .andExpect(jsonPath("$[0].borderColor").value("#123456"));
    }

    @Test
    void listsEmptyCategories() throws Exception {
        UUID owner = UUID.randomUUID();
        when(categoryService.list(owner)).thenReturn(List.of());

        mockMvc.perform(get("/catalog/categories").param("ownerAccountId", owner.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void persistsCategories() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID firstId = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();
        when(categoryService.persist(eq(owner), any()))
                .thenReturn(List.of(new CategoryResponse(secondId, "Ofertas", 1),
                        new CategoryResponse(firstId, "Calzado", 2)));

        mockMvc.perform(put("/catalog/categories/persist")
                        .param("ownerAccountId", owner.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"id\":\"" + secondId
                                + "\",\"name\":\"Ofertas\",\"order\":1,"
                                + "\"backgroundColor\":\"#ffffff\",\"borderColor\":\"#123456\","
                                + "\"backgroundColorEnabled\":false,\"borderColorEnabled\":true},"
                                + "{\"id\":\"" + firstId
                                + "\",\"name\":\"Calzado\",\"order\":2}]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(secondId.toString()))
                .andExpect(jsonPath("$[0].name").value("Ofertas"))
                .andExpect(jsonPath("$[0].order").value(1))
                .andExpect(jsonPath("$[1].order").value(2));

        verify(categoryService).persist(eq(owner), any());
    }

    @Test
    void rejectsMissingOwnerWithoutCallingService() throws Exception {
        mockMvc.perform(get("/catalog/categories"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));
        mockMvc.perform(put("/catalog/categories/persist")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));

        verifyNoInteractions(categoryService);
    }

    @Test
    void rejectsInvalidOwnerWithoutCallingService() throws Exception {
        mockMvc.perform(get("/catalog/categories").param("ownerAccountId", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));
        mockMvc.perform(put("/catalog/categories/persist")
                        .param("ownerAccountId", "not-a-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));

        verifyNoInteractions(categoryService);
    }

    @Test
    void mapsNotFoundCategoryTo404() throws Exception {
        UUID owner = UUID.randomUUID();
        when(categoryService.persist(eq(owner), any()))
                .thenThrow(new CategoryNotFoundException("La categoría no existe para la cuenta"));

        mockMvc.perform(put("/catalog/categories/persist")
                        .param("ownerAccountId", owner.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[]"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("categoria_no_encontrada"))
                .andExpect(jsonPath("$.message").value("La categoría no existe para la cuenta"));
    }

    @Test
    void mapsCategoryConflictTo409() throws Exception {
        UUID owner = UUID.randomUUID();
        when(categoryService.persist(eq(owner), any()))
                .thenThrow(new CategoryConflictException("Ya existe una categoría con ese nombre"));

        mockMvc.perform(put("/catalog/categories/persist")
                        .param("ownerAccountId", owner.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[]"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("conflicto_de_categoria"))
                .andExpect(jsonPath("$.message").value("Ya existe una categoría con ese nombre"));
    }

    @Test
    void mapsInvalidCategoryTo400() throws Exception {
        UUID owner = UUID.randomUUID();
        when(categoryService.persist(eq(owner), any()))
                .thenThrow(new InvalidCategoryException("El nombre de la categoría es obligatorio"));

        mockMvc.perform(put("/catalog/categories/persist")
                        .param("ownerAccountId", owner.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"name\":\" \"}]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"))
                .andExpect(jsonPath("$.message").value("El nombre de la categoría es obligatorio"));
    }
}
