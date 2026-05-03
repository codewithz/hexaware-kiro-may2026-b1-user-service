package com.hexaware.entity;

import jakarta.persistence.*;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "inventory")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Inventory {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    @NotBlank(message = "Product ID is required")
    @Column(name = "product_id", nullable = false, unique = true, length = 100)
    private String productId;
    
    @NotNull(message = "Total quantity is required")
    @Min(value = 0, message = "Total quantity cannot be negative")
    @Column(name = "total_quantity", nullable = false)
    private Integer totalQuantity;
    
    @NotNull(message = "Reserved quantity is required")
    @Min(value = 0, message = "Reserved quantity cannot be negative")
    @Column(name = "reserved_quantity", nullable = false)
    private Integer reservedQuantity;
    
    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
    
    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
    
    /**
     * Calculates available quantity (total - reserved)
     */
    public Integer getAvailableQuantity() {
        return totalQuantity - reservedQuantity;
    }
    
    /**
     * Checks if sufficient stock is available for reservation
     */
    public boolean canReserve(Integer quantity) {
        return getAvailableQuantity() >= quantity;
    }
    
    /**
     * Reserves stock by increasing reserved quantity
     */
    public void reserveStock(Integer quantity) {
        if (!canReserve(quantity)) {
            throw new IllegalStateException("Insufficient stock available for reservation");
        }
        this.reservedQuantity += quantity;
    }
    
    /**
     * Releases reserved stock by decreasing reserved quantity
     */
    public void releaseReservation(Integer quantity) {
        if (this.reservedQuantity < quantity) {
            throw new IllegalStateException("Cannot release more stock than reserved");
        }
        this.reservedQuantity -= quantity;
    }
    
    /**
     * Updates total quantity and adjusts reserved if necessary
     */
    public void updateTotalQuantity(Integer newTotalQuantity) {
        if (newTotalQuantity < 0) {
            throw new IllegalArgumentException("Total quantity cannot be negative");
        }
        
        // If new total is less than reserved, adjust reserved quantity
        if (newTotalQuantity < this.reservedQuantity) {
            this.reservedQuantity = newTotalQuantity;
        }
        
        this.totalQuantity = newTotalQuantity;
    }
}