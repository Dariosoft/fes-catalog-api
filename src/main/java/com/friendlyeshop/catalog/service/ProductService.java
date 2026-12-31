package com.friendlyeshop.catalog.service;

import com.friendlyeshop.catalog.client.storage.ImageStorage;
import com.friendlyeshop.catalog.client.storage.StoredImage;
import com.friendlyeshop.catalog.exception.InvalidProductException;
import com.friendlyeshop.catalog.exception.InvalidProductImageException;
import com.friendlyeshop.catalog.mapper.ProductResponseMapper;
import com.friendlyeshop.catalog.model.Category;
import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.model.ProductImage;
import com.friendlyeshop.catalog.model.dto.in.ProductDetails;
import com.friendlyeshop.catalog.model.dto.request.ProductRequest;
import com.friendlyeshop.catalog.model.dto.out.ProductLookupResponse;
import com.friendlyeshop.catalog.model.dto.out.ProductPageResponse;
import com.friendlyeshop.catalog.model.dto.out.ProductResponse;
import com.friendlyeshop.catalog.repository.ProductImageRepository;
import com.friendlyeshop.catalog.repository.ProductRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
public class ProductService {

    private static final long MAX_IMAGE_BYTES = 10_485_760L;

    private static final Set<String> ALLOWED_IMAGE_TYPES =
            Set.of("image/png", "image/jpeg", "image/jpg", "image/webp");

    private static final String INVALID_IMAGE_TYPE_MESSAGE = "Cada imagen debe ser PNG, JPG o WebP.";

    private static final String INVALID_IMAGE_SIZE_MESSAGE = "Cada imagen no puede superar los 10 MB.";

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

    @Transactional(readOnly = true)
    public ProductLookupResponse lookup(UUID ownerAccountId, UUID productId) {
        Product product = productLookup.findOwned(ownerAccountId, productId);
        return ProductLookupResponse.from(product);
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
        List<ProductImage> existing = new ArrayList<>(productImageRepository.findByProductId(product.getId()));
        List<ProductImage> removed = selectRemovedImages(existing, request.removeImageIds());
        existing.removeAll(removed);
        List<ProductImage> stored = storeImages(product.getId(), request.images());
        if (!removed.isEmpty()) {
            productImageRepository.deleteAll(removed);
            removed.forEach(image -> imageStorage.delete(image.getObjectKey()));
        }
        List<ProductImage> images = new ArrayList<>(existing);
        images.addAll(stored);
        return responseMapper.toResponse(product, images);
    }

    @Transactional
    public void deleteLogically(UUID ownerAccountId, UUID id) {
        Product product = productLookup.findOwned(ownerAccountId, id);
        product.deleteLogically(Instant.now());
        List<ProductImage> images = new ArrayList<>(productImageRepository.findByProductId(product.getId()));
        if (!images.isEmpty()) {
            productImageRepository.deleteAll(images);
            images.forEach(image -> imageStorage.delete(image.getObjectKey()));
        }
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
        validateImages(request.images());
    }

    private void validateImages(List<MultipartFile> images) {
        if (images == null) {
            return;
        }
        for (MultipartFile image : images) {
            if (image == null || image.isEmpty()) {
                continue;
            }
            String contentType = image.getContentType();
            if (contentType == null || !ALLOWED_IMAGE_TYPES.contains(contentType.toLowerCase(Locale.ROOT))) {
                throw new InvalidProductImageException(INVALID_IMAGE_TYPE_MESSAGE);
            }
            if (image.getSize() > MAX_IMAGE_BYTES) {
                throw new InvalidProductImageException(INVALID_IMAGE_SIZE_MESSAGE);
            }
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

    private List<ProductImage> selectRemovedImages(List<ProductImage> existing, List<UUID> removeImageIds) {
        if (removeImageIds == null || removeImageIds.isEmpty()) {
            return List.of();
        }
        Set<UUID> ids = new HashSet<>(removeImageIds);
        return existing.stream()
                .filter(image -> ids.contains(image.getId()))
                .toList();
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
