package com.hexaware.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class BulkStockUpdateRequest {
    
    @NotEmpty(message = "Stock updates list cannot be empty")
    @Valid
    private List<StockUpdateItem> stockUpdates;
    
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class StockUpdateItem {
        
        @jakarta.validation.constraints.NotBlank(message = "Product ID is required")
        private String productId;
        
        @jakarta.validation.constraints.NotNull(message = "Quantity is required")
        @jakarta.validation.constraints.Min(value = 0, message = "Quantity cannot be negative")
        private Integer quantity;
    }
}