package com.friendlyeshop.catalog.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.friendlyeshop.catalog.exception.CategoryConflictException;
import com.friendlyeshop.catalog.exception.CategoryNotFoundException;
import com.friendlyeshop.catalog.exception.InvalidCategoryException;
import com.friendlyeshop.catalog.model.dto.request.CategoryRequest;
import com.friendlyeshop.catalog.model.dto.out.CategoryResponse;
import com.friendlyeshop.catalog.service.CategoryService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
        when(categoryService.list(owner)).thenReturn(List.of(new CategoryResponse(id, "Zapatillas")));

        mockMvc.perform(get("/catalog/categories").param("ownerAccountId", owner.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(id.toString()))
                .andExpect(jsonPath("$[0].name").value("Zapatillas"));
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
    void createsCategory() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(categoryService.create(eq(owner), any(CategoryRequest.class)))
                .thenReturn(new CategoryResponse(id, "Zapatillas"));

        mockMvc.perform(post("/catalog/categories")
                        .param("ownerAccountId", owner.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Zapatillas\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.name").value("Zapatillas"));

        ArgumentCaptor<CategoryRequest> captor = ArgumentCaptor.forClass(CategoryRequest.class);
        verify(categoryService).create(eq(owner), captor.capture());
        assertThat(captor.getValue().name()).isEqualTo("Zapatillas");
    }

    @Test
    void renamesCategory() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(categoryService.rename(owner, id, new CategoryRequest("Calzado")))
                .thenReturn(new CategoryResponse(id, "Calzado"));

        mockMvc.perform(put("/catalog/categories/{id}", id)
                        .param("ownerAccountId", owner.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Calzado\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.name").value("Calzado"));

        verify(categoryService).rename(owner, id, new CategoryRequest("Calzado"));
    }

    @Test
    void deletesCategory() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();

        mockMvc.perform(delete("/catalog/categories/{id}", id).param("ownerAccountId", owner.toString()))
                .andExpect(status().isNoContent());

        verify(categoryService).delete(owner, id);
    }

    @Test
    void rejectsMissingOwnerWithoutCallingService() throws Exception {
        mockMvc.perform(get("/catalog/categories"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));
        mockMvc.perform(post("/catalog/categories")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Zapatillas\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));
        mockMvc.perform(put("/catalog/categories/{id}", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Zapatillas\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));
        mockMvc.perform(delete("/catalog/categories/{id}", UUID.randomUUID()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));

        verifyNoInteractions(categoryService);
    }

    @Test
    void rejectsInvalidOwnerWithoutCallingService() throws Exception {
        mockMvc.perform(get("/catalog/categories").param("ownerAccountId", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));
        mockMvc.perform(post("/catalog/categories")
                        .param("ownerAccountId", "not-a-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Zapatillas\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));
        mockMvc.perform(put("/catalog/categories/{id}", UUID.randomUUID())
                        .param("ownerAccountId", "not-a-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Zapatillas\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));
        mockMvc.perform(delete("/catalog/categories/{id}", UUID.randomUUID())
                        .param("ownerAccountId", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"));

        verifyNoInteractions(categoryService);
    }

    @Test
    void mapsNotFoundCategoryTo404() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(categoryService.rename(owner, id, new CategoryRequest("Calzado")))
                .thenThrow(new CategoryNotFoundException("La categoría no existe para la cuenta"));

        mockMvc.perform(put("/catalog/categories/{id}", id)
                        .param("ownerAccountId", owner.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Calzado\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("categoria_no_encontrada"))
                .andExpect(jsonPath("$.message").value("La categoría no existe para la cuenta"));
    }

    @Test
    void mapsCategoryConflictTo409() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        when(categoryService.rename(owner, id, new CategoryRequest("Calzado")))
                .thenThrow(new CategoryConflictException("Ya existe una categoría con ese nombre"));

        mockMvc.perform(put("/catalog/categories/{id}", id)
                        .param("ownerAccountId", owner.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Calzado\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("conflicto_de_categoria"))
                .andExpect(jsonPath("$.message").value("Ya existe una categoría con ese nombre"));
    }

    @Test
    void mapsInvalidCategoryTo400() throws Exception {
        UUID owner = UUID.randomUUID();
        when(categoryService.create(eq(owner), any(CategoryRequest.class)))
                .thenThrow(new InvalidCategoryException("El nombre de la categoría es obligatorio"));

        mockMvc.perform(post("/catalog/categories")
                        .param("ownerAccountId", owner.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"))
                .andExpect(jsonPath("$.message").value("El nombre de la categoría es obligatorio"));
    }

    @Test
    void mapsUnknownDeletionTo404() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        doThrow(new CategoryNotFoundException("La categoría no existe para la cuenta"))
                .when(categoryService).delete(owner, id);

        mockMvc.perform(delete("/catalog/categories/{id}", id).param("ownerAccountId", owner.toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("categoria_no_encontrada"));
    }
}
