package com.hexaware.service;

import com.hexaware.dto.*;
import com.hexaware.entity.Inventory;
import com.hexaware.entity.StockReservation;
import com.hexaware.exception.InsufficientStockException;
import com.hexaware.exception.InventoryNotFoundException;
import com.hexaware.exception.ReservationNotFoundException;
import com.hexaware.repository.InventoryRepository;
import com.hexaware.repository.StockReservationRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Core business logic for managing product inventory, stock reservations, and bulk stock updates.
 *
 * <p>All state-modifying operations are transactional and use pessimistic locking on the
 * {@code Inventory} record to prevent overselling under concurrent load. After each successful
 * state change, an {@link InventoryChangeEvent} is published to SQS via
 * {@link InventoryEventPublisher}; SQS failures are logged but never propagate to callers.
 */
@Service
@Slf4j
public class InventoryService {
    
    private final InventoryRepository inventoryRepository;
    private final StockReservationRepository reservationRepository;
    private final InventoryEventPublisher eventPublisher;
    
    public InventoryService(InventoryRepository inventoryRepository,
                          StockReservationRepository reservationRepository,
                          InventoryEventPublisher eventPublisher) {
        this.inventoryRepository = inventoryRepository;
        this.reservationRepository = reservationRepository;
        this.eventPublisher = eventPublisher;  
    }
    
    /**
     * Atomically reserves stock for an order using a pessimistic write lock.
     *
     * <p>Checks for a duplicate active reservation for the same {@code orderId} before
     * acquiring the lock. If sufficient stock is available, increments
     * {@code reservedQuantity} by the requested amount, persists a new
     * {@link StockReservation} record, and publishes a {@code STOCK_RESERVED} event to SQS.
     *
     * @param request the reservation request containing {@code productId}, {@code orderId},
     *                {@code quantity}, and {@code expirationMinutes}
     * @return a {@link StockReservationResponse} with the created reservation details,
     *         including the assigned {@code id}, {@code status}, and {@code expiresAt}
     * @throws IllegalStateException        if an ACTIVE reservation already exists for the given {@code orderId}
     * @throws InventoryNotFoundException   if no inventory record exists for the given {@code productId}
     * @throws InsufficientStockException   if {@code availableQuantity} is less than the requested {@code quantity}
     */
    @Transactional
    public StockReservationResponse reserveStock(StockReservationRequest request) {
        
        log.info("Attempting to reserve {} units of product {} for order {}", 
                request.getQuantity(), request.getProductId(), request.getOrderId());

                   
        
        // Check if reservation already exists for this order
        if (reservationRepository.existsByOrderIdAndStatus(request.getOrderId(), StockReservation.ReservationStatus.ACTIVE)) {
            throw new IllegalStateException("Active reservation already exists for order: " + request.getOrderId());
        }
        
        // Get inventory with lock to prevent concurrent modifications
        Inventory inventory = inventoryRepository.findByProductIdWithLock(request.getProductId())
            .orElseThrow(() -> new InventoryNotFoundException("Product not found: " + request.getProductId()));
        
        Integer previousAvailable = inventory.getAvailableQuantity();
        
        // Check if sufficient stock is available
        if (!inventory.canReserve(request.getQuantity())) {
            throw new InsufficientStockException(
                String.format("Insufficient stock for product %s. Available: %d, Requested: %d", 
                    request.getProductId(), inventory.getAvailableQuantity(), request.getQuantity()));
        }
        
        // Reserve the stock
        inventory.reserveStock(request.getQuantity());
        inventoryRepository.save(inventory);
        
        // Create reservation record
        StockReservation reservation = new StockReservation();
        reservation.setProductId(request.getProductId());
        reservation.setOrderId(request.getOrderId());
        reservation.setReservedQuantity(request.getQuantity());
        reservation.setStatus(StockReservation.ReservationStatus.ACTIVE);
        reservation.setExpiresAt(LocalDateTime.now().plusMinutes(request.getExpirationMinutes()));
        
        StockReservation savedReservation = reservationRepository.save(reservation);
        
        // Publish inventory change event
        Integer newAvailable = inventory.getAvailableQuantity();
        InventoryChangeEvent event = InventoryChangeEvent.stockReserved(
            request.getProductId(), previousAvailable, newAvailable, request.getOrderId());
        eventPublisher.publishInventoryChangeEvent(event);
        
        log.info("Successfully reserved {} units of product {} for order {}. Reservation ID: {}", 
                request.getQuantity(), request.getProductId(), request.getOrderId(), savedReservation.getId());
        
        return new StockReservationResponse(
            savedReservation.getId(),
            savedReservation.getProductId(),
            savedReservation.getOrderId(),
            savedReservation.getReservedQuantity(),
            savedReservation.getStatus().name(),
            savedReservation.getExpiresAt(),
            savedReservation.getCreatedAt()
        );
    }
    
    /**
     * Releases an active stock reservation for the given order, restoring the reserved
     * quantity back to available inventory.
     *
     * <p>Locates the ACTIVE reservation by {@code orderId}, acquires a pessimistic write
     * lock on the associated {@link Inventory} record, decrements {@code reservedQuantity}
     * by the reservation amount, marks the reservation as {@code RELEASED}, and publishes
     * a {@code STOCK_RELEASED} event to SQS.
     *
     * @param request the release request containing the {@code orderId} whose reservation
     *                should be released
     * @throws ReservationNotFoundException if no ACTIVE reservation exists for the given {@code orderId}
     * @throws InventoryNotFoundException   if the inventory record for the reservation's product no longer exists
     */
    @Transactional
    public void releaseReservation(StockReleaseRequest request) {
        log.info("Attempting to release reservation for order {}", request.getOrderId());
        
        // Find active reservation
        StockReservation reservation = reservationRepository.findByOrderIdAndStatus(
            request.getOrderId(), StockReservation.ReservationStatus.ACTIVE)
            .orElseThrow(() -> new ReservationNotFoundException("No active reservation found for order: " + request.getOrderId()));
        
        // Get inventory with lock
        Inventory inventory = inventoryRepository.findByProductIdWithLock(reservation.getProductId())
            .orElseThrow(() -> new InventoryNotFoundException("Product not found: " + reservation.getProductId()));
        
        Integer previousAvailable = inventory.getAvailableQuantity();
        
        // Release the reservation
        inventory.releaseReservation(reservation.getReservedQuantity());
        inventoryRepository.save(inventory);
        
        // Update reservation status
        reservation.release();
        reservationRepository.save(reservation);
        
        // Publish inventory change event
        Integer newAvailable = inventory.getAvailableQuantity();
        InventoryChangeEvent event = InventoryChangeEvent.stockReleased(
            reservation.getProductId(), previousAvailable, newAvailable, request.getOrderId());
        eventPublisher.publishInventoryChangeEvent(event);
        
        log.info("Successfully released reservation for order {}. Released {} units of product {}", 
                request.getOrderId(), reservation.getReservedQuantity(), reservation.getProductId());
    }
    
    /**
     * Processes a list of stock update items, setting each product's {@code totalQuantity}
     * to the requested value.
     *
     * <p>Each item is processed independently via {@link #updateProductStock(String, Integer)}.
     * Per-item failures are caught, logged, and recorded in the response's {@code errors} list;
     * processing continues for all remaining items regardless of individual failures.
     *
     * @param request the bulk update request containing one or more {@code {productId, quantity}} pairs
     * @return a {@link BulkStockUpdateResponse} with counts of total, successful, and failed updates,
     *         plus an error message for each failed item; always satisfies
     *         {@code totalProcessed == successfulUpdates + failedUpdates}
     */
    @Transactional
    public BulkStockUpdateResponse bulkUpdateStock(BulkStockUpdateRequest request) {
        log.info("Processing bulk stock update for {} products", request.getStockUpdates().size());
        
        int totalProcessed = 0;
        int successfulUpdates = 0;
        int failedUpdates = 0;
        List<String> errors = new ArrayList<>();
        
        for (BulkStockUpdateRequest.StockUpdateItem item : request.getStockUpdates()) {
            totalProcessed++;
            
            try {
                updateProductStock(item.getProductId(), item.getQuantity());
                successfulUpdates++;
                log.debug("Successfully updated stock for product {}: {}", item.getProductId(), item.getQuantity());
            } catch (Exception e) {
                failedUpdates++;
                String errorMsg = String.format("Failed to update product %s: %s", item.getProductId(), e.getMessage());
                errors.add(errorMsg);
                log.error(errorMsg, e);
            }
        }
        
        log.info("Bulk stock update completed. Total: {}, Successful: {}, Failed: {}", 
                totalProcessed, successfulUpdates, failedUpdates);
        
        return new BulkStockUpdateResponse(totalProcessed, successfulUpdates, failedUpdates, errors);
    }
    
    /**
     * Sets the {@code totalQuantity} for a single product, creating a new inventory record
     * if one does not already exist.
     *
     * <p>Acquires a pessimistic write lock when updating an existing record. If the new
     * {@code totalQuantity} is less than the current {@code reservedQuantity}, the entity's
     * {@code updateTotalQuantity} method is responsible for adjusting {@code reservedQuantity}
     * down to maintain the non-negative available quantity invariant. Publishes a
     * {@code STOCK_UPDATED} event to SQS after the save.
     *
     * @param productId   the identifier of the product whose stock is being updated
     * @param newQuantity the new total quantity to set; must be non-negative
     * @return an {@link InventoryResponse} reflecting the saved state, including the
     *         computed {@code availableQuantity}
     */
    @Transactional
    public InventoryResponse updateProductStock(String productId, Integer newQuantity) {
        log.info("Updating stock for product {} to {}", productId, newQuantity);
        
        Optional<Inventory> existingInventory = inventoryRepository.findByProductIdWithLock(productId);
        Inventory inventory;
        Integer previousAvailable;
        
        if (existingInventory.isPresent()) {
            inventory = existingInventory.get();
            previousAvailable = inventory.getAvailableQuantity();
            inventory.updateTotalQuantity(newQuantity);
        } else {
            // Create new inventory record
            inventory = new Inventory();
            inventory.setProductId(productId);
            inventory.setTotalQuantity(newQuantity);
            inventory.setReservedQuantity(0);
            previousAvailable = 0;
        }
        
        Inventory savedInventory = inventoryRepository.save(inventory);
        
        // Publish inventory change event
        Integer newAvailable = savedInventory.getAvailableQuantity();
        InventoryChangeEvent event = InventoryChangeEvent.stockUpdated(productId, previousAvailable, newAvailable);
        eventPublisher.publishInventoryChangeEvent(event);
        
        log.info("Successfully updated stock for product {}. New total: {}, Available: {}", 
                productId, savedInventory.getTotalQuantity(), savedInventory.getAvailableQuantity());
        
        return mapToInventoryResponse(savedInventory);
    }
    
    /**
     * Returns the current stock levels for a product.
     *
     * @param productId the identifier of the product to look up
     * @return an {@link InventoryResponse} containing {@code totalQuantity},
     *         {@code reservedQuantity}, and the computed {@code availableQuantity}
     * @throws InventoryNotFoundException if no inventory record exists for the given {@code productId}
     */
    @Transactional(readOnly = true)
    public InventoryResponse getProductStock(String productId) {
        log.debug("Retrieving stock levels for product {}", productId);
        
        Inventory inventory = inventoryRepository.findByProductId(productId)
            .orElseThrow(() -> new InventoryNotFoundException("Product not found: " + productId));
        
        return mapToInventoryResponse(inventory);
    }
    
    /**
     * Finds all ACTIVE reservations whose {@code expiresAt} is in the past and processes
     * each one by releasing the reserved stock back to available inventory.
     *
     * <p>Intended to be called by the {@link ReservationExpirationService} scheduler.
     * Each reservation is processed independently: on per-item failure the error is logged
     * with the {@code orderId} and processing continues with the next reservation, so a
     * single bad record cannot halt the entire batch. For each successfully processed
     * reservation, the reservation status is set to {@code EXPIRED} and a
     * {@code STOCK_RELEASED} event is published to SQS.
     */
    @Transactional
    public void processExpiredReservations() {
        log.info("Processing expired reservations");
        
        List<StockReservation> expiredReservations = reservationRepository.findExpiredReservations(LocalDateTime.now());
        
        for (StockReservation reservation : expiredReservations) {
            try {
                // Get inventory with lock
                Inventory inventory = inventoryRepository.findByProductIdWithLock(reservation.getProductId())
                    .orElse(null);
                
                if (inventory != null) {
                    Integer previousAvailable = inventory.getAvailableQuantity();
                    
                    // Release the reservation
                    inventory.releaseReservation(reservation.getReservedQuantity());
                    inventoryRepository.save(inventory);
                    
                    // Update reservation status
                    reservation.expire();
                    reservationRepository.save(reservation);
                    
                    // Publish inventory change event
                    Integer newAvailable = inventory.getAvailableQuantity();
                    InventoryChangeEvent event = InventoryChangeEvent.stockReleased(
                        reservation.getProductId(), previousAvailable, newAvailable, reservation.getOrderId());
                    eventPublisher.publishInventoryChangeEvent(event);
                    
                    log.info("Processed expired reservation for order {}. Released {} units of product {}", 
                            reservation.getOrderId(), reservation.getReservedQuantity(), reservation.getProductId());
                }
            } catch (Exception e) {
                log.error("Failed to process expired reservation for order {}: {}", 
                        reservation.getOrderId(), e.getMessage(), e);
            }
        }
        
        log.info("Completed processing {} expired reservations", expiredReservations.size());
    }
    
    private InventoryResponse mapToInventoryResponse(Inventory inventory) {
        return new InventoryResponse(
            inventory.getId(),
            inventory.getProductId(),
            inventory.getTotalQuantity(),
            inventory.getReservedQuantity(),
            inventory.getAvailableQuantity(),
            inventory.getCreatedAt(),
            inventory.getUpdatedAt()
        );
    }
}