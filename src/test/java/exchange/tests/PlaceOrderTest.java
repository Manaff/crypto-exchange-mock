package exchange.tests;

import exchange.tests.client.OrderStatusWsClient;
import static exchange.tests.TestConstants.*;
import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;

public class PlaceOrderTest extends BaseTest {

    // ── State management ─────────────────────────────────────────────────

    @DataProvider
    public Object[][] orderScenarios() {
        return new Object[][] {
            { "BUY 1.5 BTC/USD filled",      "BTC/USD", "BUY",  "50000", "1.5", "FILLED"    },
            { "SELL 2.0 ETH/USD filled",      "ETH/USD", "SELL", "3000",  "2.0", "FILLED"    },
            { "BUY 0.5 BTC/USD cancelled",    "BTC/USD", "BUY",  "48000", "0.5", "CANCELLED" },
            { "SELL 1.0 ETH/USD rejected",    "ETH/USD", "SELL", "3100",  "1.0", "REJECTED"  },
        };
    }

    @Test(dataProvider = "orderScenarios", groups = { "smoke", "state" })
    public void order_reaches_expected_status(String scenario, String symbol, String side,
                                              String price, String quantity, String expectedStatus)
                                              throws Exception {
        // Arrange
        setFillDelay("CANCELLED".equals(expectedStatus) ? SLOW_FILL_DELAY_MS : FAST_FILL_DELAY_MS);
        if ("REJECTED".equals(expectedStatus)) rejectNextOrder();
        log.info("Connect WebSocket to /ws/orderstatus");
        OrderStatusWsClient ws = connectWebSocket();

        // Act
        OrderResponse order = placeOrder(symbol, side, price, quantity);
        if ("CANCELLED".equals(expectedStatus)) cancelOrder(order.orderId());

        log.info("Waiting for status " + expectedStatus + " via WebSocket");
        ws.waitForStatus(order.orderId(), expectedStatus, WS_STATUS_TIMEOUT_MS);
        List<Map<String, Object>> updates = ws.messagesForOrder(order.orderId());

        // Assert
        log.info("WebSocket transitions:");
        updates.forEach(msg -> log.info("  -> status=" + msg.get("status")));

        Assert.assertFalse(updates.isEmpty(), "Should receive at least one WebSocket update");
        Assert.assertEquals(updates.get(updates.size() - 1).get("status"), expectedStatus,
                "Final order status should be " + expectedStatus);
    }

    // ── Risk-based ───────────────────────────────────────────────────────

    @DataProvider
    public Object[][] riskScenarios() {
        return new Object[][] {
            { "duplicate orders get distinct IDs",   2, false, 1 },
            { "concurrent orders no corruption",     5, false, 1 },
            { "cancel race produces valid state",    1, true,  1 },
            { "partial fills sum to full quantity",   1, false, 3 },
        };
    }

    @Test(dataProvider = "riskScenarios", groups = { "smoke", "risk" })
    public void order_integrity_under_stress(String scenario, int orderCount,
                                             boolean cancelAfter, int partialSteps)
                                             throws Exception {
        // Arrange
        setFillDelay(cancelAfter ? CANCEL_FILL_DELAY_MS : CONCURRENT_FILL_DELAY_MS);
        if (partialSteps > 1) setPartialFills(partialSteps);
        OrderStatusWsClient ws = (partialSteps > 1) ? connectWebSocket() : null;

        // Act
        log.info("Submitting " + orderCount + " order(s) concurrently");
        ExecutorService executor = Executors.newFixedThreadPool(orderCount);
        List<Future<OrderResponse>> futures = new ArrayList<>();
        for (int i = 0; i < orderCount; i++) {
            futures.add(executor.submit(() -> placeOrder(SYMBOL_BTC_USD, DEFAULT_SIDE, DEFAULT_PRICE, DEFAULT_QUANTITY)));
        }

        Set<String> ids = new LinkedHashSet<>();
        for (Future<OrderResponse> f : futures) {
            ids.add(f.get(10, TimeUnit.SECONDS).orderId());
        }
        executor.shutdown();

        if (cancelAfter) {
            log.info("Cancelling order while fill is in-flight");
            cancelOrder(ids.iterator().next());
        }

        if (ws != null) {
            log.info("Waiting for partial fills to complete via WebSocket");
            ws.waitForStatus(ids.iterator().next(), "FILLED", partialSteps * PARTIAL_FILL_STEP_MS + PARTIAL_FILL_TIMEOUT_BUFFER_MS);
        }

        // Assert
        log.info("Scenario [" + scenario + "]: " + ids.size() + " orders created");
        Assert.assertEquals(ids.size(), orderCount, "All orders should have distinct IDs");

        for (String id : ids) {
            OrderResponse order = getOrder(id);
            boolean validState = order.status().equals("ACCEPTED") || order.status().equals("FILLED")
                              || order.status().equals("CANCELLED") || order.status().equals("PARTIALLY_FILLED");
            Assert.assertTrue(validState, "Order " + id + " should be in a valid state, got: " + order.status());
            log.info("  orderId=" + id.substring(0, 8) + "... status=" + order.status());

            if (partialSteps > 1 && !cancelAfter) {
                log.info("  filledQty=" + order.filledQuantity() + " remainingQty=" + order.remainingQty());
                Assert.assertEquals(order.status(), "FILLED", "Partial fills should complete to FILLED");
                Assert.assertEquals(order.filledQuantity().compareTo(BigDecimal.ONE), 0,
                        "Filled quantity should equal original quantity, got: " + order.filledQuantity());
                Assert.assertEquals(order.remainingQty().compareTo(BigDecimal.ZERO), 0,
                        "Remaining quantity should be zero, got: " + order.remainingQty());
            }
        }
    }

    // ── Edge cases ───────────────────────────────────────────────────────

    @DataProvider
    public Object[][] edgeCaseScenarios() {
        return new Object[][] {
            { "zero quantity",        "POST",   "/api/orders",           orderBody("BTC/USD", "BUY", "50000", "0"),   400 },
            { "negative price",       "POST",   "/api/orders",           orderBody("BTC/USD", "BUY", "-1", "1"),      400 },
            { "negative quantity",    "POST",   "/api/orders",           orderBody("BTC/USD", "BUY", "50000", "-5"),  400 },
            { "get nonexistent",      "GET",    "/api/orders/fake-id",   null,                                        404 },
            { "cancel nonexistent",   "DELETE", "/api/orders/fake-id",   null,                                        404 },
            // INTENTIONAL FAILURE: expects 200 but will get 404 — used to showcase failure history & rerun mechanism
            { "cancel nonexistent expects 200 (known failure)", "DELETE", "/api/orders/fake-id", null,                  200 },
            // Missing field validation
            { "missing symbol",   "POST", "/api/orders", "{\"side\":\"BUY\",\"price\":\"50000\",\"quantity\":\"1.0\"}",           400 },
            { "missing side",     "POST", "/api/orders", "{\"symbol\":\"BTC/USD\",\"price\":\"50000\",\"quantity\":\"1.0\"}",     400 },
            { "missing price",    "POST", "/api/orders", "{\"symbol\":\"BTC/USD\",\"side\":\"BUY\",\"quantity\":\"1.0\"}",        400 },
            { "missing quantity", "POST", "/api/orders", "{\"symbol\":\"BTC/USD\",\"side\":\"BUY\",\"price\":\"50000\"}",         400 },
        };
    }

    @Test(dataProvider = "edgeCaseScenarios", groups = { "smoke", "edge" })
    public void invalid_request_handled_correctly(String scenario, String method, String path,
                                                  String body, int expectedCode) throws Exception {
        // Arrange
        if (scenario.contains("known failure")) {
            log.warn(">>> INTENTIONAL FAILURE: this scenario is designed to fail to showcase failure history & rerun mechanism <<<");
        }

        // Act
        log.info("Send " + method + " " + path);
        int statusCode = sendAndGetStatus(method, path, body);

        // Assert
        log.info("Response: " + statusCode + " (expected " + expectedCode + ")");
        Assert.assertEquals(statusCode, expectedCode, scenario + " should return " + expectedCode);
    }

    private String orderBody(String symbol, String side, String price, String quantity) {
        return String.format("{\"symbol\":\"%s\",\"side\":\"%s\",\"price\":\"%s\",\"quantity\":\"%s\"}",
                             symbol, side, price, quantity);
    }

    // ── Idempotency ──────────────────────────────────────────────────────

    @Test(groups = { "smoke", "risk" })
    public void duplicate_submissions_get_distinct_order_ids() throws Exception {
        // Arrange
        setFillDelay(FAST_FILL_DELAY_MS);
        log.info("Submitting same order parameters twice concurrently");

        // Act — fire two identical orders simultaneously
        ExecutorService executor = Executors.newFixedThreadPool(IDEMPOTENCY_ORDER_COUNT);
        List<Future<OrderResponse>> futures = new ArrayList<>();
        for (int i = 0; i < IDEMPOTENCY_ORDER_COUNT; i++) {
            futures.add(executor.submit(
                () -> placeOrder(SYMBOL_BTC_USD, DEFAULT_SIDE, DEFAULT_PRICE, DEFAULT_QUANTITY)
            ));
        }
        List<String> ids = new ArrayList<>();
        for (Future<OrderResponse> f : futures) {
            OrderResponse r = f.get(10, TimeUnit.SECONDS);
            Assert.assertEquals(r.status(), "ACCEPTED",
                "Each submission should be accepted independently");
            ids.add(r.orderId());
            log.info("  -> orderId=" + r.orderId());
        }
        executor.shutdown();

        // Assert — both accepted, IDs must be distinct
        Assert.assertEquals(ids.size(), IDEMPOTENCY_ORDER_COUNT,
            "Both submissions should complete");
        Assert.assertEquals(new HashSet<>(ids).size(), IDEMPOTENCY_ORDER_COUNT,
            "Each submission must get a unique orderId — got duplicates: " + ids);
    }

    // ── Cancel after fill ────────────────────────────────────────────────

    @Test(groups = { "smoke", "state" })
    public void cancel_filled_order_returns_conflict() throws Exception {
        // Arrange
        setFillDelay(FAST_FILL_DELAY_MS);
        OrderStatusWsClient ws = connectWebSocket();
        log.info("Placing order and waiting for FILLED status");

        // Act — place order, wait until FILLED, then try to cancel
        OrderResponse order = placeOrder(SYMBOL_BTC_USD, DEFAULT_SIDE, DEFAULT_PRICE, DEFAULT_QUANTITY);
        boolean filled = ws.waitForStatus(order.orderId(), "FILLED", WS_STATUS_TIMEOUT_MS);
        Assert.assertTrue(filled, "Order should reach FILLED before cancel attempt");

        log.info("Attempting to cancel already-FILLED order: " + order.orderId());
        int statusCode = sendAndGetStatus("DELETE", "/api/orders/" + order.orderId(), null);

        // Assert — 409 Conflict, cannot cancel a terminal order
        Assert.assertEquals(statusCode, 409,
            "Cancelling a FILLED order should return 409 CONFLICT, got: " + statusCode);
        log.info("Correctly rejected cancel on FILLED order with 409");
    }

    // ── Cancel in various states ─────────────────────────────────────────

    @DataProvider
    public Object[][] cancelTerminalStateScenarios() {
        return new Object[][] {
            { "cancel FILLED order returns 409",           "FILLED",           false },
            { "cancel CANCELLED order returns 409",        "CANCELLED",        false },
            { "cancel REJECTED order returns 409",         "REJECTED",         false },
            { "cancel PARTIALLY_FILLED order succeeds",    "PARTIALLY_FILLED", true  },
        };
    }

    @Test(dataProvider = "cancelTerminalStateScenarios", groups = { "smoke", "state" })
    public void cancel_in_various_states_returns_correct_response(
            String scenario, String targetStatus, boolean expectSuccess)
            throws Exception {

        // Arrange
        log.info("Scenario: " + scenario);
        OrderStatusWsClient ws = connectWebSocket();

        if ("REJECTED".equals(targetStatus)) {
            rejectNextOrder();
            setFillDelay(TERMINAL_FILL_DELAY_MS);
        } else if ("CANCELLED".equals(targetStatus)) {
            setFillDelay(SLOW_FILL_DELAY_MS);
        } else if ("PARTIALLY_FILLED".equals(targetStatus)) {
            setPartialFills(3);
            setFillDelay(TERMINAL_FILL_DELAY_MS);
        } else {
            setFillDelay(TERMINAL_FILL_DELAY_MS);
        }

        // Act — place order and drive it to target state
        OrderResponse order = placeOrder(
            SYMBOL_BTC_USD, DEFAULT_SIDE, DEFAULT_PRICE, DEFAULT_QUANTITY
        );

        if ("CANCELLED".equals(targetStatus)) {
            ws.waitForStatus(order.orderId(), "ACCEPTED", TERMINAL_WS_TIMEOUT_MS);
            cancelOrder(order.orderId());
            ws.waitForStatus(order.orderId(), "CANCELLED", TERMINAL_WS_TIMEOUT_MS);
        } else if ("PARTIALLY_FILLED".equals(targetStatus)) {
            ws.waitForStatus(order.orderId(), "PARTIALLY_FILLED", TERMINAL_WS_TIMEOUT_MS);
        } else {
            ws.waitForStatus(order.orderId(), targetStatus, TERMINAL_WS_TIMEOUT_MS);
        }

        OrderResponse current = getOrder(order.orderId());
        log.info("Order is in state: " + current.status() +
                       " — attempting cancel");

        // Attempt cancel
        int statusCode = sendAndGetStatus(
            "DELETE", "/api/orders/" + order.orderId(), null
        );
        log.info("Cancel response: " + statusCode +
                       " (expectSuccess=" + expectSuccess + ")");

        // Assert
        if (expectSuccess) {
            Assert.assertEquals(statusCode, 200,
                scenario + ": cancel of " + targetStatus +
                " order should succeed with 200, got: " + statusCode);
            OrderResponse cancelled = getOrder(order.orderId());
            Assert.assertEquals(cancelled.status(), "CANCELLED",
                scenario + ": order should be CANCELLED after successful cancel");
        } else {
            Assert.assertEquals(statusCode, 409,
                scenario + ": cancel of terminal " + targetStatus +
                " order should return 409 CONFLICT, got: " + statusCode);
        }
    }

    // ── Transition sequence ──────────────────────────────────────────────

    @Test(groups = { "smoke", "state" })
    public void filled_order_transitions_in_correct_sequence() throws Exception {
        // Arrange
        setFillDelay(FAST_FILL_DELAY_MS);
        OrderStatusWsClient ws = connectWebSocket();
        log.info("Verifying order transition sequence via WebSocket");

        // Act
        OrderResponse order = placeOrder(SYMBOL_BTC_USD, DEFAULT_SIDE, DEFAULT_PRICE, DEFAULT_QUANTITY);
        ws.waitForStatus(order.orderId(), "FILLED", WS_STATUS_TIMEOUT_MS);
        List<Map<String, Object>> updates = ws.messagesForOrder(order.orderId());

        // Assert — extract status sequence
        List<String> sequence = updates.stream()
            .map(m -> (String) m.get("status"))
            .toList();
        log.info("Observed transition sequence: " + sequence);

        Assert.assertFalse(sequence.isEmpty(),
            "Should receive WebSocket status updates");
        Assert.assertTrue(sequence.contains("ACCEPTED"),
            "Sequence must include ACCEPTED, got: " + sequence);
        Assert.assertTrue(sequence.contains("FILLED"),
            "Sequence must include FILLED, got: " + sequence);

        // ACCEPTED must come before FILLED
        int acceptedIdx = sequence.indexOf("ACCEPTED");
        int filledIdx   = sequence.lastIndexOf("FILLED");
        Assert.assertTrue(acceptedIdx < filledIdx,
            "ACCEPTED must appear before FILLED in sequence: " + sequence);

        // FILLED must be the last status
        Assert.assertEquals(sequence.get(sequence.size() - 1), "FILLED",
            "FILLED must be the terminal status, got: " + sequence);
    }
}
