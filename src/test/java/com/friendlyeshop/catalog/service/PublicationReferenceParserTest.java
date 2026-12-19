package com.friendlyeshop.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class PublicationReferenceParserTest {

    private static final String PUBLIC_ID = "7dK2mQ9xPz1A";

    private final PublicationReferenceParser parser = new PublicationReferenceParser();

    @Test
    void extractsPublicIdFromBareReference() {
        assertThat(parser.extractPublicId(PUBLIC_ID)).contains(PUBLIC_ID);
    }

    @Test
    void extractsPublicIdAfterLastHyphenIgnoringSlug() {
        assertThat(parser.extractPublicId("zapatillas-running-2026-" + PUBLIC_ID)).contains(PUBLIC_ID);
        assertThat(parser.extractPublicId("otro-slug-" + PUBLIC_ID)).contains(PUBLIC_ID);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "short", "1234567890abc", "1234567890a$", "abc_defghijk"})
    void rejectsBlankAndInvalidFormats(String ref) {
        assertThat(parser.extractPublicId(ref)).isEqualTo(Optional.empty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"-" + PUBLIC_ID, "slug-", "slug--"})
    void rejectsEmptySlugOrMissingPublicId(String ref) {
        assertThat(parser.extractPublicId(ref)).isEqualTo(Optional.empty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"550e8400-e29b-41d4-a716-446655440000", "00000000-0000-0000-0000-446655440000"})
    void rejectsUuidFormats(String ref) {
        assertThat(parser.extractPublicId(ref)).isEqualTo(Optional.empty());
    }

    @Test
    void rejectsUppercaseUuidFormat() {
        assertThat(parser.extractPublicId("550E8400-E29B-41D4-A716-446655440000")).isEmpty();
    }
}
