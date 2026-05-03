# Design Document: Inventory Management Service

## Overview

The Inventory Management Service is a Spring Boot 3.2.x microservice that tracks product stock levels for an e-commerce platform. It provides atomic stock reservation and release for the Order Service, bulk restocking for the Warehouse Management System, and real-time inventory change events via Amazon SQS. The service is backed by PostgreSQL 15 with pessimistic locking to prevent overselling under concurrent load.

### Key Design Goals

- **Correctness under concurrency**: pessimistic locking ensures no two transactions can modify the same product's inventory simultaneously, preventing overselling.
- **Resilience**: SQS publish failures never roll back inventory transactions; expiration processing failures never halt the scheduler.
- **Consistency**: the invariant `availableQuantity = totalQuantity − reservedQuantity ≥ 0` must hold after every operation.
- **Observability**: all state changes are published as structured SQS events; all errors are logged with context.

---

## Architecture

The service follows a strict layered architecture with no cross-layer dependencies (controllers never call repositories; business logic never lives in controllers).

```
┌─────────────────────────────────────────────────────────────────┐
│                        REST Clients                             │
│          Order Service │ Warehouse Mgmt │ Admin Dashboard       │
└──────────────────────────────┬──────────────────────────────────┘
                               │ HTTP/JSON
┌──────────────────────────────▼──────────────────────────────────┐
│                     Controller Layer                            │
│                   InventoryController                           │
│          (request validation, HTTP mapping, no logic)           │
└──────────────────────────────┬──────────────────────────────────┘
                               │
┌──────────────────────────────▼──────────────────────────────────┐
│                      Service Layer                              │
│   InventoryService  │  InventoryEventPublisher                  │
│   ReservationExpirationService  (scheduled)                     │
│          (all business logic, @Transactional)                   │
└──────────┬───────────────────┬──────────────────────────────────┘
           │                   │
┌──────────▼──────────┐  ┌─────▼──────────────────────────────────┐
│  Repository Layer   │  │         External Systems               │
│  InventoryRepo      │  │   Amazon SQS (via AWS SDK v2)          │
│  StockReservationRepo│  └────────────────────────────────────────┘
└──────────┬──────────┘
           │
┌──────────▼──────────┐
│   PostgreSQL 15     │
│  inventory table    │
│  stock_reservations │
└─────────────────────┘
```

### Component Interaction Flow — Stock Reservation

```
Order Service
    │
    │ POST /api/v1/stock-reservations
    ▼
InventoryController
    │ @Valid StockReservationRequest
    ▼
InventoryService.reserveStock()
    │
    ├─► StockReservationRepository.existsByOrderIdAndStatus()  [duplicate check]
    │
    ├─► InventoryRepository.findByProductIdWithLock()          [PESSIMISTIC_WRITE]
    │       └─► throws InventoryNotFoundException if absent
    │
    ├─► Inventory.canReserve() / reserveStock()                [domain logic]
    │       └─► throws InsufficientStockException if insufficient
    │
    ├─► InventoryRepository.save()
    ├─► StockReservationRepository.save()
    │
    └─► InventoryEventPublisher.publishInventoryChangeEvent()  [fire-and-forget]
            └─► SqsClient.sendMessage()  [failure logged, not rethrown]
```

---

## Components and Interfaces

### REST Endpoints

All endpoints are under `/api/v1/`. Resource names are plural nouns in kebab-case.

| Method | Path | Description | Success |
|--------|------|-------------|---------|
| `GET` | `/api/v1/inventories/{productId}` | Get stock levels for a product | 200 |
| `GET` | `/api/v1/inventories` | Paginated list of all stock levels | 200 |
| `POST` | `/api/v1/stock-reservations` | Reserve stock for an order | 201 + Location |
| `DELETE` | `/api/v1/stock-reservations/{orderId}` | Release reservation for an order | 204 |
| `PUT` | `/api/v1/inventories/bulk-update` | Bulk update total quantities | 200 |

> **Note on current implementation**: The existing `InventoryController` uses `/api/v1/inventory` (singular) and routes reservations under `/api/v1/inventory/reservations`. The design specifies the correct paths per Requirement 7 (plural nouns, kebab-case). The controller should be updated to match.

### InventoryController

Responsibilities: parse and validate HTTP requests, delegate to `InventoryService`, map results to HTTP responses. No business logic.

```java
@RestController
@RequestMapping("/api/v1")
public class InventoryController {
    GET  /inventories/{productId}          → InventoryService.getProductStock()
    GET  /inventories                      → InventoryService.getAllInventory(Pageable)
    POST /stock-reservations               → InventoryService.reserveStock()
    DELETE /stock-reservations/{orderId}   → InventoryService.releaseReservation()
    PUT  /inventories/bulk-update          → InventoryService.bulkUpdateStock()
}
```

### InventoryService

Core business logic. All state-modifying methods are `@Transactional`.

| Method | Transactional | Description |
|--------|--------------|-------------|
| `getProductStock(productId)` | read-only | Returns InventoryResponse or throws InventoryNotFoundException |
| `getAllInventory(Pageable)` | read-only | Returns Page\<InventoryResponse\> |
| `reserveStock(request)` | write | Atomic reserve with pessimistic lock |
| `releaseReservation(orderId)` | write | Atomic release with pessimistic lock |
| `bulkUpdateStock(request)` | write (per-item) | Updates totalQuantity for each item; continues on failure |
| `processExpiredReservations()` | write (per-item) | Called by scheduler; continues on per-item failure |

### InventoryEventPublisher

Publishes `InventoryChangeEvent` to SQS. Failures are logged but **never** propagated to callers — the inventory transaction must not be rolled back due to SQS unavailability.

```java
public void publishInventoryChangeEvent(InventoryChangeEvent event) {
    // serialize to JSON, send via SqsClient
    // catch all exceptions: log error, return (do NOT rethrow)
}
```

> **Current gap**: The existing implementation rethrows `RuntimeException` on SQS failure, which would roll back the transaction. This must be fixed to comply with Requirement 5.3.

### ReservationExpirationService

Scheduled component that calls `InventoryService.processExpiredReservations()` every 5 minutes (configurable via `inventory.expiration.scheduler.fixed-rate-ms`).

### GlobalExceptionHandler (`@RestControllerAdvice`)

Maps domain exceptions to HTTP responses:

| Exception | HTTP Status |
|-----------|-------------|
| `InventoryNotFoundException` | 404 |
| `ReservationNotFoundException` | 404 |
| `InsufficientStockException` | 409 |
| `DuplicateReservationException` | 409 |
| `MethodArgumentNotValidException` | 400 |
| `Exception` (catch-all) | 500 |

> **Current gap**: `InsufficientStockException` is currently mapped to 400. Per Requirement 2.2, insufficient stock is a business rule conflict and must return 409.

---

## Data Models

### Entity: `Inventory`

```
Table: inventory
┌──────────────────┬──────────────────┬──────────────────────────────────┐
│ Column           │ Type             │ Constraints                      │
├──────────────────┼──────────────────┼──────────────────────────────────┤
│ id               │ BIGINT           │ PK, auto-generated               │
│ product_id       │ VARCHAR(100)     │ NOT NULL, UNIQUE                 │
│ total_quantity   │ INTEGER          │ NOT NULL, >= 0                   │
│ reserved_quantity│ INTEGER          │ NOT NULL, >= 0                   │
│ created_at       │ TIMESTAMP        │ NOT NULL, set on insert          │
│ updated_at       │ TIMESTAMP        │ NOT NULL, updated on save        │
└──────────────────┴──────────────────┴──────────────────────────────────┘
```

`availableQuantity` is a computed property (`totalQuantity − reservedQuantity`), not a stored column. The invariant `availableQuantity >= 0` is enforced in the domain methods `reserveStock()` and `updateTotalQuantity()`.

### Entity: `StockReservation`

```
Table: stock_reservations
┌──────────────────┬──────────────────┬──────────────────────────────────┐
│ Column           │ Type             │ Constraints                      │
├──────────────────┼──────────────────┼──────────────────────────────────┤
│ id               │ BIGINT           │ PK, auto-generated               │
│ product_id       │ VARCHAR(100)     │ NOT NULL, FK-like (no hard FK)   │
│ order_id         │ VARCHAR(100)     │ NOT NULL                         │
│ reserved_quantity│ INTEGER          │ NOT NULL, >= 1                   │
│ status           │ VARCHAR(20)      │ NOT NULL, ENUM(ACTIVE,RELEASED,  │
│                  │                  │ EXPIRED)                         │
│ expires_at       │ TIMESTAMP        │ NULLABLE                         │
│ created_at       │ TIMESTAMP        │ NOT NULL, set on insert          │
└──────────────────┴──────────────────┴──────────────────────────────────┘
```

Index recommendation: `(order_id, status)` for the duplicate-check and release queries; `(status, expires_at)` for the expiration scheduler query.

### DTOs

**`StockReservationRequest`** (POST /stock-reservations)
```json
{
  "productId": "PROD-001",
  "orderId": "ORD-12345",
  "quantity": 5,
  "expirationMinutes": 30
}
```

**`StockReservationResponse`** (201 body)
```json
{
  "id": 42,
  "productId": "PROD-001",
  "orderId": "ORD-12345",
  "reservedQuantity": 5,
  "status": "ACTIVE",
  "expiresAt": "2024-01-15T10:15:00",
  "createdAt": "2024-01-15T09:45:00"
}
```

**`InventoryResponse`** (GET /inventories/{productId})
```json
{
  "id": 1,
  "productId": "PROD-001",
  "totalQuantity": 100,
  "reservedQuantity": 15,
  "availableQuantity": 85,
  "createdAt": "2024-01-01T00:00:00",
  "updatedAt": "2024-01-15T09:45:00"
}
```

**`BulkStockUpdateRequest`** (PUT /inventories/bulk-update)
```json
{
  "stockUpdates": [
    { "productId": "PROD-001", "quantity": 200 },
    { "productId": "PROD-002", "quantity": 50 }
  ]
}
```

**`BulkStockUpdateResponse`** (200 body)
```json
{
  "totalProcessed": 2,
  "successfulUpdates": 1,
  "failedUpdates": 1,
  "errors": ["Failed to update product PROD-002: ..."]
}
```

**`InventoryChangeEvent`** (SQS message body)
```json
{
  "eventId": "uuid",
  "productId": "PROD-001",
  "eventType": "STOCK_RESERVED",
  "previousAvailableQuantity": 90,
  "newAvailableQuantity": 85,
  "occurredAt": "2024-01-15T09:45:00"
}
```

### MapStruct Mapper

A `InventoryMapper` interface (MapStruct) handles all `Inventory` ↔ `InventoryResponse` and `StockReservation` ↔ `StockReservationResponse` conversions. No manual mapping code in service or controller classes.

---

## Correctness Properties

*A property is a characteristic or behavior that should hold true across all valid executions of a system — essentially, a formal statement about what the system should do. Properties serve as the bridge between human-readable specifications and machine-verifiable correctness guarantees.*

### Property 1: Available Quantity Invariant

*For any* Inventory record with any non-negative `totalQuantity` and `reservedQuantity` where `reservedQuantity <= totalQuantity`, the computed `availableQuantity` must equal `totalQuantity − reservedQuantity`.

**Validates: Requirements 1.2**

---

### Property 2: Inventory Retrieval Round-Trip

*For any* valid Inventory record stored in the system, retrieving it by `productId` must return a response containing `productId`, `totalQuantity`, `reservedQuantity`, and `availableQuantity` that exactly match the stored values.

**Validates: Requirements 1.3**

---

### Property 3: Reservation Atomically Adjusts Quantities

*For any* Inventory record where `availableQuantity >= quantity > 0`, after a successful `reserveStock(quantity)` call: `reservedQuantity` increases by exactly `quantity` and `availableQuantity` decreases by exactly `quantity`, and `totalQuantity` is unchanged.

**Validates: Requirements 2.1**

---

### Property 4: Insufficient Stock Rejection

*For any* Inventory record and any requested `quantity > availableQuantity`, the reservation request must be rejected with HTTP 409, and the response body must contain both the available quantity and the requested quantity.

**Validates: Requirements 2.2**

---

### Property 5: Duplicate Reservation Rejection

*For any* `orderId` that already has an ACTIVE reservation, any subsequent reservation request for that `orderId` must be rejected with HTTP 409, regardless of the product or quantity requested.

**Validates: Requirements 2.3**

---

### Property 6: Reservation Response Contains All Required Fields

*For any* successful reservation creation, the HTTP 201 response body must contain all seven fields (`id`, `productId`, `orderId`, `reservedQuantity`, `status`, `expiresAt`, `createdAt`) and the `Location` header must point to the created resource.

**Validates: Requirements 2.5, 2.6**

---

### Property 7: Release Restores Inventory to Pre-Reservation State

*For any* Inventory record and any active reservation on that product, after releasing the reservation: `availableQuantity` must equal the value it had before the reservation was created, and `reservedQuantity` must decrease by the reservation's `reservedQuantity`.

**Validates: Requirements 3.1**

---

### Property 8: Expiration Timestamp Matches Request

*For any* `expirationMinutes` value supplied in a reservation request, the stored `expiresAt` timestamp must be within a 5-second tolerance of `createdAt + expirationMinutes`.

**Validates: Requirements 4.1**

---

### Property 9: Expiration Processing Restores Inventory

*For any* expired ACTIVE reservation, after the expiration scheduler processes it: `availableQuantity` increases by the reservation's `reservedQuantity`, `reservedQuantity` decreases by the same amount, and the reservation status becomes `EXPIRED`.

**Validates: Requirements 4.3**

---

### Property 10: Expiration Scheduler Continues on Individual Failure

*For any* batch of expired reservations where one reservation causes a processing error, all other reservations in the batch must still be processed successfully.

**Validates: Requirements 4.4**

---

### Property 11: Every Available Quantity Change Publishes an SQS Event

*For any* stock-modifying operation (reserve, release, expiration, bulk update) that changes `availableQuantity`, exactly one `InventoryChangeEvent` must be published to the SQS queue containing the correct `productId`, `eventType`, `previousAvailableQuantity`, `newAvailableQuantity`, and `occurredAt`.

**Validates: Requirements 5.1, 5.2**

---

### Property 12: SQS Failure Does Not Roll Back Inventory Transaction

*For any* stock-modifying operation where the SQS publish call throws an exception, the inventory change must still be committed to the database and the operation must return a successful HTTP response.

**Validates: Requirements 5.3**

---

### Property 13: SQS Event Serialization Uses camelCase JSON

*For any* `InventoryChangeEvent`, serializing it to JSON must produce a valid JSON object where all field names are camelCase.

**Validates: Requirements 5.4**

---

### Property 14: Bulk Update Sets Correct Total Quantities

*For any* list of `{productId, quantity}` pairs in a bulk update request, after the operation each product's `totalQuantity` must equal the requested `quantity`.

**Validates: Requirements 6.1**

---

### Property 15: Bulk Update Creates Missing Inventory Records

*For any* `productId` not present in the system, after a bulk update with quantity `Q`, an Inventory record must exist with `totalQuantity = Q` and `reservedQuantity = 0`.

**Validates: Requirements 6.2**

---

### Property 16: Non-Negative Quantity Invariant After All Operations

*For any* sequence of reserve, release, expiration, and bulk-update operations, `availableQuantity` must never be negative and `reservedQuantity` must never be negative. Specifically, when a bulk update sets `totalQuantity < reservedQuantity`, `reservedQuantity` must be adjusted down to `totalQuantity`.

**Validates: Requirements 6.3, 8.2, 8.3**

---

### Property 17: Bulk Update Response Counts Are Consistent

*For any* bulk update request, the response must satisfy: `totalProcessed = successfulUpdates + failedUpdates`, and the `errors` list must contain exactly `failedUpdates` entries.

**Validates: Requirements 6.5**

---

### Property 18: Concurrent Reservations Do Not Oversell

*For any* product with `availableQuantity = N`, firing `N + 1` concurrent reservation requests each for quantity 1 must result in exactly `N` successes (HTTP 201) and at least 1 failure (HTTP 409), with the final `availableQuantity = 0`.

**Validates: Requirements 8.1, 8.2**

---

## Error Handling

### Exception Hierarchy

```
RuntimeException
├── InventoryNotFoundException      → 404 (product not found)
├── ReservationNotFoundException    → 404 (no active reservation for orderId)
├── InsufficientStockException      → 409 (availableQty < requestedQty)
└── DuplicateReservationException   → 409 (active reservation already exists for orderId)
```

All exceptions are handled by `GlobalExceptionHandler` (`@RestControllerAdvice`). The handler produces structured JSON error bodies conforming to the API design standards.

### Error Response Format

**404 / 409:**
```json
{
  "status": 404,
  "error": "Not Found",
  "message": "Product with id 'PROD-999' not found",
  "timestamp": "2024-01-15T09:45:00Z"
}
```

**400 (validation):**
```json
{
  "status": 400,
  "error": "Validation Failed",
  "timestamp": "2024-01-15T09:45:00Z",
  "errors": [
    { "field": "quantity", "message": "must be greater than 0" }
  ]
}
```

### SQS Failure Handling

`InventoryEventPublisher.publishInventoryChangeEvent()` must catch all exceptions internally, log them with `productId` and event details at ERROR level, and return normally. It must **not** rethrow. This ensures the calling `@Transactional` service method commits successfully regardless of SQS availability.

### Expiration Scheduler Failure Handling

`InventoryService.processExpiredReservations()` wraps each reservation's processing in a try-catch. On failure, it logs the error with the `orderId` and continues to the next reservation. The scheduler itself (`ReservationExpirationService`) also wraps the entire call in a try-catch to prevent the scheduled task from dying permanently.

### Bulk Update Failure Handling

`InventoryService.bulkUpdateStock()` processes each item independently. Per-item failures are caught, logged, and recorded in the `errors` list of the response. Processing continues for all remaining items.

---

## Testing Strategy

### Test Pyramid

| Level | Framework | Scope | Target % |
|-------|-----------|-------|----------|
| Unit | JUnit 5 + Mockito | Service layer in isolation | ~70% |
| Controller | JUnit 5 + MockMvc | HTTP layer with mocked service | ~20% |
| Integration | JUnit 5 + Testcontainers | Full stack (PostgreSQL + LocalStack) | ~10% |

### Unit Tests (`src/test/.../service/`)

Test `InventoryService` with all dependencies mocked via Mockito. Follow `methodName_stateUnderTest_expectedBehaviour` naming and AAA pattern.

Key scenarios per method:
- `reserveStock`: happy path, insufficient stock, duplicate orderId, product not found
- `releaseReservation`: happy path, no active reservation found
- `bulkUpdateStock`: all succeed, partial failure, new product creation, totalQty < reservedQty
- `processExpiredReservations`: happy path, per-item failure continues processing
- `getProductStock`: found, not found

### Controller Tests (`src/test/.../controller/`)

Test `InventoryController` with `MockMvc` and `@WebMvcTest`. Mock `InventoryService` with `@MockBean`.

Key scenarios:
- Correct HTTP status codes for all success and error paths
- `Location` header present on 201 responses
- 400 responses include field-level error list
- Pagination parameters are forwarded correctly

### Integration Tests (`src/test/.../integration/`)

Use `@SpringBootTest` + `@Testcontainers` with a real PostgreSQL 15 container and LocalStack for SQS.

```java
@Container
static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15-alpine");

@Container
static LocalStackContainer localstack = new LocalStackContainer(DockerImageName.parse("localstack/localstack"))
    .withServices(LocalStackContainer.Service.SQS);

@DynamicPropertySource
static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add("inventory.sqs.queue-name", () -> "http://...");
    // LocalStack endpoint override
}
```

Key integration scenarios:
- End-to-end reservation → release cycle
- Concurrent reservation requests (verify no overselling)
- Expiration scheduler processes expired reservations
- SQS event published and readable from LocalStack queue
- SQS failure does not roll back inventory transaction

### Property-Based Tests

Use [jqwik](https://jqwik.net/) (JUnit 5 compatible) for property-based testing. Each property test runs a minimum of 100 iterations.

Tag format: `// Feature: inventory-management-service, Property N: <property text>`

Properties to implement as automated tests:

| Property | Test Class | Key Generator |
|----------|-----------|---------------|
| P1: Available Quantity Invariant | `InventoryEntityPropertyTest` | `@IntRange(min=0)` pairs where total >= reserved |
| P3: Reservation Adjusts Quantities | `InventoryServicePropertyTest` | Random valid inventory + quantity <= available |
| P4: Insufficient Stock Rejection | `InventoryServicePropertyTest` | Random inventory + quantity > available |
| P5: Duplicate Reservation Rejection | `InventoryServicePropertyTest` | Any orderId with existing ACTIVE reservation |
| P7: Release Restores Inventory | `InventoryServicePropertyTest` | Random inventory + valid reservation |
| P9: Expiration Restores Inventory | `InventoryServicePropertyTest` | Random expired reservation |
| P10: Expiration Continues on Failure | `InventoryServicePropertyTest` | Batch with one failing item |
| P12: SQS Failure No Rollback | `InventoryServicePropertyTest` | Mock SQS to throw; verify DB committed |
| P13: SQS Event camelCase JSON | `InventoryEventPublisherPropertyTest` | Random InventoryChangeEvent |
| P16: Non-Negative Invariant | `InventoryServicePropertyTest` | Random sequence of operations |
| P17: Bulk Update Count Consistency | `InventoryServicePropertyTest` | Random list of update items |
| P18: Concurrent No Oversell | `InventoryIntegrationPropertyTest` | N+1 concurrent threads (Testcontainers) |

Properties P2, P6, P8, P11, P14, P15 are covered by example-based unit and integration tests due to their deterministic nature.
