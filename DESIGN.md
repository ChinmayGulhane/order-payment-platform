# Order and payment platform: design for approval

Status: proposal, 30 December 2026. No application code exists yet.

## 1. Scope

A shop sells physical goods. Customers sign up, order, pay, and receive an invoice. Staff manage stock, refunds, legacy imports and reconciliation. All data is synthetic, and payments run only in the provider's test mode.

Out of scope: real money, shipping carriers, tax calculation beyond one flat configurable rate, multiple warehouses, multiple currencies in one order, Kubernetes.

## 2. Versions

Checked on 30 December 2026 against Maven Central, npm, endoflife.date and the Spring Boot 4.2.1 dependency list.

| Component | Choice | Reason |
|---|---|---|
| Java | 25 LTS (25.0.5.1) | Latest LTS. 27 is newer but not LTS. |
| Spring Boot | 4.2.1 | Latest stable; supports Java 17 to 27. |
| Spring Cloud | 2026.0.1 | The release train that matches Boot 4.2. |
| PostgreSQL | 18.7 | **Not the newest.** 19.0 is a first release, and Flyway's PostgreSQL support currently lists 18 as its newest tested major version. |
| Flyway | 12.11.0 | **Not the newest** (13.15.0). This is the version Boot 4.2.1 manages and tests. |
| Kafka | 4.4.0 | Matches the client Boot manages. Runs in KRaft mode, without ZooKeeper. |
| Redis | 8.12.2 | Latest stable. |
| Nginx | 1.30.9 | Stable branch; 1.31 is mainline. |
| Keycloak | 26.8.4 | Latest stable. |
| Testcontainers | 2.0.5 | Managed by Boot. |
| Node.js | 24 LTS | Supported until April 2028. |
| React / TypeScript / Vite | 19.3.1 / 7.1.2 / 8.4.6 | Latest stable. `typescript-eslint` does not support TypeScript 7 yet, so linting uses `oxlint`. |

Patch versions are pinned in the repository. Dependabot proposes updates and CI tests them.

## 3. Architecture

```mermaid
flowchart TB
  B[Browser: React portals]
  P[Payment provider, test mode]
  subgraph Edge
    N[Nginx: TLS, static files, load balancing]
  end
  subgraph Apps
    G[API gateway x2]
    O[Order service x2]
    I[Inventory service]
    Y[Payment service]
    M[Notification service]
    K[Keycloak]
  end
  subgraph Data
    R[(Redis)]
    D[(PostgreSQL: one database per service)]
    Q[[Kafka]]
  end
  S[Mailpit: local mail catcher]
  B --> N
  P -->|signed webhooks| N
  N --> G
  N --> K
  G -->|through Nginx internal listener| O
  G --> I
  G --> Y
  G --> R
  O -->|price lookup| I
  O --> D
  I --> D
  Y --> D
  M --> D
  K --> D
  O <--> Q
  I <--> Q
  Y <--> Q
  Q --> M
  K -->|account emails| M
  M --> S
  Y --> P
```

### Responsibilities

| Component | Owns | Does not do |
|---|---|---|
| Gateway | Login session, token relay, per-user rate limits, routing | Business rules |
| Order | Orders, checkout workflow, invoices, legacy import | Stock counts, card data |
| Inventory | Products, prices, stock, reservations | Order status |
| Payment | Payments, refunds, webhooks, reconciliation | Deciding whether an order is valid |
| Notification | Email templates, delivery, retries | Deciding when a business event happened |
| Keycloak | Users, passwords, roles, MFA | Customer order data |

### Checkout flow

```mermaid
sequenceDiagram
  participant C as Customer
  participant O as Order
  participant I as Inventory
  participant Y as Payment
  participant P as Provider
  C->>O: Create order with Idempotency-Key
  O->>I: Look up current prices (REST)
  O-->>C: 202 Accepted, order PENDING
  O->>I: ReserveStock (Kafka)
  I->>O: StockReserved, expires in 15 min
  O->>Y: RequestPayment (Kafka)
  Y->>P: Create payment with provider idempotency key
  Y->>O: PaymentReady, order AWAITING_PAYMENT
  C->>P: Enter card on provider-hosted fields
  P->>Y: Signed webhook: succeeded
  Y->>O: PaymentSucceeded
  O->>I: CommitReservation
  O-->>C: Order CONFIRMED, email and invoice
```

Failure paths:

- **Out of stock:** the order becomes `REJECTED`; no payment is ever created.
- **Card declined:** the customer can retry until the reservation expires.
- **Reservation about to expire:** Order asks Payment to cancel at the provider first, and releases stock only once the cancellation is confirmed.
- **Payment succeeds despite cancellation:** the success wins if stock is still held; otherwise it is refunded automatically.

### Decisions to defend

| # | Decision | Alternative | Why, and what it costs |
|---|---|---|---|
| 1 | Microservices | Modular monolith | Your brief asks for them, and they let us show failure isolation. **For a real team of this size I would choose a modular monolith.** Say so in interviews. Cost: eventual consistency and more to operate. |
| 2 | Order service orchestrates the checkout saga | Services react to each other's events | The workflow is readable and testable in one place. Cost: Order knows about the other participants. |
| 3 | Transactional outbox with a polling publisher | Writing to the database and Kafka separately; Debezium | Separate writes can lose events. Polling avoids another heavy container. Cost: slight delay and polling load. A PostgreSQL advisory lock keeps one active publisher per service, which preserves order. |
| 4 | At-least-once delivery with idempotent consumers | Kafka exactly-once | Kafka transactions do not cover our database or the payment provider. Cost: every consumer needs a processed-message table. |
| 5 | Gateway holds tokens; browser gets an `HttpOnly` cookie | Tokens in browser storage | Injected script cannot read the tokens. Cost: server-side sessions in Redis, and CSRF protection. |
| 6 | Keycloak | Custom authentication | Password storage, MFA and OIDC are easy to get wrong. Cost: a large container and its own configuration. |
| 7 | One PostgreSQL server, separate databases and logins | One server per service | Keeps ownership boundaries on a 16 GB laptop. Cost: a shared point of failure. |
| 8 | Servlet stack with virtual threads | Reactive WebFlux | Simple blocking code and readable stack traces. Cost: the database pool still limits concurrency. |
| 9 | Synchronous price lookup | Copy prices into Order through events | Simple and always current. Cost: no new orders while Inventory is down. Uses a timeout and circuit breaker. |
| 10 | Money as integer minor units plus currency | Floating point | No rounding drift. |

### Load balancing and failover

Nginx balances two gateway instances on the public side and two order instances on an internal listener.

- Open-source Nginx uses **passive** health checks: it stops sending traffic after real requests fail (`max_fails`, `fail_timeout`). Active probing is an Nginx Plus feature. Docker separately checks each readiness endpoint.
- By default Nginx does not resend a `POST` that has already reached an instance. We keep that, and clients retry safely with the same `Idempotency-Key`.
- The demo kills one order instance under load and reports the measured error count.
- Nginx, PostgreSQL, Redis and Kafka remain single points of failure. A production design would replicate each of them.

### What Redis is used for

Gateway sessions, rate-limit counters, and a short-lived product cache. Orders and payments never depend on Redis for correctness; database constraints do that job.

### Memory estimate

These are estimates to be measured in phase 1 and later.

| Group | Estimate |
|---|---|
| Seven JVM service instances, about 400 MB each | 2.8 GB |
| Keycloak | 0.75 GB |
| Kafka | 0.7 GB |
| PostgreSQL, Redis, Nginx, Mailpit | 0.5 GB |
| Grafana, Prometheus, Loki, Tempo | 1.2 GB |
| **Total** | **about 6 GB** |

Your laptop has 16 GB, with 4.6 GB free when checked. Compose profiles (`core`, `ha`, `observability`) will let you run only what you need.

## 4. Data model

Every table also has `created_at`; mutable rows have `updated_at` and a `version` column for optimistic locking. IDs are UUIDv7. No foreign key crosses a service boundary.

### Order database

| Table | Key columns | Important constraints |
|---|---|---|
| `orders` | `id`, `customer_id`, `status`, `currency`, `subtotal_minor`, `tax_minor`, `total_minor`, `source`, `legacy_id` | Unique `legacy_id`; total equals subtotal plus tax |
| `order_items` | `order_id`, `product_id`, `sku`, `name`, `unit_price_minor`, `quantity` | Quantity above 0. Name and price are snapshots, so later price changes do not alter old orders |
| `order_status_history` | `order_id`, `from_status`, `to_status`, `reason`, `actor` | Append-only |
| `idempotency_keys` | `customer_id`, `key`, `request_hash`, `order_id`, `expires_at` | Unique (`customer_id`, `key`). Same key with a different body returns 422 |
| `invoices` | `order_id`, `number`, `issued_at` | Unique `order_id` and unique `number` |
| `import_runs`, `import_errors` | `run_id`, `row_ref`, `field`, `code`, `message` | Personal data is masked in messages |

### Inventory database

| Table | Key columns | Important constraints |
|---|---|---|
| `products` | `id`, `sku`, `name`, `price_minor`, `currency`, `active` | Unique `sku` |
| `stock` | `product_id`, `on_hand`, `reserved` | `reserved` between 0 and `on_hand` |
| `reservations` | `id`, `order_id`, `status`, `expires_at` | Unique `order_id` |
| `reservation_items` | `reservation_id`, `product_id`, `quantity` | Quantity above 0 |

Overselling is prevented by locking the stock rows with `SELECT ... FOR UPDATE`, checking every line, then updating. Rows are locked in product ID order to avoid deadlocks. This replaced a single conditional `UPDATE` in phase 2, because it reports every short item at once and never needs a partial undo. The `CHECK` constraint is the backstop.

### Payment database

| Table | Key columns | Important constraints |
|---|---|---|
| `payments` | `id`, `order_id`, `amount_minor`, `currency`, `status`, `provider_ref` | Unique `order_id`; unique `provider_ref` |
| `refunds` | `id`, `payment_id`, `amount_minor`, `status`, `provider_ref`, `requested_by` | The payment row is locked while checking that total refunds do not exceed the payment |
| `webhook_events` | `provider_event_id`, `type`, `payload`, `processed_at` | Unique `provider_event_id` |
| `reconciliation_runs`, `reconciliation_items` | `run_id`, `provider_ref`, `mismatch_type`, `resolution` | |

No card number ever reaches our systems.

### Notification database

| Table | Key columns | Important constraints |
|---|---|---|
| `email_jobs` | `dedupe_key`, `template`, `recipient`, `payload`, `status`, `attempts`, `next_attempt_at` | Unique `dedupe_key`. Account-link payloads are encrypted and cleared after sending |

### In every service

- `outbox_events` (except Notification, which publishes nothing) and `processed_messages`, for reliable messaging.
- `audit_log`: actor, action, target, result, trace ID. The application login can insert and read, but not update or delete.

### Status rules

```mermaid
stateDiagram-v2
  [*] --> PENDING
  PENDING --> REJECTED: no stock
  PENDING --> AWAITING_PAYMENT: stock reserved, payment ready
  PENDING --> CANCELLED: expired before the payment was ready
  AWAITING_PAYMENT --> CONFIRMED: payment succeeded
  AWAITING_PAYMENT --> CANCELLED: expired or cancelled
  CONFIRMED --> PARTIALLY_REFUNDED: partial refund
  CONFIRMED --> REFUNDED: full refund
  PARTIALLY_REFUNDED --> REFUNDED: remainder refunded
```

### How a double charge is prevented

1. A unique idempotency key means a repeated click returns the same order.
2. A unique `order_id` allows one payment per order.
3. The provider receives an idempotency key derived from our payment ID.
4. A unique provider event ID makes repeated webhooks harmless.
5. Status changes are guarded, so late or out-of-order events cannot move a payment backwards.
6. Daily reconciliation compares our records with the provider's and reports anything that slipped through.

## 5. Selected features

**Payment provider.** Stripe test mode behind a `PaymentProvider` interface. A fake provider that signs its own webhooks runs in CI, so tests need no account or network. Webhook handling verifies the signature on the raw body, then stores the event and applies it in one short transaction before returning 200. This changed in phase 4: applying it is a single status change, and if it fails the provider simply sends it again, so no extra queue is needed.

**Email.** Business emails start from Kafka events. A worker retries with exponential backoff and jitter, then marks the job `DEAD` for an admin to replay. Keycloak normally sends verification and reset emails synchronously, so a small Keycloak extension will hand them to Notification instead. This is the riskiest integration in the design; the fallback is Keycloak's built-in SMTP sending. SMTP cannot guarantee exactly-once delivery, so a rare duplicate email is possible.

**Legacy import.** Spring Batch reads a separate `legacy` database seeded with deliberately messy synthetic data. Valid rows are imported, and invalid rows go to a downloadable error report. A dry-run mode validates only. The unique `legacy_id` makes reruns safe. Imported orders never trigger payments or emails.

**API versions.** `/api/v1` and `/api/v2` share one domain model and differ only in request and response classes. v1 uses decimal amounts and page numbers. v2 uses a money object and cursor pagination. v1 returns `Deprecation` and `Sunset` headers. Contract tests stop v1 from changing by accident.

**Operations.** JSON logs with trace IDs, Micrometer metrics, OpenTelemetry traces that continue across Kafka, and Grafana dashboards. Backups use scheduled `pg_dump` with an automated restore test. Up to one backup interval of data could be lost; production would add continuous WAL archiving.

## 6. Threat model

**Assets:** accounts and sessions, personal data, payment state, the ability to refund, secrets, audit records.

**Trust boundaries:** internet to Nginx; provider to webhook endpoint; gateway to services; services to data stores; developer to CI.

| Threat | OWASP 2025 | Control | How we test it |
|---|---|---|---|
| Customer reads another customer's order | A01 | Ownership check in the service query; returns 404 | Two-user integration test on every order endpoint |
| Customer calls an admin endpoint | A01 | Roles checked in each service, not only at the gateway | Role and endpoint matrix test |
| Service reached without the gateway | A01, A07 | Only Nginx publishes ports; each service validates the JWT signature, issuer and audience | Requests with missing, expired and wrong-audience tokens |
| Stolen admin password | A07 | MFA required; admin endpoints also check the token's authentication level | Login without a second factor is refused |
| Password guessing | A07 | Keycloak lockout and Nginx rate limits | Scripted repeated logins |
| Session theft or CSRF | A01, A02 | `HttpOnly`, `Secure`, `SameSite` cookies; CSRF token; content security policy | Cross-site request test; header checks |
| Forged or replayed webhook | A08 | Signature, timestamp tolerance, unique event ID | Bad signature, old timestamp and duplicate tests |
| Client changes the price | A06 | The server looks up every price; client totals are ignored | Tampered request test |
| Double charge or excess refund | A06 | Section 4 controls; row lock on refunds | Concurrent request tests |
| Injection or script in text fields | A05 | Parameterised queries, validation, React escaping | Injection payload tests; ZAP baseline scan |
| Spreadsheet formula in the error report | A05 | Cells starting with formula characters are escaped | Payload test |
| Secret committed to Git | A04, A02 | Ignored `.env`, Docker secrets, gitleaks in CI | CI fails on a planted dummy secret |
| Vulnerable dependency or image | A03 | Dependabot, Trivy, pinned GitHub Actions | CI fails on high-severity findings with a fix |
| Admin denies issuing a refund | A09 | Append-only audit log with actor and trace ID | Update and delete refused by the database |
| Personal data in logs | A09 | Field allow-list and masking | Log capture test |
| Server-side request forgery | A01 | No endpoint accepts a URL to fetch | Code review rule |
| Request flooding | A06 | Rate limits, body size limits, timeouts | Load test expecting 429 |
| A dependency fails mid-checkout | A10 | Timeouts; saga state is stored; access checks fail closed; errors hide internals | Stop each dependency during checkout |

**Accepted risks for a local demo:** traffic between containers is unencrypted, Kafka has no authentication, TLS certificates are self-signed, and a database administrator could still alter audit rows. Each will be listed in the README with its production fix.

## 7. Repository and tests

One repository: `services/` (Maven multi-module), `web/`, `infra/`, `load/`, `docs/adr/`. Services share only event contracts and small technical helpers, never domain classes.

| Level | Tool | Covers |
|---|---|---|
| Unit | JUnit, AssertJ | Status rules, money, validation |
| Architecture | ArchUnit | Layer and module boundaries |
| Integration | Testcontainers | Real PostgreSQL, Kafka and Redis; concurrency; duplicate messages |
| Contract | OpenAPI comparison, event schemas | v1 stability, event compatibility |
| End-to-end | Playwright with axe | Customer and admin journeys, accessibility |
| Load | k6 | Latency, errors, failover |

CI runs independent jobs in parallel: backend, frontend, security scans, then end-to-end.

## 8. Phased plan

A phase is complete only when its tests have run, CI is green, and I have shown you the actual output. Each ends with trade-offs, three interview questions, and your go-ahead for the next one.

| Phase | Delivers | Proof |
|---|---|---|
| 0 | Repository, one service with a health endpoint, PostgreSQL, Flyway, CI | Stack starts; Testcontainers test passes; CI is green |
| 1 | Create and read orders, status rules, idempotency | 50 concurrent identical requests create one order |
| 2 | Inventory, Kafka, outbox, idempotent consumers | No overselling under concurrency; no lost events when Kafka stops |
| 3 | Keycloak, gateway, HTTPS, roles, admin MFA, UI shell with login | Role matrix tests; browser login works |
| 4 | Payments, webhooks, full checkout saga | Duplicate, forged and out-of-order webhook tests |
| 5 | Refunds and reconciliation | Concurrent refunds stay within the limit; planted mismatches are found |
| 6 | All emails and invoices | Emails arrive after a mail server outage |
| 7 | Customer portal | Playwright checkout, accessibility and mobile tests |
| 8 | Admin portal | Playwright refund, stock and audit journeys |
| 9 | Multiple instances and failover demo | Instance killed under load, with measured results |
| 10 | Legacy import, API v2 beside v1 | Error report matches the planted faults; contract tests |
| 11 | Logs, metrics, traces, dashboards, backups | One trace across all services; restore test passes |
| 12 | Security review, load tests, README, demo script | ZAP and k6 reports |

You could start showing the project in interviews after phase 7. If time runs short, phases 9 and 11 add more interview value than 8 and 10.

## 9. Needed before phase 0

Found on this machine:

| Item | State | Action |
|---|---|---|
| Docker and WSL | Not installed | Required for Compose and Testcontainers. Needs administrator rights and probably a restart |
| JDK 25 | Newest installed is 21 | Install Temurin 25 |
| Maven | Not installed | None; the repository will include the Maven Wrapper |
| Node.js 24 | Installed | None |
| GitHub repository | Not set up | You create it; I push only with your approval |
| Payment test account | Not needed until phase 4 | You put test keys in the ignored `.env` file; do not paste them in chat |
