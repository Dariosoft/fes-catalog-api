package com.friendlyeshop.catalog.service;

import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.repository.ProductRepository;
import java.util.function.Supplier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
public class ProductRegistrar {

    private static final int MAX_REGISTRATION_ATTEMPTS = 10;

    private static final String PUBLIC_ID_UNIQUE_INDEX = "products_public_id_unique_idx";

    private final ProductRepository productRepository;

    public ProductRegistrar(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    public Product register(Supplier<Product> productFactory) {
        DataIntegrityViolationException lastCollision = null;
        for (int attempt = 0; attempt < MAX_REGISTRATION_ATTEMPTS; attempt++) {
            Product product = productFactory.get();
            try {
                return productRepository.saveAndFlush(product);
            } catch (DataIntegrityViolationException collision) {
                if (!isPublicIdCollision(collision)) {
                    throw collision;
                }
                lastCollision = collision;
            }
        }
        throw new IllegalStateException("Unable to persist product with a unique public id", lastCollision);
    }

    private boolean isPublicIdCollision(Throwable failure) {
        Throwable current = failure;
        while (current != null) {
            String message = current.getMessage();
            if (message != null && message.contains(PUBLIC_ID_UNIQUE_INDEX)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
