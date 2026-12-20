# Bank Transaction Simulator

A secure banking transaction simulation backend built using **Java, Spring Boot, Spring Security, PostgreSQL, and Redis**. Implements reliable money transfers with ACID transactions, concurrency control, idempotency, double-entry bookkeeping, and distributed rate limiting / brute-force protection.

## Features

- JWT-based authentication and role-based authorization.
- Client and bank account management.
- Money transfers, deposits, and withdrawals.
- ACID transaction management and rollback.
- Pessimistic locking to prevent race conditions.
- Idempotency to prevent duplicate transactions.
- Double-entry ledger bookkeeping.
- Audit logging for transaction traceability.
- Redis-backed distributed rate limiting and brute-force login protection.
- Controlled retry and exception handling.

## Tech Stack

- **Language:** Java 21
- **Framework:** Spring Boot 3.4.3
- **Security:** Spring Security, JWT, BCrypt
- **Database:** PostgreSQL 17
- **Cache / Rate Limiting:** Redis 7+ (Lettuce, `StringRedisTemplate`, Lua scripts)
- **ORM:** Spring Data JPA, Hibernate
- **Build Tool:** Maven
- **Testing:** JUnit 5, Spring Boot Test, MockMvc

## Architecture

The application follows a layered architecture:

```text
Client (Postman)
      |
      v
Spring Security (JWT + Rate Limit Filter)
      |                 |
      v                 v
REST Controllers       Redis 7+ (Rate limits & Brute-force lockouts)
      |
      v
Service Layer
      |
      v
Repository Layer
      |
      v
PostgreSQL
```

### Fail-Closed Redis Behavior

Redis is required at runtime for login/transfer rate limiting and brute-force lockout protection. The application **fails closed by design**: when Redis is unavailable, requests are rejected rather than bypassing security controls.

Redis must be running (default localhost:6379); if it is down, logins and transfers are rejected. Spring Boot does not read .env files, so export the variables or set them in your IDE run configuration.

## Environment Variables

Required secrets have no defaults in `src/main/resources/application.yml`.

### Database & Auth

| Variable | Required | Default | Description |
| --- | --- | --- | --- |
| `DB_URL` | No | `jdbc:postgresql://localhost:5432/bank_simulator_db` | PostgreSQL JDBC URL |
| `DB_USERNAME` | No | `postgres` | PostgreSQL username |
| `DB_PASSWORD` | **Yes** | — | PostgreSQL password |
| `JWT_SECRET` | **Yes** | — | Base64-encoded 256-bit HS256 signing key |
| `ADMIN_INITIAL_USERNAME` | No | `admin` | Initial seeded admin username |
| `ADMIN_INITIAL_PASSWORD` | **Yes** | — | Initial seeded admin password |

### Redis

| Variable | Required | Default | Description |
| --- | --- | --- | --- |
| `REDIS_HOST` | No | `localhost` | Redis server host |
| `REDIS_PORT` | No | `6379` | Redis server port |
| `REDIS_PASSWORD` | No | _(empty)_ | Redis password (if authentication is enabled) |
| `REDIS_CONNECT_TIMEOUT` | No | `2000ms` | Redis connection timeout |
| `REDIS_TIMEOUT` | No | `2000ms` | Redis command timeout |

## Database Tables

- `users` – User credentials, roles, and status.
- `bank_accounts` – Account details and balances.
- `transactions` – Financial transaction records.
- `ledger_entries` – Debit and credit entries.
- `idempotency_keys` – Duplicate request prevention.
- `audit_logs` – System activity records.

## Getting Started

### Prerequisites

- Java 21
- PostgreSQL 17
- Redis 7+
- Maven

### 1. Clone the repository

```bash
git clone <YOUR_REPOSITORY_URL>
cd bank-transaction-simulator
```

### 2. Configure environment variables

Set `DB_PASSWORD`, `JWT_SECRET`, and `ADMIN_INITIAL_PASSWORD` (plus any Redis overrides).

### 3. Start PostgreSQL and Redis

Run PostgreSQL 17 and Redis 7+ and create the database:

```sql
CREATE DATABASE bank_simulator_db;
```

### 4. Run the application

```bash
mvn spring-boot:run
```

The application runs at `http://localhost:8080`.

## Testing

Start Redis and PostgreSQL first, then run tests:

```bash
mvn test
```

The test suite covers:

- Authentication and authorization.
- Client and account management.
- Money transfer operations.
- ACID rollback.
- Concurrency and pessimistic locking.
- Idempotency.
- Ledger and audit logging.
- Security, Redis rate limiting, and brute-force lockout protection.

## Key Highlights

- Ensures financial data consistency through ACID transactions.
- Prevents concurrent balance update conflicts using pessimistic locking.
- Avoids duplicate money movements through database-backed idempotency.
- Maintains financial records using double-entry bookkeeping.
- Enforces secure access through JWT, role-based authorization, and fail-closed Redis rate limiting and brute-force protection.
