> **Note:** This suite contains one deliberately failing test to showcase the failure-history and rerun infrastructure. The other 31 of 32 tests pass.

# Crypto Exchange Mock

A mock cryptocurrency exchange with an integration test suite. Everything lives under `src/test/` — there is no `src/main`. One `mvn test` starts the mock as an embedded Spring Boot server, runs the tests against it, and shuts it down.

## Prerequisites

- Java 17+
- Maven 3.9+

## Run the mock (standalone)

```bash
make run-mock              # port 8080
make run-mock PORT=9090    # custom port
```

Endpoints:

- `POST   /api/orders` — place an order (`{symbol, side, price, quantity}`)
- `GET    /api/orders/{id}` — get order state
- `DELETE /api/orders/{id}` — cancel (409 if already terminal)
- `POST   /api/admin/{reset,reject-next,fill-delay,partial-fills}` — test-only config
- `ws://…/ws/orderstatus` — per-order status push
- `ws://…/ws/orderbook` — order book snapshots every ~1 s

## Run the test pack

```bash
make test                  # all smoke tests
make test groups=state     # state | risk | edge | orderbook | smoke
make rerun-failed          # re-run only previously failed tests
```

HTML reports are written to `target/extent/`.

## Design choices

### Mocking strategy

The mock is a stateful Spring Boot app, not a stub server (WireMock was considered and rejected). The tests need dynamic order IDs, per-order lifecycle state, async fills on a timer, and runtime failure injection — real logic, not canned responses. The mock is one class (~280 lines), backed by a `ConcurrentHashMap<String, Order>` and a `ScheduledExecutorService`. Test-only admin endpoints (`/api/admin/reset`, `fill-delay`, `partial-fills`, `reject-next`) let tests drive the mock into any state deterministically.

### Protocols: REST + WebSocket

REST for synchronous operations (place, cancel, query). WebSocket for asynchronous push — order status transitions (`ACCEPTED → PARTIALLY_FILLED → FILLED`) and periodic order book snapshots. FIX was considered and rejected: it adds library weight without improving test quality at this scope. Two protocols used well beats three used superficially.

### Test framework structure

- **TestNG** + `@DataProvider` for parameterised scenarios. **Groups** (`state`, `risk`, `edge`, `orderbook`, `smoke`) let each focus area run independently.
- **`BaseTest`** owns mock lifecycle, HTTP plumbing, and BDD-style helpers (`placeOrder`, `cancelOrder`, `setFillDelay`, `connectWebSocket`). Test classes stay focused on *what* they verify, not *how* they talk to the mock.
- **Two test classes**: `PlaceOrderTest` (order lifecycle — state, risk, edge) and `OrderBookTest` (streaming integrity).
- **Isolation**: every test method starts with `POST /api/admin/reset` — no state leaks between tests.
- **Financial precision**: `BigDecimal` end-to-end + Jackson's `USE_BIG_DECIMAL_FOR_FLOATS`. Never `double` or `float`.
- **Event-driven WS waits**: `LinkedBlockingQueue.poll(deadline)` in a deadline loop — no `Thread.sleep`, no tight polling.
- **Reporting**: every SLF4J call from `exchange.*` flows into the current `ExtentTest` as a step via a custom Logback appender, so each HTML report is a full trace of the scenario.
- **Failure tracking**: `FailureHistoryListener` persists failure counts to `.failure-history.json`; `make rerun-failed` re-runs only what failed — iterate on flaky tests without running the whole suite.

## The deliberate failure

`PlaceOrderTest.invalid_request_handled_correctly[cancel nonexistent expects 200 (known failure)]` expects HTTP 200 where the mock correctly returns 404. It exists to demonstrate the failure-history + rerun machinery end-to-end. Marked with `// INTENTIONAL FAILURE` in source and emits a WARN at runtime. All other 31 tests pass.
