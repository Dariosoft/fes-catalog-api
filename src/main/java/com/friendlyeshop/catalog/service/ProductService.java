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
import com.friendlyeshop.catalog.model.dto.out.ProductPageResponse;
import com.friendlyeshop.catalog.model.dto.out.ProductResponse;
import com.friendlyeshop.catalog.repository.ProductImageRepository;
import com.friendlyeshop.catalog.repository.ProductRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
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

    private final ProductIdentityFactory productIdentityFactory;

    private final ProductSlugGenerator productSlugGenerator;

    private final ProductRegistrar productRegistrar;

    public ProductService(ProductRepository productRepository, ProductImageRepository productImageRepository,
            ImageStorage imageStorage, ProductResponseMapper responseMapper, ProductLookup productLookup,
            CategoryService categoryService, ProductIdentityFactory productIdentityFactory,
            ProductSlugGenerator productSlugGenerator, ProductRegistrar productRegistrar) {
        this.productRepository = productRepository;
        this.productImageRepository = productImageRepository;
        this.imageStorage = imageStorage;
        this.responseMapper = responseMapper;
        this.productLookup = productLookup;
        this.categoryService = categoryService;
        this.productIdentityFactory = productIdentityFactory;
        this.productSlugGenerator = productSlugGenerator;
        this.productRegistrar = productRegistrar;
    }

    @Transactional
    public ProductResponse create(UUID ownerAccountId, ProductRequest request) {
        validateRequest(request);
        validateCategoryOwnership(ownerAccountId, request);
        Category category = categoryService.resolveForProduct(
                ownerAccountId, request.categoryId(), request.categoryName());
        Product product = productRegistrar.register(() -> productIdentityFactory.openNew(
                ownerAccountId, ProductDetails.from(request), category));
        List<ProductImage> images = storeImages(product.getId(), request.images());
        return responseMapper.toResponse(product, images);
    }

    @Transactional(readOnly = true)
    public ProductPageResponse list(UUID ownerAccountId, String name, String rawPage, String rawSize) {
        int size = PaginationPolicy.normalizeSize(rawSize);
        int page = PaginationPolicy.normalizePage(rawPage);
        String filter = normalizeName(name);
        Page<Product> result = findPage(ownerAccountId, filter, page, size);
        if (result.getTotalElements() > 0 && page > result.getTotalPages()) {
            page = result.getTotalPages();
            result = findPage(ownerAccountId, filter, page, size);
        }
        if (result.isEmpty()) {
            return ProductPageResponse.from(List.of(), page, size, 0, 0);
        }
        return responseMapper.toProductPage(result.getContent(), imagesByProductId(result.getContent()),
                page, size, result.getTotalElements(), result.getTotalPages());
    }

    @Transactional
    public ProductResponse update(UUID ownerAccountId, UUID id, ProductRequest request) {
        validateRequest(request);
        validateCategoryOwnership(ownerAccountId, request);
        Product product = productLookup.findOwned(ownerAccountId, id);
        Category category = categoryService.resolveForProduct(
                ownerAccountId, request.categoryId(), request.categoryName());
        String slug = productSlugGenerator.fromName(request.name());
        product.update(ProductDetails.from(request), slug);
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

    private Page<Product> findPage(UUID ownerAccountId, String name, int page, int size) {
        Pageable pageable = PaginationPolicy.sortedPageable(page, size);
        return name == null
                ? productRepository.findByOwnerAccountIdAndDeletedAtIsNull(ownerAccountId, pageable)
                : productRepository.findByOwnerAccountIdAndNameContainingIgnoreCaseAndDeletedAtIsNull(
                        ownerAccountId, name, pageable);
    }

    private Map<UUID, List<ProductImage>> imagesByProductId(List<Product> products) {
        List<UUID> productIds = products.stream()
                .map(Product::getId)
                .toList();
        return productImageRepository.findByProductIdIn(productIds).stream()
                .collect(Collectors.groupingBy(ProductImage::getProductId));
    }

    private String normalizeName(String name) {
        if (name == null) {
            return null;
        }
        String trimmed = name.trim();
        return trimmed.isEmpty() ? null : trimmed;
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
