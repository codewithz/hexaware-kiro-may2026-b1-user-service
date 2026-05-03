# Inventory Management Service

A Spring Boot microservice for e-commerce inventory management. Handles real-time stock tracking, order-level stock reservations with automatic expiration, bulk stock updates, and event publishing to AWS SQS.

---

## Tech Stack

| Layer | Technology |
|---|---|
| Language | Java 17 |
| Framework | Spring Boot 4.0.x |
| Database | PostgreSQL 15+ |
| ORM | Spring Data JPA / Hibernate |
| Messaging | AWS SQS (SDK v2 via Spring Cloud AWS) |
| Security | Spring Security (HTTP Basic) |
| Build | Maven 3.9+ |

---

## Features

- **User registration** — create accounts with email uniqueness enforcement and BCrypt password hashing
- **Stock management** — set and query per-product inventory levels with pessimistic locking to prevent overselling
- **Stock reservations** — atomically reserve stock for an order with a configurable TTL; duplicate reservations per order are rejected
- **Reservation release** — manually release an active reservation, restoring stock to available
- **Bulk stock updates** — update multiple products in a single request; per-item failures are isolated and reported without aborting the batch
- **Automatic expiration** — a scheduled job runs every 5 minutes to expire stale reservations and return stock to available
- **SQS event publishing** — every stock change (`STOCK_UPDATED`, `STOCK_RESERVED`, `STOCK_RELEASED`) is published as a JSON event to an SQS FIFO queue

---

## API Endpoints

All endpoints are under `/api/v1/`. User registration is public; all other endpoints require authentication.

### Users

| Method | Path | Description | Status |
|---|---|---|---|
| `POST` | `/api/v1/users/register` | Register a new user | `201 Created` |

### Inventory

| Method | Path | Description | Status |
|---|---|---|---|
| `GET` | `/api/v1/inventory/products/{productId}` | Get stock levels for a product | `200 OK` |
| `PUT` | `/api/v1/inventory/products/{productId}` | Set total stock for a product | `200 OK` |
| `PUT` | `/api/v1/inventory/bulk-update` | Bulk update stock for multiple products | `200 OK` |
| `POST` | `/api/v1/inventory/reservations` | Reserve stock for an order | `201 Created` |
| `DELETE` | `/api/v1/inventory/reservations` | Release an active reservation | `204 No Content` |

---

## Getting Started

### Prerequisites

- Java 17+
- Maven 3.9+
- PostgreSQL 15+ running locally
- AWS credentials (or LocalStack for local development)

### 1. Set up the database

```sql
CREATE DATABASE inventorydb;
```

### 2. Configure the application

The app reads AWS credentials from environment variables. Set these before running:

```bash
export AWS_ACCESS_KEY_ID=your_access_key
export AWS_SECRET_ACCESS_KEY=your_secret_key
export INVENTORY_SQS_QUEUE=inventory-changes   # optional, defaults to "inventory-changes"
```

Update `src/main/resources/application.properties` with your PostgreSQL credentials if they differ from the defaults (`postgres` / `admin` on `localhost:5432`).

> **Never commit real credentials.** The `application.properties` in this repo uses environment variable placeholders for AWS keys. Keep database passwords out of version control — use environment variables or a secrets manager in production.

### 3. Build and run

```bash
./mvnw spring-boot:run
```

The service starts on `http://localhost:8080`.

---

## Project Structure

```
src/
  main/java/com/hexaware/
    controller/     # REST controllers — routing and HTTP only
    service/        # All business logic
    repository/     # Spring Data JPA interfaces
    entity/         # JPA entities (User, Inventory, StockReservation)
    dto/            # Request and response DTOs
    exception/      # Custom exceptions + GlobalExceptionHandler
    config/         # SecurityConfig, AwsConfig
  main/resources/
    application.properties
  test/java/com/hexaware/
    controller/     # MockMvc controller tests
    service/        # Mockito unit tests
```

---

## Running Tests

```bash
./mvnw test
```

Integration tests use Testcontainers and require Docker to be running.

---

## Architecture

See [`docs/architecture-flowchart.md`](docs/architecture-flowchart.md) for a full Mermaid flowchart covering every request path, the security filter chain, the scheduled expiration job, and the complete component map.

---

## Error Responses

All errors follow a consistent JSON format:

**Validation error (400):**
```json
{
  "status": 400,
  "error": "Validation Failed",
  "timestamp": "2024-01-15T09:45:00Z",
  "errors": [
    { "field": "email", "message": "must be a valid email address" }
  ]
}
```

**Not found (404) / Conflict (409):**
```json
{
  "status": 404,
  "error": "Not Found",
  "message": "Product not found: SKU-001",
  "timestamp": "2024-01-15T09:45:00Z"
}
```
