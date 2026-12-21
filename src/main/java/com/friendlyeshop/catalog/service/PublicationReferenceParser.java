package com.friendlyeshop.catalog.service;

import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class PublicationReferenceParser {

    private static final Pattern PUBLIC_ID_PATTERN = Pattern.compile("^[0-9A-Za-z]{12}$");

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    public Optional<String> extractPublicId(String ref) {
        if (ref == null || ref.isBlank()) {
            return Optional.empty();
        }
        if (UUID_PATTERN.matcher(ref).matches()) {
            return Optional.empty();
        }
        int lastDash = ref.lastIndexOf('-');
        if (lastDash >= 0) {
            if (ref.substring(0, lastDash).isEmpty()) {
                return Optional.empty();
            }
            return validPublicId(ref.substring(lastDash + 1));
        }
        return validPublicId(ref);
    }

    private Optional<String> validPublicId(String publicId) {
        if (!PUBLIC_ID_PATTERN.matcher(publicId).matches()) {
            return Optional.empty();
        }
        return Optional.of(publicId);
    }
}
