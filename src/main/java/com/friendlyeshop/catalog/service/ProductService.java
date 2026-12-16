package com.friendlyeshop.catalog.service;

import com.friendlyeshop.catalog.client.storage.ImageStorage;
import com.friendlyeshop.catalog.client.storage.StoredImage;
import com.friendlyeshop.catalog.exception.InvalidProductException;
import com.friendlyeshop.catalog.mapper.ProductResponseMapper;
import com.friendlyeshop.catalog.model.Category;
import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.model.ProductImage;
import com.friendlyeshop.catalog.model.dto.in.ProductDetails;
import com.friendlyeshop.catalog.model.dto.request.ProductRequest;
import com.friendlyeshop.catalog.model.dto.out.ProductResponse;
import com.friendlyeshop.catalog.repository.ProductImageRepository;
import com.friendlyeshop.catalog.repository.ProductRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
public class ProductService {

    private final ProductRepository productRepository;

    private final ProductImageRepository productImageRepository;

    private final ImageStorage imageStorage;

    private final ProductResponseMapper responseMapper;

    private final ProductLookup productLookup;

    private final CategoryService categoryService;

    public ProductService(ProductRepository productRepository, ProductImageRepository productImageRepository,
            ImageStorage imageStorage, ProductResponseMapper responseMapper, ProductLookup productLookup,
            CategoryService categoryService) {
        this.productRepository = productRepository;
        this.productImageRepository = productImageRepository;
        this.imageStorage = imageStorage;
        this.responseMapper = responseMapper;
        this.productLookup = productLookup;
        this.categoryService = categoryService;
    }

    @Transactional
    public ProductResponse create(UUID ownerAccountId, ProductRequest request) {
        validateRequest(request);
        validateCategoryOwnership(ownerAccountId, request);
        Category category = categoryService.resolveForProduct(
                ownerAccountId, request.categoryId(), request.categoryName());
        Product product = Product.openNew(ownerAccountId, ProductDetails.from(request));
        product.assignCategory(category);
        productRepository.save(product);
        List<ProductImage> images = storeImages(product.getId(), request.images());
        return responseMapper.toResponse(product, images);
    }

    @Transactional(readOnly = true)
    public List<ProductResponse> list(UUID ownerAccountId, String name) {
        Page<Product> page = (name == null || name.isBlank())
                ? productRepository.findByOwnerAccountIdAndDeletedAtIsNull(ownerAccountId, Pageable.unpaged())
                : productRepository.findByOwnerAccountIdAndNameContainingIgnoreCaseAndDeletedAtIsNull(
                        ownerAccountId, name, Pageable.unpaged());
        return page.getContent().stream()
                .map(product -> responseMapper.toResponse(
                        product, productImageRepository.findByProductId(product.getId())))
                .toList();
    }

    @Transactional
    public ProductResponse update(UUID ownerAccountId, UUID id, ProductRequest request) {
        validateRequest(request);
        validateCategoryOwnership(ownerAccountId, request);
        Product product = productLookup.findOwned(ownerAccountId, id);
        Category category = categoryService.resolveForProduct(
                ownerAccountId, request.categoryId(), request.categoryName());
        product.update(ProductDetails.from(request));
        product.assignCategory(category);
        List<ProductImage> images = new ArrayList<>(productImageRepository.findByProductId(product.getId()));
        images.addAll(storeImages(product.getId(), request.images()));
        return responseMapper.toResponse(product, images);
    }

    @Transactional
    public void deleteLogically(UUID ownerAccountId, UUID id) {
        Product product = productLookup.findOwned(ownerAccountId, id);
        product.deleteLogically(Instant.now());
    }

    private void validateRequest(ProductRequest request) {
        if (request.name() == null || request.name().isBlank()) {
            throw new InvalidProductException("El nombre del producto es obligatorio");
        }
        if (request.price() == null || request.price().signum() < 0) {
            throw new InvalidProductException("El precio del producto debe ser mayor o igual a cero");
        }
        if (request.currency() == null) {
            throw new InvalidProductException("La moneda del producto es obligatoria");
        }
        if (request.stock() != null && request.stock() < 0) {
            throw new InvalidProductException("El stock del producto no puede ser negativo");
        }
    }

    private void validateCategoryOwnership(UUID ownerAccountId, ProductRequest request) {
        if (ownerAccountId == null && hasCategoryData(request)) {
            throw new InvalidProductException("El producto debe tener un dueño para tener una categoría");
        }
    }

    private boolean hasCategoryData(ProductRequest request) {
        return hasText(request.categoryId()) || hasText(request.categoryName());
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private List<ProductImage> storeImages(UUID productId, List<MultipartFile> files) {
        if (files == null || files.isEmpty()) {
            return List.of();
        }
        List<ProductImage> images = new ArrayList<>();
        for (MultipartFile file : files) {
            if (file == null || file.isEmpty()) {
                continue;
            }
            UUID imageId = UUID.randomUUID();
            StoredImage stored = imageStorage.store(productId, imageId, file);
            images.add(ProductImage.of(imageId, productId, stored.objectKey(), stored.contentType()));
        }
        if (images.isEmpty()) {
            return List.of();
        }
        return productImageRepository.saveAll(images);
    }
}
