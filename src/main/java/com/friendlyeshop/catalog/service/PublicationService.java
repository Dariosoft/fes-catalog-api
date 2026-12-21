package com.friendlyeshop.catalog.service;

import com.friendlyeshop.catalog.exception.ProductNotFoundException;
import com.friendlyeshop.catalog.mapper.ProductResponseMapper;
import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.model.ProductImage;
import com.friendlyeshop.catalog.model.dto.in.ProductDetails;
import com.friendlyeshop.catalog.model.dto.out.ProductResponse;
import com.friendlyeshop.catalog.model.dto.request.PublicationRequest;
import com.friendlyeshop.catalog.model.dto.out.PublicationDetailResponse;
import com.friendlyeshop.catalog.model.dto.out.PublicationPageResponse;
import com.friendlyeshop.catalog.model.dto.request.PublishCatalogRequest;
import com.friendlyeshop.catalog.model.dto.out.PublishCatalogResponse;
import com.friendlyeshop.catalog.model.enums.ProductStage;
import com.friendlyeshop.catalog.repository.CategoryRepository;
import com.friendlyeshop.catalog.repository.ProductImageRepository;
import com.friendlyeshop.catalog.repository.ProductRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PublicationService {

    private static final int MINIMUM_STOCK = 0;

    private static final String PUBLICATION_NOT_FOUND = "La publicación no existe";

    private final ProductRepository productRepository;

    private final ProductImageRepository productImageRepository;

    private final CategoryRepository categoryRepository;

    private final ProductResponseMapper responseMapper;

    private final ProductLookup productLookup;

    private final PublicationReferenceParser referenceParser;

    private final ProductIdentityFactory productIdentityFactory;

    private final ProductRegistrar productRegistrar;

    public PublicationService(ProductRepository productRepository,
            ProductImageRepository productImageRepository, CategoryRepository categoryRepository,
            ProductResponseMapper responseMapper, ProductLookup productLookup,
            PublicationReferenceParser referenceParser, ProductIdentityFactory productIdentityFactory,
            ProductRegistrar productRegistrar) {
        this.productRepository = productRepository;
        this.productImageRepository = productImageRepository;
        this.categoryRepository = categoryRepository;
        this.responseMapper = responseMapper;
        this.productLookup = productLookup;
        this.referenceParser = referenceParser;
        this.productIdentityFactory = productIdentityFactory;
        this.productRegistrar = productRegistrar;
    }

    @Transactional(readOnly = true)
    public PublicationPageResponse list(String name, String rawPage, String rawSize, String rawSellerAccountId) {
        int size = PaginationPolicy.normalizeSize(rawSize);
        int page = PaginationPolicy.normalizePage(rawPage);
        String filter = normalizeName(name);
        String rawSeller = normalizeName(rawSellerAccountId);
        UUID sellerAccountId = null;
        if (rawSeller != null) {
            try {
                sellerAccountId = UUID.fromString(rawSeller);
            } catch (IllegalArgumentException invalidSeller) {
                return responseMapper.toPublicationPage(List.of(), Map.of(), page, size, 0, 0);
            }
        }
        Page<Product> result = findPage(filter, sellerAccountId, page, size);
        if (result.getTotalElements() > 0 && page > result.getTotalPages()) {
            page = result.getTotalPages();
            result = findPage(filter, sellerAccountId, page, size);
        }
        boolean hasCategories = sellerAccountId != null
                && categoryRepository.existsByOwnerAccountId(sellerAccountId);
        if (result.isEmpty()) {
            return responseMapper.toPublicationPage(List.of(), Map.of(), page, size, 0, 0, hasCategories);
        }
        return responseMapper.toPublicationPage(result.getContent(), imagesByProductId(result.getContent()),
                page, size, result.getTotalElements(), result.getTotalPages(), hasCategories);
    }

    @Transactional
    public ProductResponse publish(UUID ownerAccountId, UUID id) {
        Product product = productLookup.findOwned(ownerAccountId, id);
        product.publish();
        return responseMapper.toResponse(product, productImageRepository.findByProductId(product.getId()));
    }

    @Transactional
    public ProductResponse unpublish(UUID ownerAccountId, UUID id) {
        Product product = productLookup.findOwned(ownerAccountId, id);
        product.unpublish();
        return responseMapper.toResponse(product, productImageRepository.findByProductId(product.getId()));
    }

    @Transactional(readOnly = true)
    public PublicationDetailResponse detail(String ref) {
        String publicId = referenceParser.extractPublicId(ref)
                .orElseThrow(() -> new ProductNotFoundException(PUBLICATION_NOT_FOUND));
        Product product = productRepository.findPublicByPublicId(publicId, ProductStage.PUBLISHED, MINIMUM_STOCK)
                .orElseThrow(() -> new ProductNotFoundException(PUBLICATION_NOT_FOUND));
        List<ProductImage> images = productImageRepository.findByProductId(product.getId());
        return responseMapper.toPublicationDetail(product, images);
    }

    @Transactional
    public PublishCatalogResponse publishCatalog(UUID ownerAccountId, PublishCatalogRequest request) {
        int published = publishOwnerlessProducts(ownerAccountId, request);
        published += publishAccountDrafts(ownerAccountId);
        return PublishCatalogResponse.from(published);
    }

    private int publishOwnerlessProducts(UUID ownerAccountId, PublishCatalogRequest request) {
        if (request == null || request.products() == null || request.products().isEmpty()) {
            return 0;
        }
        for (PublicationRequest item : request.products()) {
            ProductDetails details = new ProductDetails(item.name(), null, item.price(), item.currency(),
                    item.stock());
            productRegistrar.register(() -> {
                Product product = productIdentityFactory.openNew(null, details, null);
                product.takeOwnership(ownerAccountId);
                product.publish();
                return product;
            });
        }
        return request.products().size();
    }

    private int publishAccountDrafts(UUID ownerAccountId) {
        List<Product> drafts = productRepository
                .findByOwnerAccountIdAndStageAndDeletedAtIsNull(ownerAccountId, ProductStage.DRAFT);
        for (Product draft : drafts) {
            draft.publish();
        }
        return drafts.size();
    }

    private Page<Product> findPage(String name, UUID sellerAccountId, int page, int size) {
        if (sellerAccountId == null) {
            Pageable pageable = PaginationPolicy.sortedPageable(page, size);
            return name == null
                    ? productRepository.findPublished(ProductStage.PUBLISHED, MINIMUM_STOCK, pageable)
                    : productRepository.findPublishedByName(ProductStage.PUBLISHED, MINIMUM_STOCK, name, pageable);
        }
        Pageable pageable = PaginationPolicy.pageable(page, size);
        return name == null
                ? productRepository.findPublishedBySeller(ProductStage.PUBLISHED, MINIMUM_STOCK, sellerAccountId,
                        pageable)
                : productRepository.findPublishedBySellerAndName(ProductStage.PUBLISHED, MINIMUM_STOCK,
                        sellerAccountId, name, pageable);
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
}
