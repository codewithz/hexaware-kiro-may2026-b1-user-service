package com.hexaware.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class StockReservationResponse {
    
    private Long reservationId;
    private String productId;
    private String orderId;
    private Integer reservedQuantity;
    private String status;
    private LocalDateTime expiresAt;
    private LocalDateTime createdAt;
}