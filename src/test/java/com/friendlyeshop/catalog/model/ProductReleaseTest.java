package com.friendlyeshop.catalog.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.friendlyeshop.catalog.model.dto.in.ProductDetails;
import com.friendlyeshop.catalog.model.enums.Currency;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProductReleaseTest {

    private static final UUID OWNER = UUID.randomUUID();

    private static final BigDecimal PRICE = new BigDecimal("1200.00");

    @Test
    void addsUnitsBackToStock() {
        Product product = productWithStock(5);

        product.release(3);

        assertThat(product.getStock()).isEqualTo(8);
    }

    @Test
    void unlimitedStockIsNotChanged() {
        Product product = productWithStock(null);

        product.release(3);

        assertThat(product.getStock()).isNull();
    }

    @Test
    void nonPositiveQuantityIsIgnored() {
        Product product = productWithStock(5);

        product.release(0);
        product.release(-2);

        assertThat(product.getStock()).isEqualTo(5);
    }

    @Test
    void clampsAtIntegerMaxValue() {
        Product product = productWithStock(Integer.MAX_VALUE);

        product.release(10);

        assertThat(product.getStock()).isEqualTo(Integer.MAX_VALUE);
    }

    private Product productWithStock(Integer stock) {
        return Product.openNew(OWNER, new ProductDetails("Zapatillas", null, PRICE, Currency.ARS, stock),
                "7dK2mQ9xPz1A", "zapatillas");
    }
}
