package com.hexaware.controller;

import com.hexaware.dto.*;
import com.hexaware.service.InventoryService;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/inventory")
@Slf4j
public class InventoryController {
    
    private final InventoryService inventoryService;
    
    public InventoryController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }
    
    /**
     * Reserve stock for an order
     * POST /api/v1/inventory/reservations
     */
    @PostMapping("/reservations")
    public ResponseEntity<StockReservationResponse> reserveStock(
            @Valid @RequestBody StockReservationRequest request) {
        
        log.info("Received stock reservation request for product {} and order {}", 
                request.getProductId(), request.getOrderId());
        
        StockReservationResponse response = inventoryService.reserveStock(request);
        
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }
    
    /**
     * Release stock reservation
     * DELETE /api/v1/inventory/reservations
     */
    @DeleteMapping("/reservations")
    public ResponseEntity<Void> releaseReservation(
            @Valid @RequestBody StockReleaseRequest request) {
        
        log.info("Received stock release request for order {}", request.getOrderId());
        
        inventoryService.releaseReservation(request);
        
        return ResponseEntity.noContent().build();
    }
    
    /**
     * Bulk update stock levels
     * PUT /api/v1/inventory/bulk-update
     */
    @PutMapping("/bulk-update")
    public ResponseEntity<BulkStockUpdateResponse> bulkUpdateStock(
            @Valid @RequestBody BulkStockUpdateRequest request) {
        
        log.info("Received bulk stock update request for {} products", 
                request.getStockUpdates().size());
        
        BulkStockUpdateResponse response = inventoryService.bulkUpdateStock(request);
        
        return ResponseEntity.ok(response);
    }
    
    /**
     * Update stock for a single product
     * PUT /api/v1/inventory/products/{productId}
     */
    @PutMapping("/products/{productId}")
    public ResponseEntity<InventoryResponse> updateProductStock(
            @PathVariable String productId,
            @RequestParam Integer quantity) {
        
        log.info("Received stock update request for product {} with quantity {}", 
                productId, quantity);
        
        InventoryResponse response = inventoryService.updateProductStock(productId, quantity);
        
        return ResponseEntity.ok(response);
    }
    
    /**
     * Get current stock levels for a product
     * GET /api/v1/inventory/products/{productId}
     */
    @GetMapping("/products/{productId}")
    public ResponseEntity<InventoryResponse> getProductStock(@PathVariable String productId) {
        
        log.debug("Received request to get stock levels for product {}", productId);
        
        InventoryResponse response = inventoryService.getProductStock(productId);
        
        return ResponseEntity.ok(response);
    }
}