package com.friendlyeshop.catalog.controller;

import com.friendlyeshop.catalog.model.dto.request.CategoryOrderItemRequest;
import com.friendlyeshop.catalog.model.dto.out.CategoryResponse;
import com.friendlyeshop.catalog.service.CategoryService;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/categories")
public class CategoryController {

    private final CategoryService categoryService;

    public CategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    @GetMapping
    public List<CategoryResponse> list(@RequestParam UUID ownerAccountId) {
        return categoryService.list(ownerAccountId);
    }

    @PutMapping("/persist")
    public List<CategoryResponse> persist(
            @RequestParam UUID ownerAccountId,
            @RequestBody List<CategoryOrderItemRequest> request) {
        return categoryService.persist(ownerAccountId, request);
    }
}
