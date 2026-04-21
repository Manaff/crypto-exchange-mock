package exchange.tests;

import com.fasterxml.jackson.databind.JsonNode;
import exchange.tests.client.OrderBookWsClient;
import static exchange.tests.TestConstants.*;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class OrderBookTest extends BaseTest {

    private OrderBookWsClient orderBookClient;

    // ── Lifecycle ────────────────────────────────────────────────────────

    @BeforeClass(alwaysRun = true)
    public void connectOrderBookClient() throws Exception {
        orderBookClient = new OrderBookWsClient();
        orderBookClient.connect(getServerPort());
        log.info("Order book WebSocket connected to /ws/orderbook");
    }

    @AfterClass(alwaysRun = true)
    public void disconnectOrderBookClient() {
        if (orderBookClient != null) {
            try {
                orderBookClient.disconnect();
            } catch (Exception e) {
                log.warn("Error closing order book WebSocket: " + e);
            }
            log.info("Order book WebSocket disconnected");
        }
    }

    @BeforeMethod(alwaysRun = true)
    public void clearOrderBookMessages() {
        if (orderBookClient != null) orderBookClient.clearMessages();
        log.info("Order book message buffer cleared");
    }

    // ── Connection ───────────────────────────────────────────────────────

    @Test(groups = {"smoke", "orderbook"})
    public void orderBook_connectsAndReceivesMessages() throws Exception {
        log.info("Waiting for 1 order book message");
        List<String> msgs = orderBookClient.waitForMessages(1, ORDER_BOOK_TIMEOUT_MS);

        log.info("Messages received: " + msgs.size());
        Assert.assertFalse(msgs.isEmpty(), "Should receive at least 1 order book message within 5 s");

        log.info("Validating message is well-formed JSON");
        JsonNode root = mapper.readTree(msgs.get(0));
        Assert.assertNotNull(root, "Message should parse as valid JSON");
    }

    // ── Schema ───────────────────────────────────────────────────────────

    @Test(groups = {"smoke", "orderbook"})
    public void orderBook_hasRequiredFields() throws Exception {
        log.info("Waiting for 1 order book message");
        List<String> msgs = orderBookClient.waitForMessages(1, ORDER_BOOK_TIMEOUT_MS);
        Assert.assertFalse(msgs.isEmpty(), "Should receive at least 1 message");

        JsonNode root = mapper.readTree(msgs.get(0));
        log.info("Asserting required fields: symbol, bids, asks, timestamp");
        Assert.assertNotNull(root.get("symbol"),    "Field 'symbol' must be present");
        Assert.assertNotNull(root.get("bids"),      "Field 'bids' must be present");
        Assert.assertNotNull(root.get("asks"),      "Field 'asks' must be present");
        Assert.assertNotNull(root.get("timestamp"), "Field 'timestamp' must be present");
    }

    @Test(groups = {"smoke", "orderbook"})
    public void orderBook_symbolIsBTCUSD() throws Exception {
        log.info("Waiting for 1 order book message");
        List<String> msgs = orderBookClient.waitForMessages(1, ORDER_BOOK_TIMEOUT_MS);
        Assert.assertFalse(msgs.isEmpty(), "Should receive at least 1 message");

        String symbol = mapper.readTree(msgs.get(0)).get("symbol").asText();
        log.info("symbol=" + symbol);
        Assert.assertEquals(symbol, ORDER_BOOK_SYMBOL, "Symbol should be BTC/USD");
    }

    @Test(groups = {"smoke", "orderbook"})
    public void orderBook_hasFiveBidLevels() throws Exception {
        log.info("Waiting for 1 order book message");
        List<String> msgs = orderBookClient.waitForMessages(1, ORDER_BOOK_TIMEOUT_MS);
        Assert.assertFalse(msgs.isEmpty(), "Should receive at least 1 message");

        int bidCount = mapper.readTree(msgs.get(0)).get("bids").size();
        log.info("Bid levels: " + bidCount);
        Assert.assertEquals(bidCount, ORDER_BOOK_LEVELS, "Bids array should have exactly 5 levels");
    }

    @Test(groups = {"smoke", "orderbook"})
    public void orderBook_hasFiveAskLevels() throws Exception {
        log.info("Waiting for 1 order book message");
        List<String> msgs = orderBookClient.waitForMessages(1, ORDER_BOOK_TIMEOUT_MS);
        Assert.assertFalse(msgs.isEmpty(), "Should receive at least 1 message");

        int askCount = mapper.readTree(msgs.get(0)).get("asks").size();
        log.info("Ask levels: " + askCount);
        Assert.assertEquals(askCount, ORDER_BOOK_LEVELS, "Asks array should have exactly 5 levels");
    }

    @Test(groups = {"smoke", "orderbook"})
    public void orderBook_eachLevelHasPriceAndQuantity() throws Exception {
        log.info("Waiting for 1 order book message");
        List<String> msgs = orderBookClient.waitForMessages(1, ORDER_BOOK_TIMEOUT_MS);
        Assert.assertFalse(msgs.isEmpty(), "Should receive at least 1 message");

        JsonNode root = mapper.readTree(msgs.get(0));
        log.info("Validating price > 0 and quantity > 0 on all levels");
        for (String side : new String[]{"bids", "asks"}) {
            for (JsonNode level : root.get(side)) {
                BigDecimal price = level.get("price").decimalValue();
                BigDecimal qty   = level.get("quantity").decimalValue();
                Assert.assertTrue(price.compareTo(BigDecimal.ZERO) > 0,
                        side + " price must be > 0, got: " + price);
                Assert.assertTrue(qty.compareTo(BigDecimal.ZERO) > 0,
                        side + " quantity must be > 0, got: " + qty);
            }
        }
    }

    // ── Integrity ────────────────────────────────────────────────────────

    @Test(groups = {"orderbook"})
    public void orderBook_isNeverCrossed() throws Exception {
        log.info("Waiting for " + ORDER_BOOK_MESSAGES + " order book messages to check spread integrity");
        List<String> msgs = orderBookClient.waitForMessages(ORDER_BOOK_MESSAGES, ORDER_BOOK_MESSAGES * ORDER_BOOK_TIMEOUT_MS);
        Assert.assertEquals(msgs.size(), ORDER_BOOK_MESSAGES, "Should receive " + ORDER_BOOK_MESSAGES + " messages");

        for (int i = 0; i < msgs.size(); i++) {
            JsonNode root = mapper.readTree(msgs.get(i));

            BigDecimal maxBid = BigDecimal.ZERO;
            for (JsonNode level : root.get("bids")) {
                BigDecimal price = level.get("price").decimalValue();
                if (price.compareTo(maxBid) > 0) maxBid = price;
            }

            BigDecimal minAsk = null;
            for (JsonNode level : root.get("asks")) {
                BigDecimal price = level.get("price").decimalValue();
                if (minAsk == null || price.compareTo(minAsk) < 0) minAsk = price;
            }

            log.info("Message " + (i + 1) + ": maxBid=" + maxBid + " minAsk=" + minAsk);
            Assert.assertTrue(maxBid.compareTo(minAsk) < 0,
                    "Crossed in message " + (i + 1) + ": maxBid=" + maxBid + " minAsk=" + minAsk);
        }
    }

    @Test(groups = {"orderbook"})
    public void orderBook_bidsAreSortedDescending() throws Exception {
        log.info("Waiting for 1 order book message");
        List<String> msgs = orderBookClient.waitForMessages(1, ORDER_BOOK_TIMEOUT_MS);
        Assert.assertFalse(msgs.isEmpty(), "Should receive at least 1 message");

        JsonNode root = mapper.readTree(msgs.get(0));
        List<BigDecimal> prices = new ArrayList<>();
        for (JsonNode level : root.get("bids")) {
            prices.add(level.get("price").decimalValue());
        }

        log.info("Bid prices: " + prices);
        for (int i = 1; i < prices.size(); i++) {
            Assert.assertTrue(prices.get(i).compareTo(prices.get(i - 1)) < 0,
                    "Bids should be descending, but found " + prices.get(i - 1)
                    + " before " + prices.get(i) + " at index " + i);
        }
    }

    @Test(groups = {"orderbook"})
    public void orderBook_asksAreSortedAscending() throws Exception {
        log.info("Waiting for 1 order book message");
        List<String> msgs = orderBookClient.waitForMessages(1, ORDER_BOOK_TIMEOUT_MS);
        Assert.assertFalse(msgs.isEmpty(), "Should receive at least 1 message");

        JsonNode root = mapper.readTree(msgs.get(0));
        List<BigDecimal> prices = new ArrayList<>();
        for (JsonNode level : root.get("asks")) {
            prices.add(level.get("price").decimalValue());
        }

        log.info("Ask prices: " + prices);
        for (int i = 1; i < prices.size(); i++) {
            Assert.assertTrue(prices.get(i).compareTo(prices.get(i - 1)) > 0,
                    "Asks should be ascending, but found " + prices.get(i - 1)
                    + " before " + prices.get(i) + " at index " + i);
        }
    }

    @Test(groups = {"orderbook"})
    public void orderBook_timestampsAreStrictlyIncreasing() throws Exception {
        log.info("Waiting for " + ORDER_BOOK_MESSAGES + " order book messages to verify timestamp monotonicity");
        List<String> msgs = orderBookClient.waitForMessages(ORDER_BOOK_MESSAGES, ORDER_BOOK_MESSAGES * ORDER_BOOK_TIMEOUT_MS);
        Assert.assertEquals(msgs.size(), ORDER_BOOK_MESSAGES, "Should receive " + ORDER_BOOK_MESSAGES + " messages");

        List<Instant> timestamps = new ArrayList<>();
        for (String raw : msgs) {
            timestamps.add(Instant.parse(mapper.readTree(raw).get("timestamp").asText()));
        }

        log.info("Timestamps: " + timestamps);
        for (int i = 1; i < timestamps.size(); i++) {
            Assert.assertTrue(timestamps.get(i).isAfter(timestamps.get(i - 1)),
                    "Timestamp[" + i + "] should be after Timestamp[" + (i - 1) + "]: "
                    + timestamps.get(i - 1) + " -> " + timestamps.get(i));
        }
    }

    @Test(groups = {"smoke", "orderbook"})
    public void orderBook_broadcastsAtExpectedRate() throws Exception {
        // Arrange
        log.info("Measuring order book broadcast rate");
        long start = System.currentTimeMillis();

        // Act — collect ORDER_BOOK_RATE_MESSAGES messages
        List<String> messages = orderBookClient.waitForMessages(
            ORDER_BOOK_RATE_MESSAGES, ORDER_BOOK_RATE_TIMEOUT_MS
        );
        long elapsed = System.currentTimeMillis() - start;

        // Assert
        Assert.assertEquals(messages.size(), ORDER_BOOK_RATE_MESSAGES,
            "Should receive " + ORDER_BOOK_RATE_MESSAGES + " messages within timeout");
        Assert.assertTrue(elapsed >= ORDER_BOOK_MIN_ELAPSED_MS,
            "Messages arrived too fast — expected >= " + ORDER_BOOK_MIN_ELAPSED_MS +
            "ms but got " + elapsed + "ms");
        Assert.assertTrue(elapsed <= ORDER_BOOK_MAX_ELAPSED_MS,
            "Messages arrived too slow — expected <= " + ORDER_BOOK_MAX_ELAPSED_MS +
            "ms but got " + elapsed + "ms");
        log.info("Received " + ORDER_BOOK_RATE_MESSAGES +
            " messages in " + elapsed + "ms — rate within expected bounds");
    }

    @Test(groups = {"orderbook"})
    public void orderBook_pricesArePositive() throws Exception {
        log.info("Waiting for 1 order book message");
        List<String> msgs = orderBookClient.waitForMessages(1, ORDER_BOOK_TIMEOUT_MS);
        Assert.assertFalse(msgs.isEmpty(), "Should receive at least 1 message");

        JsonNode root = mapper.readTree(msgs.get(0));
        log.info("Asserting all bid and ask prices are > 0");
        for (String side : new String[]{"bids", "asks"}) {
            for (JsonNode level : root.get(side)) {
                BigDecimal price = level.get("price").decimalValue();
                Assert.assertTrue(price.compareTo(BigDecimal.ZERO) > 0,
                        side + " price must be positive, got: " + price);
            }
        }
    }
}
