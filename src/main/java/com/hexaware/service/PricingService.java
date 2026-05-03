package com.hexaware.service;

/**
 * Service for calculating product pricing adjustments such as quantity-based discounts.
 */
public class PricingService {

    /**
     * Calculates a quantity-based discount amount for a given unit price.
     *
     * <p>A 10% discount is applied when {@code quantity} exceeds 10 units;
     * otherwise no discount is applied.
     *
     * @param price    the unit price of the product; must be non-negative
     * @param quantity the number of units being purchased
     * @return the discount amount (i.e. {@code price * 0.1} when {@code quantity > 10},
     *         or {@code 0.0} otherwise)
     */
    public double calculateDiscount(double price, int quantity) {
        return quantity > 10 ? price * 0.1 : 0.0;
    } 

    /**
     * Calculates the tax amount for a given price.
     *
     * <p>The tax amount is computed by multiplying the price by the tax rate.
     *
     * @param price    the base price of the product; must be non-negative
     * @param taxRate  the tax rate as a decimal (e.g., 0.1 for 10%); must be non-negative
     * @return the tax amount (i.e. {@code price * taxRate})
     */
    public double calculateTax(double price, double taxRate) {
        return price * taxRate;
    }

}