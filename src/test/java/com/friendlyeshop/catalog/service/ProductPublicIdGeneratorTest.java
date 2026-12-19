package com.friendlyeshop.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.friendlyeshop.catalog.repository.ProductRepository;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ProductPublicIdGeneratorTest {

    @Mock
    private ProductRepository productRepository;

    private ProductPublicIdGenerator generator;

    @BeforeEach
    void setUp() {
        generator = new ProductPublicIdGenerator(productRepository);
    }

    @Test
    void generatesTwelveBase62CharactersWhenCandidateIsFree() {
        when(productRepository.existsByPublicId(anyString())).thenReturn(false);

        String publicId = generator.next();

        assertThat(publicId).hasSize(12).matches("^[0-9A-Za-z]{12}$");
        verify(productRepository).existsByPublicId(publicId);
    }

    @Test
    void retriesWhenFirstCandidateIsTaken() {
        when(productRepository.existsByPublicId(anyString())).thenReturn(true, false);

        String publicId = generator.next();

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(productRepository, times(2)).existsByPublicId(captor.capture());
        assertThat(publicId).matches("^[0-9A-Za-z]{12}$");
        assertThat(publicId).isEqualTo(captor.getAllValues().get(1));
    }

    @Test
    void failsAfterTenTakenAttempts() {
        when(productRepository.existsByPublicId(anyString())).thenReturn(true);

        assertThatThrownBy(generator::next)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Unable to generate a unique public id");
        verify(productRepository, times(10)).existsByPublicId(anyString());
    }

    @Test
    void neverReturnsCharactersOutsideBase62() {
        when(productRepository.existsByPublicId(anyString())).thenReturn(false);
        List<String> generated = new ArrayList<>();

        for (int i = 0; i < 100; i++) {
            generated.add(generator.next());
        }

        assertThat(generated).allMatch(value -> value.matches("^[0-9A-Za-z]{12}$"));
    }
}
