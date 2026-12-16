package com.friendlyeshop.catalog.exception;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class CategoryExceptionHandlerWebTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new ThrowingController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void mapsNotFoundCategoryTo404InSpanish() throws Exception {
        mockMvc.perform(get("/test/category/not-found"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("categoria_no_encontrada"))
                .andExpect(jsonPath("$.message").value("La categoría no existe para la cuenta"));
    }

    @Test
    void mapsCategoryConflictTo409InSpanish() throws Exception {
        mockMvc.perform(get("/test/category/conflict"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("conflicto_de_categoria"))
                .andExpect(jsonPath("$.message").value("Ya existe una categoría con ese nombre"));
    }

    @Test
    void mapsInvalidCategoryTo400InSpanish() throws Exception {
        mockMvc.perform(get("/test/category/invalid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("datos_invalidos"))
                .andExpect(jsonPath("$.message").value("El nombre de la categoría es obligatorio"));
    }

    @RestController
    private static final class ThrowingController {

        @GetMapping("/test/category/not-found")
        void notFound() {
            throw new CategoryNotFoundException("La categoría no existe para la cuenta");
        }

        @GetMapping("/test/category/conflict")
        void conflict() {
            throw new CategoryConflictException("Ya existe una categoría con ese nombre");
        }

        @GetMapping("/test/category/invalid")
        void invalid() {
            throw new InvalidCategoryException("El nombre de la categoría es obligatorio");
        }
    }
}
