# Payment & Ledger Platform

A multi-module **microservices** backend (Java 17, Spring Boot 3, Kafka, PostgreSQL) that processes payments and records every money movement in a **double-entry ledger**. Services are independently deployable, own their data, and talk through Kafka events and a small internal API.

## Domain terminology

| Term | Meaning in this project |
|---|---|
| **Tenant** | An isolated customer organisation of the platform (e.g. `acme`, `globex`). Every payment and ledger row carries a `tenant_id`; data never crosses tenants. |
| **Merchant** | The business that sells something and gets paid (`M1`). Belongs to one tenant; sees only its own payments and accounts. |
| **Order / `orderId`** | The merchant's own order number. Together with the tenant it is the *idempotency key* of a payment. |
| **PSP (Payment Service Provider)** | External company that talks to card networks/banks (Stripe, Adyen…). Simulated here by `SimulatedPspClient`. |
| **Payment method token** | A tokenised card reference (never a raw card number). Masked (`****4242`) in logs and responses. |
| **Authorization** | PSP approves the payment and *reserves* the funds; no money has moved yet (`AUTHORIZED`). |
| **Capture** | Actually collecting the authorized funds, in full or in part (`CAPTURED`). Triggers the ledger posting. |
| **Refund** | Returning money to the customer, in full or in part, never more than was captured (`REFUNDED`). |
| **Settlement** | PSP has paid out the money to the merchant's bank (`SETTLED`); no further refunds in this model. |
| **Payment state machine** | The only allowed status moves: `INITIATED → AUTHORIZED → CAPTURED → REFUNDED/SETTLED`, plus `FAILED`/`EXPIRED`. Anything else returns `409`. |
| **Idempotency** | Doing the same request twice has the same effect as doing it once (retry-safe). Applied to payments, refunds, captures and ledger postings. |
| **Double-entry ledger** | Accounting model where every money movement is recorded as two or more entries that **sum to zero**, so money is never created or lost. |
| **Ledger account** | A named bucket of money. Here: `MERCHANT_RECEIVABLE` (what is owed to the merchant, never negative) and `PSP_CLEARING` (contra account for funds in flight with the PSP, may be negative). |
| **Ledger transaction** | One business event (`CAP-<paymentId>`, `REF-<refundId>`) grouping its entries; unique per tenant. |
| **Ledger entry / posting** | A single signed amount on one account. *Posting* = writing a balanced set of entries atomically. Capture of 100: `+100 receivable`, `−100 clearing`. |
| **Balance** | Money in an account = sum of its entries. Computed from entries (plus a checkpoint for speed), never trusted from a mutable column alone. |
| **Checkpoint (balance snapshot)** | Stored balance as of a given entry id; later entries are summed on top. Keeps balance reads fast on hot accounts without losing the entries as the source of truth. |
| **Row lock (`SELECT … FOR UPDATE`)** | Database lock that makes concurrent postings to the same account queue up; taken in ascending account-id order so they cannot deadlock. |
| **Reconciliation** | Periodic cross-check of payments ↔ ledger ↔ PSP statement to catch anything events missed. |
| **Discrepancy types** | `CAPTURED_NOT_POSTED`, `ORPHAN_LEDGER_POSTING`, `AMOUNT_MISMATCH`, `REFUND_EXCEEDS_CAPTURE`, `PSP_MISMATCH`. |
| **Grace window** | Recently changed payments are not flagged by reconciliation (default 5 min) because their event may still be in flight. |
| **Event (`PaymentEvent`)** | Message "payment captured/refunded" sent from the payment service to the ledger service. |
| **Kafka topic / partition / key / offset** | Topic `payment.events` is the log; it is split into partitions; the key (`orderId`) decides the partition so one order stays in order; the offset is the consumer's position. |
| **Consumer group** | Ledger-service instances sharing the work of reading the topic; each partition is read by one member. |
| **Dead-letter topic (DLT)** | `payment.events.DLT`: where events that can never succeed (e.g. refund exceeding balance, bad payload) are parked instead of blocking the stream. |
| **Eventual consistency** | Ledger is updated moments after the payment commits, not in the same transaction; reconciliation proves they converge. |
| **Transactional outbox** | (Future work) Writing the event to the DB in the same transaction as the payment so it can never be lost. |
| **Database per service** | Each microservice owns its own database; no cross-service joins or foreign keys. |
| **Gateway** | Single public entry point routing `/api/v1/**` to the right service; `/internal/**` is never exposed. |
| **JWT (access / refresh)** | Signed token carrying `tenant_id`, `merchant_id`, role. Access token is short-lived; refresh token only gets a new access token. |
| **RBAC** | Role-based access control: `MERCHANT` (own data) and `ADMIN` (all tenants, reconciliation, transfers). |
| **Internal API key** | Shared secret for service-to-service calls (`X-Internal-Key`), used by reconciliation to read feeds. |
| **Keyset pagination** | Paging with "give me rows after id X" instead of `OFFSET`, so page cost does not grow with depth. |
| **Flyway** | Versioned SQL migrations applied automatically on service start. |

### Who is who: parties in a payment

```mermaid
flowchart LR
    C([Customer<br/>holds a card / UPI app])
    IB[Issuer bank<br/>customer's bank]
    NET[Payment network<br/>Visa / Mastercard / NPCI-UPI-RuPay]
    PSP[PSP / payment aggregator<br/>Razorpay, PayU, Stripe, Adyen<br/><b>SIMULATED here</b>]
    AB[Acquiring / settlement bank<br/>PSP's partner bank]

    subgraph PLATFORM [This project = the platform]
        direction TB
        ADM([Admin<br/>platform ops / finance])
        GW[api-gateway + services]
        subgraph T1 [Tenant: acme]
            M1([Merchant M1<br/>merchant1 login<br/>e.g. a bookstore])
        end
        subgraph T2 [Tenant: globex]
            M2([Merchant M2<br/>merchant2 login<br/>e.g. electronics store])
        end
    end
    MB[(Merchant's bank account)]

    C -->|1. pays at checkout| M1
    M1 -->|2. authorize / capture / refund API| GW
    M2 --> GW
    ADM -->|reconcile, transfers, settle| GW
    GW -->|3. calls PSP API| PSP
    PSP -->|4. routes| NET
    NET -->|5. asks to approve and hold| IB
    IB -.->|approved / declined| NET
    NET -.-> PSP
    PSP -.->|auth code or decline| GW
    PSP -->|6. payout after capture = settlement| AB
    AB -->|7. money lands| MB
```

| Layer | Real world | In this project |
|---|---|---|
| Customer | Person paying | Only a card token in the dropdown |
| Issuer bank + payment network | Customer's bank; Visa / Mastercard / NPCI | Not modelled (hidden behind the PSP) |
| **PSP / payment aggregator** | Razorpay, PayU, Stripe | `SimulatedPspClient` inside payment-service |
| **Platform** | The company running this system | All services in this repo |
| **Admin** | Platform's ops / finance staff | `admin` login |
| **Tenant** | An organisation on the platform | `acme`, `globex` |
| **Merchant** | A business selling to customers | `merchant1` (M1), `merchant2` (M2) |
| Merchant's bank | Where payouts finally arrive | Not modelled; the `SETTLED` status stands in for it |

### Data hierarchy inside the platform

```mermaid
flowchart TD
    P[Platform] --> A[Admin users<br/>see all tenants]
    P --> T[Tenant]
    T --> M[Merchant]
    M --> PAY[Payments<br/>order, amount, status]
    PAY --> R[Refunds]
    PAY -. event .-> LT[Ledger transactions]
    M --> LA[Ledger accounts<br/>MERCHANT_RECEIVABLE, PSP_CLEARING]
    LT --> LE[Ledger entries<br/>signed amounts, sum = 0]
    LA --> LE
```

## Product, problem and solution

**Product.** A payment-processing backend for merchants: accept a payment, authorize and capture it through a PSP, refund it, and keep an auditable accounting record of every cent.

**Problem.** In payment systems three things go wrong at scale: (1) retries and redelivered messages create **duplicate charges and postings**; (2) concurrent operations let balances go **negative or inconsistent**; (3) separate systems (payments, accounting, PSP) silently **drift apart** and nobody notices until month-end. Tenant data leakage and a single slow component taking everything down are the usual secondary risks.

**Solution.**
1. **Idempotent by construction**: database unique keys on order, refund and ledger-transaction ids, so retries and redeliveries are harmless.
2. **A double-entry ledger** that only accepts balanced postings and locks accounts in a fixed order, so money is conserved and balances cannot go negative under concurrency.
3. **Event-driven microservices** (payment → Kafka → ledger) so one side can be down or slow without losing data; poison events go to a dead-letter topic.
4. **Reconciliation as a safety net** that detects and reports any divergence between payments, ledger and PSP.
5. **Tenant-scoped security** (JWT + RBAC at every service) so one merchant never sees another's data.

## Expected impact (rough estimates)

> **Read this first.** The figures below are **rough sizing estimates** for one mid-size node (about 8 vCPU / 16 GB) running PostgreSQL 15 and a single-broker Kafka, with the PSP simulated (a real PSP adds its own latency). They are **not** a week-long soak test and should not be quoted as measured results. Where a number was actually observed on a 12-core dev machine (shared with the load generator), it is marked **Measured**; everything else is **Estimated**. Re-run `loadtest/` on your own hardware to confirm.

| # | Impact | Technology | Number | Basis |
|---|---|---|---|---|
| 1 | **Payment API capacity and latency** | Spring Boot 3 / Tomcat, HikariCP (20 connections), PostgreSQL 15, Spring Cloud Gateway | ~1,000–1,500 captures/s per payment-service instance, p95 latency ≈ 100–150 ms (excluding real PSP time); at ~30 % average utilisation ≈ **10–25 million payment operations per day per instance**, scaling roughly linearly by adding instances | Throughput/latency **Measured** (≈1,400 capture req/s, p95 ≈ 98 ms, 0 errors over 20,000 payments); daily volume **Estimated** |
| 2 | **Duplicate protection (idempotency)** | PostgreSQL unique constraints, Kafka keyed by `orderId`, idempotent producer (`acks=all`) | Target **0 duplicate charges and 0 duplicate postings**; every retry or redelivery resolves to the original result | **Measured**: 200 orders × 10 concurrent identical requests → 0 duplicates; 20 parallel identical postings → 1 posting. Behaviour at millions of retries is **Estimated** from the constraint guarantees |
| 3 | **Ledger correctness and throughput** | PostgreSQL `FOR UPDATE` ordered locking, balance checkpoint every 500 entries, Kafka consumers (6 threads) | **0 negative balances and ledger sum always 0**; ≈ 500–1,000 postings/s on a single hot merchant account (limited by that account's row lock), roughly **2,000–4,000 postings/s** across many merchants; balance read cost bounded to ≤ ~500 entries instead of full history | Integrity **Measured** (~44,000 ledger events in one run, total of all balances = 0; 40 racing debits on a balance of 100 → exactly 10 accepted). Throughput figures **Estimated** (earlier un-optimised run drained 145–540 events/s on one hot account) |
| 4 | **Reconciliation speed and resilience** | Keyset-paged grouped SQL aggregates, internal REST feeds, Kafka log retention (7 days default) | Reconcile **~120,000 payments in ≈ 10–15 s** (≈ 4× faster than offset paging) and **~1 million payments in under ~3 minutes**; ledger can be offline for up to the Kafka retention period (**7 days**) and still catch up with no data loss; 5 discrepancy types detected | Offset-paging time **Measured** (51.5 s for 122,250 payments, 0 false discrepancies); keyset speed-up and 1M figure **Estimated**; outage catch-up **Measured** (stop ledger → capture → restart → receivables 100 → 150) |

### Scaling the estimates
* Payments scale by adding `payment-service` instances behind the gateway (stateless, JWT).
* Ledger scales by adding consumers up to the partition count (6 by default; raise `app.kafka.partitions`), since each order maps to exactly one partition.
* Hot-merchant ceiling comes from the single receivable-account row lock; spreading volume over more merchants or sub-accounts raises it.

## Problem → solution mapping

| Problem in real payment systems | How this project handles it |
|---|---|
| Client retries / timeouts cause **duplicate charges** | `UNIQUE(tenant_id, order_id)`; the `INITIATED` row is committed *before* the PSP call; refunds are idempotent on `refund_id` |
| Event redelivery causes **double postings** | Ledger transaction keyed by business id (`CAP-<paymentId>`, `REF-<refundId>`) with unique constraints; duplicate delivery is a no-op |
| Concurrent debits **overdraw** an account | `SELECT … FOR UPDATE` in ascending account-id order; balance recomputed under lock; negative result rejected |
| Money "appears" or "vanishes" | Every posting sums to **zero**; balances come from the entries (checkpoint + later entries), and a test proves the checkpoint never drifts from a full recomputation |
| One service is down while payments keep flowing | Kafka buffers events; the ledger catches up on restart (verified, see below) |
| Lost or inconsistent events | **Reconciliation** service compares payments ↔ ledger ↔ PSP statement and files discrepancy reports |
| Tenant data leaks | Tenant and merchant come from the **JWT**, never from request input; other tenants' ids return 404 |

## Architecture

```mermaid
flowchart LR
    Client([Merchant / Admin])
    GW[api-gateway :8080<br/>Spring Cloud Gateway]

    subgraph Services
        AUTH[auth-service :8084<br/>login / refresh JWT]
        PAY[payment-service :8081<br/>payment lifecycle + simulated PSP]
        LED[ledger-service :8082<br/>double-entry ledger]
        REC[reconciliation-service :8083<br/>daily discrepancy detection]
    end

    K[(Kafka<br/>payment.events<br/>payment.events.DLT)]

    subgraph Postgres [PostgreSQL - one database per service]
        DB1[(auth_db)]
        DB2[(payment_db)]
        DB3[(ledger_db)]
        DB4[(recon_db)]
    end

    Client -->|HTTPS + Bearer JWT| GW
    GW -->|/api/v1/auth| AUTH
    GW -->|/api/v1/payments| PAY
    GW -->|/api/v1/ledger| LED
    GW -->|/api/v1/reconciliation| REC

    PAY -->|PaymentEvent, key = orderId| K
    K -->|consume, idempotent| LED
    REC -.->|/internal feeds + API key| PAY
    REC -.->|/internal feeds + API key| LED

    AUTH --- DB1
    PAY --- DB2
    LED --- DB3
    REC --- DB4
```

| Module | Port | Owns | Responsibility |
|---|---|---|---|
| `common` | – | – | Shared library: JWT validation, RBAC config, error model, `PaymentEvent` contract |
| `api-gateway` | 8080 | – | Single public entry point; `/internal/**` is deliberately **not** routed |
| `auth-service` | 8084 | `auth_db` | Users, login, refresh tokens |
| `payment-service` | 8081 | `payment_db` | Payment state machine, PSP calls, publishes events |
| `ledger-service` | 8082 | `ledger_db` | Consumes events, posts balanced entries, balances, running balance, summary |
| `reconciliation-service` | 8083 | `recon_db` | Scheduled/manual reconciliation, discrepancy reports |

Every service validates the JWT itself (no trust in the network), so a request that bypasses the gateway is still authenticated.

## Application flow

### 1. Authorize → capture → ledger posting

```mermaid
sequenceDiagram
    autonumber
    actor M as Merchant
    participant GW as api-gateway
    participant A as auth-service
    participant P as payment-service
    participant PSP as PSP (simulated)
    participant K as Kafka
    participant L as ledger-service

    M->>GW: POST /auth/login
    GW->>A: forward
    A-->>M: access + refresh JWT (tenant_id, merchant_id, role)

    M->>GW: POST /payments {orderId, amount, token}
    GW->>P: forward (JWT)
    P->>P: INSERT payment INITIATED (unique tenant+orderId) and COMMIT
    P->>PSP: authorize
    PSP-->>P: approved + authCode
    P->>P: INITIATED -> AUTHORIZED
    P-->>M: 200 payment (card token masked)

    M->>GW: POST /payments/{id}/capture
    GW->>P: forward
    P->>P: lock payment row, validate state machine
    P->>PSP: capture
    P->>P: AUTHORIZED -> CAPTURED, COMMIT
    Note over P: event is sent only AFTER the commit
    P--)K: PaymentEvent CAPTURED (key = orderId)
    P-->>M: 200 captured

    K--)L: deliver event
    L->>L: lock accounts (id order), skip if CAP-id already posted
    L->>L: INSERT +100 merchant receivable / -100 PSP clearing, COMMIT
    L-->>K: ack offset (after DB commit)
```

### 2. Refund

```mermaid
sequenceDiagram
    autonumber
    actor M as Merchant
    participant P as payment-service
    participant K as Kafka
    participant L as ledger-service

    M->>P: POST /payments/{id}/refund {refundId, amount}
    alt refundId already used with same amount
        P-->>M: 200 (idempotent replay, no new event)
    else amount > captured - refunded
        P-->>M: 422 REFUND_EXCEEDS_CAPTURE
    else valid
        P->>P: save refund, CAPTURED/REFUNDED -> REFUNDED, COMMIT
        P--)K: PaymentEvent REFUNDED
        K--)L: deliver
        L->>L: -amt receivable (balance re-checked under lock) / +amt clearing
        alt balance would go negative or poison message
            L--)K: publish to payment.events.DLT (no retry storm, partition not blocked)
        end
    end
```

### 3. Payment state machine

```mermaid
stateDiagram-v2
    [*] --> INITIATED
    INITIATED --> AUTHORIZED: PSP approved
    INITIATED --> FAILED: PSP declined
    INITIATED --> EXPIRED
    AUTHORIZED --> CAPTURED: capture (partial or full)
    AUTHORIZED --> FAILED
    AUTHORIZED --> EXPIRED
    CAPTURED --> REFUNDED: refund
    CAPTURED --> SETTLED: settle (admin)
    REFUNDED --> REFUNDED: further partial refund
    REFUNDED --> SETTLED
    SETTLED --> [*]
    FAILED --> [*]
    EXPIRED --> [*]
```

### 4. Reconciliation

```mermaid
flowchart TD
    T([Cron 02:00 or POST /reconciliation/run]) --> F1[Pull payment feed<br/>status, captured, refunded, PSP net, updatedAt]
    T --> F2[Pull ledger feed<br/>captured / refunded totals per payment]
    F1 --> C{Compare per payment}
    F2 --> C
    C -->|recent change inside grace window| SKIP[Skip ledger checks - event may be in flight]
    C -->|no ledger posting| D1[CAPTURED_NOT_POSTED]
    C -->|amounts differ| D2[AMOUNT_MISMATCH]
    C -->|refunded > captured| D3[REFUND_EXCEEDS_CAPTURE]
    C -->|PSP net differs| D4[PSP_MISMATCH]
    F2 -->|posting without payment| D5[ORPHAN_LEDGER_POSTING]
    D1 & D2 & D3 & D4 & D5 --> R[(reconciliation_reports<br/>de-duplicated)]
    R --> AR[Previously open issue no longer found -> auto-resolved]
```

### 5. Data model

```mermaid
erDiagram
    PAYMENTS ||--o{ PAYMENT_REFUNDS : has
    PAYMENTS {
        uuid id PK
        string tenant_id
        string order_id "UNIQUE with tenant_id"
        string merchant_id
        decimal amount
        decimal captured_amount
        decimal refunded_amount
        string status
        string psp_auth_code
        long version
    }
    PAYMENT_REFUNDS {
        long id PK
        uuid payment_id FK
        string refund_id "UNIQUE with tenant_id"
        decimal amount
    }
    LEDGER_ACCOUNTS ||--o{ LEDGER_ENTRIES : holds
    LEDGER_TRANSACTIONS ||--|{ LEDGER_ENTRIES : "balanced set, sums to 0"
    LEDGER_ACCOUNTS {
        long id PK
        string tenant_id
        string customer_id
        string account_type "MERCHANT_RECEIVABLE | PSP_CLEARING"
        boolean allow_negative
    }
    LEDGER_TRANSACTIONS {
        long id PK
        string tenant_id
        string transaction_id "UNIQUE with tenant_id"
        uuid payment_id "no FK - other service"
        string type "CAPTURE | REFUND | ADJUSTMENT"
    }
    LEDGER_ENTRIES {
        long id PK
        long transaction_id FK
        long account_id FK
        decimal amount "signed"
        string entry_id "UNIQUE with tenant_id and transaction_id"
    }
```

`app_users` lives in `auth_db`; `reconciliation_reports` lives in `recon_db`.

## Run it

Prerequisites: Java 17, Maven 3.6+, `make`, Docker (+ Compose v2).

```bash
make images                       # compile ALL modules once, build 6 images, save them to infrastructure/images/ with a tag
make up                           # load images from infrastructure/images and start 8 containers (no building)
make ps                           # wait until all show (healthy)
make down                         # stop (keeps data)   |   make destroy  # stop and delete the database volume
```

* Choose the version tag with `TAG`: `make images TAG=1.0.1 && make up TAG=1.0.1`. Archives are named `infrastructure/images/<service>-<TAG>.tar.gz`.
* If your user needs sudo for Docker: `make DOCKER="sudo docker" images up`.
* `make help` lists all targets (`build`, `test`, `images`, `load`, `up`, `down`, `destroy`, `logs`, `clean`).
* The compose file (`infrastructure/docker-compose.yml`) uses **pre-built images only** (`pull_policy: never`); it never builds. Copy `infrastructure/` to another machine, run `make load up`, and it starts from the archives.

Only the gateway (`:8080`) and the demo UI (`:3000`) are published. Postgres and Kafka are reachable inside the compose network only; use `docker compose -f infrastructure/docker-compose.yml exec postgres psql -U postgres -d ledger_db` to inspect data.

### Demo UI (http://localhost:3000)

A small no-build web console (plain HTML/JS, served by nginx, which proxies `/api` to the gateway) that drives the **real** API so the flow is easy to see:

1. Click a login button (`merchant1`, `merchant2`, or `admin`).
2. **Authorize payment** → pick the new row: the state chips show `INITIATED → AUTHORIZED → …`.
3. **Capture**, then watch the **Ledger** panel update within ~2 s (event travels payment-service → Kafka → ledger-service). Each ledger transaction shows its entries and a `0.00 ✓` sum check.
4. **Refund** part of it, then **Replay last request** (idempotency: nothing new appears) and **Try over-refund** (rejected with `422`).
5. Log in as `merchant2` to see a different tenant's empty view, or as `admin` to run **reconciliation**.

The **Request log** at the bottom right lists every call and its HTTP status.

Demo users (seeded by `auth-service`; disable with `SEED_DEMO_DATA=false`):

| user | password | role | tenant / merchant |
|---|---|---|---|
| `merchant1` | `merchant123` | MERCHANT | acme / M1 |
| `merchant2` | `merchant123` | MERCHANT | globex / M2 |
| `admin` | `admin123` | ADMIN | all tenants |

```bash
G=localhost:8080; J='Content-Type: application/json'
TOKEN=$(curl -s $G/api/v1/auth/login -H "$J" -d '{"username":"merchant1","password":"merchant123"}' | jq -r .accessToken)
H="Authorization: Bearer $TOKEN"

ID=$(curl -s $G/api/v1/payments -H "$H" -H "$J" \
  -d '{"orderId":"ORD-1","amount":100,"currency":"USD","paymentMethodToken":"tok_4242424242424242"}' | jq -r .id)
curl -s -X POST $G/api/v1/payments/$ID/capture -H "$H"
curl -s -X POST $G/api/v1/payments/$ID/refund -H "$H" -H "$J" -d '{"refundId":"R-1","amount":30}'
curl -s $G/api/v1/ledger/accounts -H "$H"     # receivable 70 / clearing -70
curl -s $G/api/v1/ledger/summary  -H "$H"     # captured 100, refunded 30, outstanding 70
```
A token ending in `decline` (e.g. `tok_decline`) makes the simulated PSP decline.

Configuration (env vars, with dev defaults): `JWT_SECRET` (≥32 chars — **change it**), `INTERNAL_API_KEY` (**change it**), `POSTGRES_USER/PASSWORD`, `RECON_CRON`, `RECON_GRACE_SECONDS`.

### Run without Docker (development)

```bash
mvn clean verify                                   # build + all tests (no Docker needed); or: make test
# start Postgres (4 databases: auth_db payment_db ledger_db recon_db) and Kafka locally, then per service:
mvn -pl payment-service spring-boot:run            # likewise auth-service, ledger-service, reconciliation-service, api-gateway
```
Each service exposes Swagger UI at `/swagger-ui.html` on its own port when run this way.

## API

| Service | Endpoints |
|---|---|
| auth | `POST /api/v1/auth/login`, `POST /api/v1/auth/refresh` |
| payment | `POST /api/v1/payments`, `POST …/{id}/capture`, `POST …/{id}/refund`, `POST …/{id}/settle` (admin), `GET …/{id}`, `GET /api/v1/payments?status=` |
| ledger | `GET /api/v1/ledger/accounts`, `…/accounts/{id}/balance`, `…/entries`, `…/running-balance?from=&to=`, `GET /ledger/summary`, `POST /ledger/transfers` (admin) |
| reconciliation (admin) | `POST /api/v1/reconciliation/run`, `GET /api/v1/reconciliation/reports` |
| internal (service key only, not routed by gateway) | `GET /internal/payments/reconciliation`, `GET /internal/ledger/postings` |

Errors are JSON `{status, code, message}`: `409` invalid transition / reused id, `422` refund > captured or insufficient balance, `404` not found *or other tenant*, `403` wrong role, `401` no/invalid token.

## Design decisions

* **Database per service.** No cross-service foreign keys or joins (e.g. `ledger_transactions.payment_id` is a plain UUID). Cross-service consistency comes from events plus reconciliation.
* **Events publish after commit** (`@TransactionalEventListener(AFTER_COMMIT)`), so the ledger never sees a rolled-back capture. If the publish itself fails, reconciliation detects the gap. A transactional outbox would close it completely (see Future work).
* **Kafka keyed by `orderId`, one topic (`payment.events`)** gives per-order ordering: a capture and its later refunds share a partition. (Separate captured/refunded topics would not be ordered relative to each other, and a refund could be processed before its capture.) The ledger consumer commits offsets only after its DB transaction commits.
* **Ledger accounts.** Each merchant has a `MERCHANT_RECEIVABLE` account (never negative) and a `PSP_CLEARING` contra account. Capture is `+amt receivable / −amt clearing`; a refund is the mirror image.
* **Order uniqueness is per tenant**, so one tenant's order numbers can't collide with or reveal another's.
* **PSP is simulated** in-memory (`SimulatedPspClient`). Its statement resets on restart, so `PSP_MISMATCH` is only raised when the PSP knows the auth code.
* **Reconciliation grace window** (default 5 min) avoids false alarms for events still in flight.

## Optimizations and their impact

| Optimization | Where | Impact |
|---|---|---|
| Ordered row locking (`ORDER BY id` + `FOR UPDATE`) | `LedgerAccountRepository.lockAllOrdered` | Opposing concurrent transfers cannot deadlock. *Tested:* 40 threads running A→B and B→A at once all complete and the total is conserved |
| Balance recomputed **under lock** | `LedgerService.post` | No overdraft under races. *Tested:* 40 parallel 10-unit debits against a balance of 100 → exactly 10 succeed, final balance 0 |
| Idempotency check after lock, unique constraints as backstop | `LedgerService`, `V1__ledger.sql` | Redelivery is a no-op. *Tested:* 20 parallel identical postings → one posting; duplicate Kafka message → posted once |
| Kafka decoupling + durable log | payment → ledger | Payments keep succeeding while the ledger is down. *Verified live:* ledger stopped, payment captured (HTTP 200), ledger restarted → receivables caught up from 100 to 150 with no manual step |
| Kafka consumer concurrency (6 threads = partitions) and dead-letter handling | `application.yml`, `KafkaErrorHandlingConfig` | Parallel consumption across orders; failures are logged with cause and parked in `payment.events.DLT` instead of blocking the partition |
| Retry + dead-letter topic with non-retryable business errors | `KafkaErrorHandlingConfig` | A poison/over-refund event goes to `payment.events.DLT` instead of blocking the partition. *Tested:* rejected refund followed by a valid one → valid one still posted |
| No DB transaction held during PSP I/O on initiate (commit row → call PSP → update) | `PaymentService.initiate` | Connection pool is not tied up by slow PSP calls; a retry mid-authorization hits the existing row (no double authorize) |
| Reconciliation reads **keyset-paged grouped aggregates** (1,000 payments per call, `WHERE id > cursor`) instead of per-payment lookups or `OFFSET` | `LedgerEntryRepository.postedTotalsByPayment`, `/internal/*` feeds | Page cost stays flat as the dataset grows; offset version measured at 51.5 s for 122k payments, keyset expected several times faster *(estimate)*; reports are de-duplicated and auto-resolved |
| Balance **checkpoint** (`balance_snapshot` + `snapshot_entry_id`, folded every 500 entries) read in a single SQL statement | `LedgerEntryRepository.balanceOf`, `LedgerService.checkpoint` | Overdraft check no longer sums the account's whole history, which the first load test showed slowing refunds as entries grew; entries remain the source of truth *(drift-tested under concurrency)* |
| Index `ledger_entries(account_id, id)` | `V1__ledger.sql` | `SUM(amount)` for the post-checkpoint tail and running-balance scans use the index *(not benchmarked)* |
| Hibernate JDBC batching (`batch_size=50`, `order_inserts`) | `ledger-service` config | Fewer round-trips when inserting multi-leg postings |
| Kafka producer `acks=all` + idempotence | `payment-service` config | No duplicated or lost events from producer retries |
| Layered Docker images built from the already-compiled jars (modules compiled once, not once per image), non-root JRE runtime, `MaxRAMPercentage` | `Makefile`, `Dockerfile` | Code-only changes rebuild just the small application layer; smaller attack surface; heap sized to the container limit |
| Internal endpoints guarded by API key and not routed by the gateway | `InternalApiKeyFilter`, gateway routes | Reconciliation feeds are unreachable from outside the network (verified: `/internal/*` via gateway → 404) |

## Testing

```bash
mvn clean verify     # 23 tests across modules, H2 (PostgreSQL mode) + embedded Kafka; no Docker needed
```

| Module | Covers |
|---|---|
| auth-service | token claims (tenant, merchant, role), bad password, refresh vs access token misuse |
| payment-service | state machine, idempotent initiate/capture/refund (one event each even on retry), refund > captured, decline path, tenant isolation, RBAC, internal key |
| ledger-service | balanced entries (sum = 0), idempotent posting, parallel debits, deadlock freedom, duplicate deliveries, tenant isolation, **real Kafka consumer** (embedded broker) |
| reconciliation-service | all five discrepancy types, de-duplication, auto-resolve |

Also verified end-to-end with `docker compose` (full flow through the gateway, cross-tenant 404, `/internal` not exposed, ledger-outage catch-up).

**Limitations:** concurrency tests run on H2; production uses PostgreSQL `FOR UPDATE`, exercised only through the compose smoke test and the `loadtest/` tool (`cd loadtest && go run . -payments 20000 -workers 64` against a running stack), not a long soak test. The impact table above mixes a few measured data points with rough estimates and says which is which; no week-long run was performed. The Kafka test is slow (~1 min) because it starts an embedded ZooKeeper and broker.

## CI/CD (GitHub Actions)

Container image publishing is automated by per-service workflows that call reusable `/.github/workflows/ci.yml`.

- **Trigger syntax:** each service workflow runs on pushes to `main`, tags matching `v*`, and manual dispatch.
- **Versioning flow:** `/.github/workflows/version-bump.yml` bumps `VERSION` patch on each push to `main` and commits it.
- **Build flow:** each service has its own workflow file, and each one builds/pushes exactly one image.
- **Destination:** GitHub Container Registry (`ghcr.io`).
- **Output:** each image is tagged with version (`VERSION`), branch, Git tag, SHA, and `latest` (default branch).

For full workflow syntax and behavior details, see `docs/CI.md`.

## Project layout

```
pom.xml                      parent (Spring Boot 3.3, Spring Cloud BOM, module list)
Makefile                     build all modules, build/save/load images, start/stop the stack
auth-service/Dockerfile      service-specific image recipe for auth-service
payment-service/Dockerfile   service-specific image recipe for payment-service
ledger-service/Dockerfile    service-specific image recipe for ledger-service
reconciliation-service/Dockerfile  service-specific image recipe for reconciliation-service
api-gateway/Dockerfile       service-specific image recipe for api-gateway
infrastructure/
  docker-compose.yml         postgres + kafka + 5 services + ui, from pre-built images
  postgres/                  creates one database per service
  images/                    saved image archives (<service>-<TAG>.tar.gz), created by `make images`
loadtest/                    Go load + consistency tool (throughput, idempotency, ledger invariants)
ui/                          demo web console (static HTML/JS + nginx)
docs/                        project documentation
  CI.md                      CI/CD workflow syntax, versioning, registry destination, outputs
common/                      shared library (security, errors, event contract)
auth-service/  payment-service/  ledger-service/  reconciliation-service/  api-gateway/
```

## Future work
Transactional outbox (exactly-once publishing), multi-currency/FX, merchant webhooks, per-merchant rate limiting at the gateway, OpenTelemetry tracing, balance snapshots, Testcontainers suite against real PostgreSQL/Kafka, service discovery, Helm chart.
