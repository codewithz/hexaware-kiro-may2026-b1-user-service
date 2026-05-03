# Requirements Document

## Introduction

The Inventory Management Service is a Spring Boot microservice for an e-commerce platform that tracks product stock levels, manages stock reservations for pending orders, handles bulk warehouse restocking, and publishes inventory change events to Amazon SQS. It exposes a REST API consumed by the Order Service, Warehouse Management System, and Admin Dashboard.

## Glossary

- **Inventory_Service**: The Inventory Management Service being specified in this document.
- **Inventory**: A record tracking the stock quantities for a single product, identified by a unique `productId`.
- **Total_Quantity**: The total number of units physically on hand for a product (including reserved units).
- **Reserved_Quantity**: The number of units held for pending (unconfirmed) orders and not available for new reservations.
- **Available_Quantity**: The computed quantity equal to `Total_Quantity − Reserved_Quantity`, representing units that can be reserved for new orders.
- **Reservation**: A record that associates a specific quantity of a product with a specific order, reducing Available_Quantity for the duration the order is pending.
- **Reservation_Expiration**: The point in time after which an ACTIVE Reservation is automatically treated as expired and its held stock is released.
- **Bulk_Stock_Update**: An operation that updates Total_Quantity for one or more products in a single request, used by the Warehouse Management System for restocking.
- **Inventory_Change_Event**: A JSON message published to Amazon SQS whenever the Available_Quantity of a product changes.
- **Order_Service**: The upstream service that creates and releases Reservations.
- **Warehouse_Management_System**: The upstream system that sends Bulk_Stock_Updates.
- **Admin_Dashboard**: The upstream client that reads current stock levels.
- **SQS_Publisher**: The internal component responsible for publishing Inventory_Change_Events to Amazon SQS.
- **Expiration_Scheduler**: The internal component that periodically scans for and processes expired Reservations.

---

## Requirements

### Requirement 1: Stock Level Tracking

**User Story:** As an administrator, I want to view accurate stock levels for any product, so that I can monitor inventory health and make restocking decisions.

#### Acceptance Criteria

1. THE Inventory_Service SHALL maintain an Inventory record for each product containing `productId`, `totalQuantity`, `reservedQuantity`, and a computed `availableQuantity`.
2. THE Inventory_Service SHALL compute `availableQuantity` as `totalQuantity − reservedQuantity` at all times.
3. WHEN a request is made to retrieve stock levels for a product that exists, THE Inventory_Service SHALL return the `productId`, `totalQuantity`, `reservedQuantity`, and `availableQuantity` in the response.
4. WHEN a request is made to retrieve stock levels for a product that does not exist, THE Inventory_Service SHALL return HTTP 404 with an error message identifying the missing product.
5. THE Inventory_Service SHALL expose a paginated list endpoint so that administrators can retrieve stock levels across all products, supporting `page`, `size`, and `sort` query parameters.

---

### Requirement 2: Stock Reservation

**User Story:** As the Order Service, I want to reserve stock when an order is placed, so that the same units are not sold to multiple customers simultaneously.

#### Acceptance Criteria

1. WHEN a reservation request is received with a valid `productId`, `orderId`, and positive `quantity`, THE Inventory_Service SHALL deduct the requested `quantity` from `availableQuantity` and add it to `reservedQuantity` atomically.
2. WHEN a reservation request is received and `availableQuantity` is less than the requested `quantity`, THE Inventory_Service SHALL reject the request and return HTTP 409 with a message stating the available and requested quantities.
3. WHEN a reservation request is received for an `orderId` that already has an ACTIVE Reservation, THE Inventory_Service SHALL reject the request and return HTTP 409 with a message identifying the duplicate order.
4. WHEN a reservation request is received for a `productId` that does not exist in Inventory, THE Inventory_Service SHALL return HTTP 404 with a message identifying the missing product.
5. WHEN a Reservation is successfully created, THE Inventory_Service SHALL return HTTP 201 with the Reservation `id`, `productId`, `orderId`, `reservedQuantity`, `status`, `expiresAt`, and `createdAt`.
6. WHEN a Reservation is successfully created, THE Inventory_Service SHALL set a `Location` header pointing to the created Reservation resource.
7. WHEN a reservation request is received with a missing or invalid field, THE Inventory_Service SHALL return HTTP 400 with a list of field-level validation errors.

---

### Requirement 3: Reservation Release

**User Story:** As the Order Service, I want to release a stock reservation when an order is cancelled, so that the held units become available for other customers.

#### Acceptance Criteria

1. WHEN a release request is received for an `orderId` with an ACTIVE Reservation, THE Inventory_Service SHALL add the previously reserved `quantity` back to `availableQuantity` and subtract it from `reservedQuantity` atomically.
2. WHEN a release request is received for an `orderId` that has no ACTIVE Reservation, THE Inventory_Service SHALL return HTTP 404 with a message identifying the missing reservation.
3. WHEN a Reservation is successfully released, THE Inventory_Service SHALL update the Reservation status to `RELEASED` and return HTTP 204.

---

### Requirement 4: Automatic Reservation Expiration

**User Story:** As a platform operator, I want expired reservations to be released automatically, so that stock held for abandoned orders is returned to the available pool without manual intervention.

#### Acceptance Criteria

1. WHEN a Reservation is created, THE Inventory_Service SHALL record an `expiresAt` timestamp based on the `expirationMinutes` value supplied in the reservation request.
2. THE Expiration_Scheduler SHALL periodically scan for Reservations whose `expiresAt` timestamp is in the past and whose status is `ACTIVE`.
3. WHEN the Expiration_Scheduler identifies an expired Reservation, THE Inventory_Service SHALL add the reserved `quantity` back to `availableQuantity`, subtract it from `reservedQuantity`, and update the Reservation status to `EXPIRED`.
4. IF the Expiration_Scheduler fails to process an individual expired Reservation, THEN THE Inventory_Service SHALL log the error and continue processing the remaining expired Reservations.

---

### Requirement 5: Inventory Change Event Publishing

**User Story:** As a platform operator, I want inventory change events published to SQS whenever available quantity changes, so that downstream services can react to stock level changes in real time.

#### Acceptance Criteria

1. WHEN `availableQuantity` changes for any product (due to reservation, release, expiration, or stock update), THE SQS_Publisher SHALL publish an Inventory_Change_Event to the configured Amazon SQS queue.
2. THE Inventory_Change_Event SHALL contain `productId`, `eventType`, `previousAvailableQuantity`, `newAvailableQuantity`, and `occurredAt`.
3. IF the SQS_Publisher fails to publish an Inventory_Change_Event, THEN THE Inventory_Service SHALL log the error with the `productId` and event details, and SHALL NOT roll back the inventory transaction.
4. THE SQS_Publisher SHALL serialize Inventory_Change_Events as JSON with camelCase field names before publishing.

---

### Requirement 6: Bulk Stock Update

**User Story:** As the Warehouse Management System, I want to update stock levels for multiple products in a single request, so that restocking operations are efficient and atomic per product.

#### Acceptance Criteria

1. WHEN a bulk stock update request is received containing one or more `{productId, quantity}` items, THE Inventory_Service SHALL update `totalQuantity` for each product in the list.
2. WHEN a bulk stock update sets a `totalQuantity` for a product that does not yet have an Inventory record, THE Inventory_Service SHALL create a new Inventory record for that product with `reservedQuantity` set to zero.
3. WHEN a bulk stock update sets a `totalQuantity` that is less than the current `reservedQuantity` for a product, THE Inventory_Service SHALL adjust `reservedQuantity` down to equal the new `totalQuantity` to maintain the invariant `availableQuantity >= 0`.
4. WHEN a bulk stock update request is received with a missing or invalid field, THE Inventory_Service SHALL return HTTP 400 with a list of field-level validation errors.
5. WHEN a bulk stock update completes, THE Inventory_Service SHALL return HTTP 200 with a summary containing `totalProcessed`, `successfulUpdates`, `failedUpdates`, and a list of per-product error messages for any failures.
6. WHEN a bulk stock update item fails for an individual product, THE Inventory_Service SHALL continue processing the remaining items and record the failure in the response summary.

---

### Requirement 7: REST API Design Compliance

**User Story:** As a consuming service developer, I want the Inventory Management Service API to follow the team's API design standards, so that integration is consistent and predictable.

#### Acceptance Criteria

1. THE Inventory_Service SHALL expose all endpoints under the base path `/api/v1/`.
2. THE Inventory_Service SHALL use plural noun resource names in all endpoint paths.
3. THE Inventory_Service SHALL use kebab-case for all multi-word path segments.
4. THE Inventory_Service SHALL return JSON responses with camelCase field names for all endpoints.
5. THE Inventory_Service SHALL return HTTP 201 with a `Location` header for all successful resource creation operations.
6. THE Inventory_Service SHALL return HTTP 204 for all successful deletion or release operations.
7. THE Inventory_Service SHALL return HTTP 400 with a structured error body listing field-level errors for all validation failures.
8. THE Inventory_Service SHALL return HTTP 404 with a structured error body for all not-found conditions.
9. THE Inventory_Service SHALL return HTTP 409 with a structured error body for all business rule conflict conditions.
10. THE Inventory_Service SHALL expose an OpenAPI (Swagger UI) specification at `/swagger-ui.html`.

---

### Requirement 8: Concurrency and Data Integrity

**User Story:** As a platform operator, I want stock operations to be safe under concurrent load, so that race conditions do not result in overselling or negative stock.

#### Acceptance Criteria

1. WHEN two or more concurrent reservation requests target the same product, THE Inventory_Service SHALL process them serially using a pessimistic database lock, ensuring that only one request can modify the Inventory record at a time.
2. THE Inventory_Service SHALL enforce the invariant that `availableQuantity` is never negative after any operation.
3. THE Inventory_Service SHALL enforce the invariant that `reservedQuantity` is never negative after any operation.
4. THE Inventory_Service SHALL wrap all stock-modifying operations in a database transaction so that partial updates are never persisted.

---

### Requirement 9: Layered Architecture and Code Standards

**User Story:** As a developer on the team, I want the service to follow the project's architecture and coding standards, so that the codebase is consistent and maintainable.

#### Acceptance Criteria

1. THE Inventory_Service SHALL implement a strict layered architecture with separate `controller`, `service`, `repository`, `entity`, `dto`, `exception`, and `config` packages.
2. THE Inventory_Service SHALL use constructor injection for all Spring-managed dependencies.
3. THE Inventory_Service SHALL place all business logic exclusively in the `service` layer.
4. THE Inventory_Service SHALL annotate all service methods that modify state with `@Transactional`.
5. THE Inventory_Service SHALL use `@Slf4j` for all logging and SHALL NOT use `System.out.println`.
6. THE Inventory_Service SHALL use MapStruct for all DTO-to-entity and entity-to-DTO mappings.

---

### Requirement 10: Testing Coverage

**User Story:** As a developer on the team, I want comprehensive automated tests at all three levels of the test pyramid, so that regressions are caught early and the service behaviour is documented.

#### Acceptance Criteria

1. THE Inventory_Service SHALL include unit tests for all service-layer methods using Mockito, following the `methodName_stateUnderTest_expectedBehaviour` naming convention and the AAA pattern.
2. THE Inventory_Service SHALL include controller tests for all REST endpoints using MockMvc, verifying HTTP status codes, response bodies, and headers.
3. THE Inventory_Service SHALL include integration tests using Testcontainers with a real PostgreSQL 15 container and a LocalStack container for SQS, verifying end-to-end behaviour.
4. WHEN running integration tests, THE Inventory_Service SHALL use `@DynamicPropertySource` to inject container connection details and SHALL NOT hardcode ports.
5. THE Inventory_Service SHALL achieve test coverage across the happy path, validation errors, not-found conditions, and concurrency scenarios for all core operations.
