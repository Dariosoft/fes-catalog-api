package com.friendlyeshop.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class ProductSlugGeneratorTest {

    private final ProductSlugGenerator generator = new ProductSlugGenerator();

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "!!!$$$***", "---"})
    void fallsBackToProductoWhenNoValidCharactersRemain(String name) {
        assertThat(generator.fromName(name)).isEqualTo("producto");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Café con Leche", "Cafe con Leche", "CAFÉ   con   LECHE"})
    void normalizesAccentsCaseAndSpaces(String name) {
        assertThat(generator.fromName(name)).isEqualTo("cafe-con-leche");
    }

    @Test
    void translatesNWithTildeCedillaAndOtherAccents() {
        assertThat(generator.fromName("Ñandú & Cía — Ça va")).isEqualTo("nandu-cia-ca-va");
        assertThat(generator.fromName("ÁÉÍÓÚÜ")).isEqualTo("aeiouu");
    }

    @Test
    void collapsesSymbolsAndTrimsOuterHyphens() {
        assertThat(generator.fromName("  --Zapatillas__Running 2026-- ")).isEqualTo("zapatillas-running-2026");
    }

    @Test
    void isDeterministic() {
        String first = generator.fromName("Zapatillas Running Pro 2026");
        String second = generator.fromName("Zapatillas Running Pro 2026");

        assertThat(first).isEqualTo(second).isEqualTo("zapatillas-running-pro-2026");
    }

    @Test
    void truncatesToTwoHundredCharacters() {
        String slug = generator.fromName("a".repeat(300));

        assertThat(slug).hasSize(200).isEqualTo("a".repeat(200));
    }

    @Test
    void trimsTrailingHyphenAfterTruncation() {
        String slug = generator.fromName("a".repeat(199) + " b");

        assertThat(slug).isEqualTo("a".repeat(199));
        assertThat(slug).hasSize(199);
    }
}
