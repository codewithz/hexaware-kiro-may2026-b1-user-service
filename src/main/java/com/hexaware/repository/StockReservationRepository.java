package com.hexaware.repository;

import com.hexaware.entity.StockReservation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface StockReservationRepository extends JpaRepository<StockReservation, Long> {
    
    /**
     * Find active reservation by order ID
     */
    Optional<StockReservation> findByOrderIdAndStatus(String orderId, StockReservation.ReservationStatus status);
    
    /**
     * Find all active reservations for a product
     */
    List<StockReservation> findByProductIdAndStatus(String productId, StockReservation.ReservationStatus status);
    
    /**
     * Find expired reservations that need to be processed
     */
    @Query("SELECT r FROM StockReservation r WHERE r.status = 'ACTIVE' AND r.expiresAt < :currentTime")
    List<StockReservation> findExpiredReservations(@Param("currentTime") LocalDateTime currentTime);
    
    /**
     * Check if an active reservation exists for an order
     */
    boolean existsByOrderIdAndStatus(String orderId, StockReservation.ReservationStatus status);
}