package exchange.tests;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import exchange.mock.ExchangeMock;
import exchange.reporting.ExtentTestNGListener;
import exchange.tests.client.OrderStatusWsClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.testng.ITest;
import org.testng.ITestResult;
import org.testng.annotations.*;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

@Listeners(ExtentTestNGListener.class)
public abstract class BaseTest implements ITest {

    protected final Logger log = LoggerFactory.getLogger(getClass());

    private static final ThreadLocal<String> TEST_NAME = new ThreadLocal<>();
    private static ConfigurableApplicationContext appContext;
    private static int port;
    private static HttpClient http;

    protected final ObjectMapper mapper = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private OrderStatusWsClient wsClient;

    // ── Order response ───────────────────────────────────────────────────

    public record OrderResponse(String orderId, String symbol, String side,
                                BigDecimal price, BigDecimal quantity, BigDecimal filledQuantity,
                                BigDecimal remainingQty, String status, String createdAt) {

        public static OrderResponse from(Map<String, Object> map) {
            return new OrderResponse(
                    (String) map.get("orderId"),
                    (String) map.get("symbol"),
                    (String) map.get("side"),
                    toBigDecimal(map.get("price")),
                    toBigDecimal(map.get("quantity")),
                    toBigDecimal(map.get("filledQuantity")),
                    toBigDecimal(map.get("remainingQty")),
                    (String) map.get("status"),
                    map.get("createdAt").toString()
            );
        }

        private static BigDecimal toBigDecimal(Object value) {
            if (value instanceof BigDecimal bd) return bd;
            if (value instanceof Number n) return new BigDecimal(n.toString());
            return new BigDecimal(value.toString());
        }
    }

    // ── Lifecycle ────────────────────────────────────────────────────────

    @BeforeSuite(alwaysRun = true)
    public void startMock() {
        log.info("Starting mock exchange...");
        appContext = SpringApplication.run(ExchangeMock.class, "--server.port=0", "--spring.main.banner-mode=off");
        port = appContext.getEnvironment().getProperty("local.server.port", Integer.class);
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        log.info("Mock exchange running on port " + port);
    }

    @AfterSuite(alwaysRun = true)
    public void stopMock() {
        if (appContext != null) {
            appContext.close();
            log.info("Mock exchange stopped.");
        }
    }

    @BeforeMethod(alwaysRun = true)
    public void beforeEach(Object[] params) {
        if (params != null && params.length > 0) setTestName(String.valueOf(params[0]));
        try {
            send("POST", "/api/admin/reset", "{}");
        } catch (Exception e) {
            log.error("Admin reset failed before test — aborting", e);
            throw new RuntimeException("Admin reset failed before test", e);
        }
    }

    @AfterMethod(alwaysRun = true)
    public void afterEach(ITestResult result) {
        disconnectWebSocket();
        ExtentTestNGListener.clearCurrentTest();
        TEST_NAME.remove();
    }

    // ── ITest ────────────────────────────────────────────────────────────

    @Override
    public String getTestName() {
        String n = TEST_NAME.get();
        return n != null ? n : "Unnamed";
    }

    protected void setTestName(String name) { TEST_NAME.set(name); }

    protected static int getServerPort() { return port; }

    // ── Mock configuration ───────────────────────────────────────────────

    protected void setFillDelay(long ms) throws Exception {
        send("POST", "/api/admin/fill-delay", "{\"delayMs\":" + ms + "}");
        log.info("Fill delay set to " + ms + "ms");
    }

    protected void setPartialFills(int steps) throws Exception {
        send("POST", "/api/admin/partial-fills", "{\"steps\":" + steps + "}");
        log.info("Partial fill steps set to " + steps);
    }

    protected void rejectNextOrder() throws Exception {
        send("POST", "/api/admin/reject-next", "{}");
        log.info("Next order will be rejected");
    }

    protected OrderStatusWsClient connectWebSocket() throws Exception {
        wsClient = new OrderStatusWsClient();
        wsClient.connect(port);
        log.info("WebSocket connected to /ws/orderstatus");
        return wsClient;
    }

    // ── Exchange operations ──────────────────────────────────────────────

    protected OrderResponse placeOrder(String symbol, String side, String price, String quantity) throws Exception {
        log.info("Placing " + side + " order: " + quantity + " " + symbol + " at $" + price);
        String body = String.format(
                "{\"symbol\":\"%s\",\"side\":\"%s\",\"price\":\"%s\",\"quantity\":\"%s\"}",
                symbol, side, price, quantity);
        OrderResponse order = parseOrder(send("POST", "/api/orders", body));
        log.info("  -> orderId=" + order.orderId() + " status=" + order.status());
        return order;
    }

    protected OrderResponse cancelOrder(String orderId) throws Exception {
        log.info("Cancelling order " + orderId);
        OrderResponse order = parseOrder(send("DELETE", "/api/orders/" + orderId, null));
        log.info("  -> status=" + order.status());
        return order;
    }

    protected OrderResponse getOrder(String orderId) throws Exception {
        return parseOrder(send("GET", "/api/orders/" + orderId, null));
    }

    protected int sendAndGetStatus(String method, String path, String body) throws Exception {
        return send(method, path, body).statusCode();
    }

    // ── HTTP plumbing ────────────────────────────────────────────────────

    private HttpResponse<String> send(String method, String path, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json");

        builder = switch (method) {
            case "POST"   -> builder.POST(HttpRequest.BodyPublishers.ofString(body != null ? body : "{}"));
            case "DELETE" -> builder.DELETE();
            default       -> builder.GET();
        };

        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private OrderResponse parseOrder(HttpResponse<String> response) throws Exception {
        Map<String, Object> map = mapper.readValue(response.body(), new TypeReference<>() {});
        return OrderResponse.from(map);
    }

    private void disconnectWebSocket() {
        if (wsClient != null) {
            try {
                wsClient.disconnect();
            } catch (Exception e) {
                log.warn("Error closing order status WebSocket: " + e);
            }
            wsClient = null;
        }
    }
}
