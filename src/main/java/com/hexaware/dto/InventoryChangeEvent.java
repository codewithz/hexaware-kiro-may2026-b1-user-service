package com.hexaware.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class InventoryChangeEvent {
    
    private String eventId;
    private String eventType; // STOCK_RESERVED, STOCK_RELEASED, STOCK_UPDATED
    private String productId;
    private Integer previousAvailableQuantity;
    private Integer newAvailableQuantity;
    private Integer quantityChange;
    private String orderId; // Optional, for reservation events
    private LocalDateTime timestamp;
    private String source; // inventory-service
    
    public static InventoryChangeEvent stockReserved(String productId, Integer previousAvailable, 
                                                   Integer newAvailable, String orderId) {
        return new InventoryChangeEvent(
            java.util.UUID.randomUUID().toString(),
            "STOCK_RESERVED",
            productId,
            previousAvailable,
            newAvailable,
            newAvailable - previousAvailable,
            orderId,
            LocalDateTime.now(),
            "inventory-service"
        );
    }
    
    public static InventoryChangeEvent stockReleased(String productId, Integer previousAvailable, 
                                                   Integer newAvailable, String orderId) {
        return new InventoryChangeEvent(
            java.util.UUID.randomUUID().toString(),
            "STOCK_RELEASED",
            productId,
            previousAvailable,
            newAvailable,
            newAvailable - previousAvailable,
            orderId,
            LocalDateTime.now(),
            "inventory-service"
        );
    }
    
    public static InventoryChangeEvent stockUpdated(String productId, Integer previousAvailable, 
                                                  Integer newAvailable) {
        return new InventoryChangeEvent(
            java.util.UUID.randomUUID().toString(),
            "STOCK_UPDATED",
            productId,
            previousAvailable,
            newAvailable,
            newAvailable - previousAvailable,
            null,
            LocalDateTime.now(),
            "inventory-service"
        );
    }
}