package com.friendlyeshop.catalog.service;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class ProductSlugGenerator {

    private static final Pattern DIACRITICS = Pattern.compile("\\p{M}");

    private static final Pattern NON_ALPHANUMERIC = Pattern.compile("[^a-z0-9]+");

    private static final String FALLBACK_SLUG = "producto";

    private static final int MAX_LENGTH = 200;

    public String fromName(String name) {
        if (name == null || name.isEmpty()) {
            return FALLBACK_SLUG;
        }
        String withoutDiacritics = DIACRITICS.matcher(
                Normalizer.normalize(name, Normalizer.Form.NFD)).replaceAll("");
        String lowerCase = withoutDiacritics.toLowerCase(Locale.ROOT);
        String dashed = NON_ALPHANUMERIC.matcher(lowerCase).replaceAll("-");
        String truncated = truncatedSlug(trimHyphens(dashed));
        return truncated.isEmpty() ? FALLBACK_SLUG : truncated;
    }

    private String truncatedSlug(String slug) {
        if (slug.length() <= MAX_LENGTH) {
            return slug;
        }
        return trimHyphens(slug.substring(0, MAX_LENGTH));
    }

    private static String trimHyphens(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && value.charAt(start) == '-') {
            start++;
        }
        while (end > start && value.charAt(end - 1) == '-') {
            end--;
        }
        return value.substring(start, end);
    }
}
