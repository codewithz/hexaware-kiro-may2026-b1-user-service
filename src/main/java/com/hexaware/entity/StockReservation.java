package com.hexaware.entity;

import jakarta.persistence.*;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "stock_reservations")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class StockReservation {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    @NotBlank(message = "Product ID is required")
    @Column(name = "product_id", nullable = false, length = 100)
    private String productId;
    
    @NotBlank(message = "Order ID is required")
    @Column(name = "order_id", nullable = false, length = 100)
    private String orderId;
    
    @NotNull(message = "Reserved quantity is required")
    @Min(value = 1, message = "Reserved quantity must be positive")
    @Column(name = "reserved_quantity", nullable = false)
    private Integer reservedQuantity;
    
    @NotNull(message = "Reservation status is required")
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ReservationStatus status;
    
    @Column(name = "expires_at")
    private LocalDateTime expiresAt;
    
    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
    
    public enum ReservationStatus {
        ACTIVE,
        RELEASED,
        EXPIRED
    }
    
    /**
     * Checks if the reservation has expired
     */
    public boolean isExpired() {
        return expiresAt != null && LocalDateTime.now().isAfter(expiresAt);
    }
    
    /**
     * Marks the reservation as released
     */
    public void release() {
        this.status = ReservationStatus.RELEASED;
    }
    
    /**
     * Marks the reservation as expired
     */
    public void expire() {
        this.status = ReservationStatus.EXPIRED;
    }
}