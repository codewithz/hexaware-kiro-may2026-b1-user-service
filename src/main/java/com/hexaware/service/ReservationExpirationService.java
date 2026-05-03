package com.hexaware.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Scheduled service that periodically expires stale stock reservations.
 *
 * <p>Runs on a fixed-rate schedule every 5 minutes and delegates to
 * {@link InventoryService#processExpiredReservations()} to find all ACTIVE
 * {@code StockReservation} records whose {@code expiresAt} timestamp is in the past,
 * release the reserved stock back to available inventory, mark each reservation as
 * {@code EXPIRED}, and publish a {@code STOCK_RELEASED} event to SQS.
 *
 * <p>This class contains no business logic; it exists solely to drive the scheduler.
 * All error handling for individual reservation failures is performed inside
 * {@link InventoryService#processExpiredReservations()}, so an exception thrown by
 * a single reservation will not abort the batch. Any unexpected exception that
 * propagates out of the service call is caught here, logged, and suppressed so that
 * the scheduler thread remains alive for subsequent executions.
 */
@Service
@Slf4j
public class ReservationExpirationService {

    private final InventoryService inventoryService;

    /**
     * Constructs a {@code ReservationExpirationService} with the required inventory service.
     *
     * @param inventoryService the service that contains the expiration business logic
     */
    public ReservationExpirationService(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    /**
     * Triggers expiration processing for all overdue stock reservations.
     *
     * <p>Invoked automatically by the Spring scheduler every 5 minutes (fixed rate of
     * 300 000 ms). Delegates to {@link InventoryService#processExpiredReservations()},
     * which queries for ACTIVE reservations whose {@code expiresAt} is before the current
     * time, releases each one back to available inventory, and publishes a
     * {@code STOCK_RELEASED} SQS event per reservation.
     *
     * <p>If {@link InventoryService#processExpiredReservations()} throws an unexpected
     * exception, it is caught, logged at ERROR level, and suppressed so the scheduler
     * thread continues running and the next scheduled execution is not affected.
     */
    @Scheduled(fixedRate = 300000) // 5 minutes in milliseconds
    public void processExpiredReservations() {
        log.debug("Starting scheduled processing of expired reservations");
        
        try {
            inventoryService.processExpiredReservations();
            log.debug("Completed scheduled processing of expired reservations");
        } catch (Exception e) {
            log.error("Error occurred while processing expired reservations: {}", e.getMessage(), e);
        }
    }
}