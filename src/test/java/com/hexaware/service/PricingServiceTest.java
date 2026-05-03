package com.hexaware.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PricingServiceTest {

    private PricingService pricingService;

    @BeforeEach
    void setUp() {
        pricingService = new PricingService();
    }

    @Test
    void calculateDiscount_whenQuantityIsGreaterThan10_returnsTenPercentOfPrice() {
        // Arrange
        double price = 100.0;
        int quantity = 15;

        // Act
        double discount = pricingService.calculateDiscount(price, quantity);

        // Assert
        assertThat(discount).isEqualTo(10.0);
    }

    @Test
    void calculateDiscount_whenQuantityIs11_returnsTenPercentOfPrice() {
        // Arrange
        double price = 200.0;
        int quantity = 11;

        // Act
        double discount = pricingService.calculateDiscount(price, quantity);

        // Assert
        assertThat(discount).isEqualTo(20.0);
    }

    @Test
    void calculateDiscount_whenQuantityIsExactly10_returnsZeroDiscount() {
        // Arrange
        double price = 100.0;
        int quantity = 10;

        // Act
        double discount = pricingService.calculateDiscount(price, quantity);

        // Assert
        assertThat(discount).isEqualTo(0.0);
    }

    @Test
    void calculateDiscount_whenQuantityIsLessThan10_returnsZeroDiscount() {
        // Arrange
        double price = 100.0;
        int quantity = 5;

        // Act
        double discount = pricingService.calculateDiscount(price, quantity);

        // Assert
        assertThat(discount).isEqualTo(0.0);
    }

    @Test
    void calculateDiscount_whenQuantityIsZero_returnsZeroDiscount() {
        // Arrange
        double price = 100.0;
        int quantity = 0;

        // Act
        double discount = pricingService.calculateDiscount(price, quantity);

        // Assert
        assertThat(discount).isEqualTo(0.0);
    }

    @Test
    void calculateDiscount_whenPriceIsZero_returnsZeroDiscount() {
        // Arrange
        double price = 0.0;
        int quantity = 20;

        // Act
        double discount = pricingService.calculateDiscount(price, quantity);

        // Assert
        assertThat(discount).isEqualTo(0.0);
    }
}
