package com.friendlyeshop.catalog.service;

import com.friendlyeshop.catalog.model.Category;
import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.model.dto.in.ProductDetails;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class ProductIdentityFactory {

    private final ProductPublicIdGenerator publicIdGenerator;

    private final ProductSlugGenerator slugGenerator;

    public ProductIdentityFactory(ProductPublicIdGenerator publicIdGenerator,
            ProductSlugGenerator slugGenerator) {
        this.publicIdGenerator = publicIdGenerator;
        this.slugGenerator = slugGenerator;
    }

    public Product openNew(UUID ownerAccountId, ProductDetails details, Category category) {
        String publicId = publicIdGenerator.next();
        String slug = slugGenerator.fromName(details.name());
        Product product = Product.openNew(ownerAccountId, details, publicId, slug);
        if (category != null) {
            product.assignCategory(category);
        }
        return product;
    }
}
