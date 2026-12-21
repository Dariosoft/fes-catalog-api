package com.friendlyeshop.catalog.service;

import com.friendlyeshop.catalog.repository.ProductRepository;
import java.security.SecureRandom;
import org.springframework.stereotype.Service;

@Service
public class ProductPublicIdGenerator {

    private static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

    private static final int PUBLIC_ID_LENGTH = 12;

    private static final int MAX_GENERATION_ATTEMPTS = 10;

    private final ProductRepository productRepository;

    private final SecureRandom random = new SecureRandom();

    public ProductPublicIdGenerator(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    public String next() {
        for (int attempt = 0; attempt < MAX_GENERATION_ATTEMPTS; attempt++) {
            String candidate = generateCandidate();
            if (!productRepository.existsByPublicId(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Unable to generate a unique public id");
    }

    private String generateCandidate() {
        StringBuilder candidate = new StringBuilder(PUBLIC_ID_LENGTH);
        for (int position = 0; position < PUBLIC_ID_LENGTH; position++) {
            candidate.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return candidate.toString();
    }
}
