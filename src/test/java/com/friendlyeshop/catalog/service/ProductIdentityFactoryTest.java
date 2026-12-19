package com.friendlyeshop.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.friendlyeshop.catalog.model.Category;
import com.friendlyeshop.catalog.model.Product;
import com.friendlyeshop.catalog.model.dto.in.ProductDetails;
import com.friendlyeshop.catalog.model.enums.Currency;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ProductIdentityFactoryTest {

    private static final UUID OWNER = UUID.randomUUID();

    private static final String PUBLIC_ID = "7dK2mQ9xPz1A";

    private static final String SLUG = "zapatillas";

    @Mock
    private ProductPublicIdGenerator publicIdGenerator;

    @Mock
    private ProductSlugGenerator slugGenerator;

    private ProductIdentityFactory factory;

    @BeforeEach
    void setUp() {
        factory = new ProductIdentityFactory(publicIdGenerator, slugGenerator);
    }

    @Test
    void buildsProductWithGeneratedIdentityAndCategory() {
        ProductDetails details = new ProductDetails("Zapatillas", null, new BigDecimal("10.00"), Currency.ARS, 3);
        Category category = Category.create(OWNER, "Calzado");
        when(publicIdGenerator.next()).thenReturn(PUBLIC_ID);
        when(slugGenerator.fromName("Zapatillas")).thenReturn(SLUG);

        Product product = factory.openNew(OWNER, details, category);

        assertThat(product.getPublicId()).isEqualTo(PUBLIC_ID);
        assertThat(product.getSlug()).isEqualTo(SLUG);
        assertThat(product.getCategory()).isSameAs(category);
        verify(publicIdGenerator).next();
        verify(slugGenerator).fromName("Zapatillas");
    }

    @Test
    void buildsProductWithoutCategoryWhenAbsent() {
        ProductDetails details = new ProductDetails("Zapatillas", null, new BigDecimal("10.00"), Currency.ARS, null);
        when(publicIdGenerator.next()).thenReturn(PUBLIC_ID);
        when(slugGenerator.fromName("Zapatillas")).thenReturn(SLUG);

        Product product = factory.openNew(null, details, null);

        assertThat(product.getPublicId()).isEqualTo(PUBLIC_ID);
        assertThat(product.getSlug()).isEqualTo(SLUG);
        assertThat(product.getOwnerAccountId()).isNull();
        assertThat(product.getCategory()).isNull();
    }
}
