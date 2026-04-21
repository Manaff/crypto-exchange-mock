package exchange.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

@SpringBootApplication
@RestController
@RequestMapping("/api")
public class ExchangeMock {

    private static final Logger log = LoggerFactory.getLogger(ExchangeMock.class);

    // ── Fill defaults ────────────────────────────────────────────────────
    private static final long DEFAULT_FILL_DELAY_MS      = 5000;
    private static final int  DEFAULT_PARTIAL_FILL_STEPS = 1;

    // ── Order book constants ─────────────────────────────────────────────
    private static final int        BID_PRICE_MIN     = 59_000;
    private static final int        BID_PRICE_MAX     = 59_900;
    private static final int        ASK_PRICE_MIN     = 60_100;
    private static final int        ASK_PRICE_MAX     = 61_000;
    private static final int        ORDER_BOOK_LEVELS = 5;
    private static final String     ORDER_BOOK_SYMBOL = "BTC/USD";
    private static final BigDecimal QTY_MIN           = new BigDecimal("0.1");
    private static final BigDecimal QTY_RANGE         = new BigDecimal("4.9"); // [0.1 .. 5.0]

    private final ConcurrentHashMap<String, Order> orders = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<WebSocketSession>  wsSessions        = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArraySet<WebSocketSession>   orderBookSessions = new CopyOnWriteArraySet<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<Instant> lastOrderBookTs = new AtomicReference<>(Instant.EPOCH);

    // -- Configurable behavior --
    private volatile long fillDelayMs    = DEFAULT_FILL_DELAY_MS;
    private volatile boolean rejectNext  = false;
    private volatile int partialFillSteps = DEFAULT_PARTIAL_FILL_STEPS;

    // ── Order endpoints ──────────────────────────────────────────────────

    @PostMapping("/orders")
    public ResponseEntity<Map<String, Object>> placeOrder(@RequestBody Map<String, String> body) {
        String symbol    = body.get("symbol");
        String side      = body.get("side");
        String priceStr  = body.get("price");
        String qtyStr    = body.get("quantity");

        if (symbol   == null || symbol.isBlank())   return ResponseEntity.badRequest().body(Map.of("error", "symbol is required"));
        if (side     == null || side.isBlank())     return ResponseEntity.badRequest().body(Map.of("error", "side is required"));
        if (priceStr == null || priceStr.isBlank()) return ResponseEntity.badRequest().body(Map.of("error", "price is required"));
        if (qtyStr   == null || qtyStr.isBlank())   return ResponseEntity.badRequest().body(Map.of("error", "quantity is required"));

        BigDecimal price = new BigDecimal(priceStr);
        BigDecimal qty   = new BigDecimal(qtyStr);

        if (price.compareTo(BigDecimal.ZERO) <= 0)
            return ResponseEntity.badRequest().body(Map.of("error", "price must be positive"));
        if (qty.compareTo(BigDecimal.ZERO) <= 0)
            return ResponseEntity.badRequest().body(Map.of("error", "quantity must be positive"));

        Order order = new Order(symbol, side, price, qty);
        orders.put(order.getOrderId(), order);

        // Failure injection: reject this one
        if (rejectNext) {
            rejectNext = false;
            order.reject();
            broadcastStatus(order);
            return ResponseEntity.status(HttpStatus.CREATED).body(toMap(order));
        }

        // Accept immediately, schedule async fill(s)
        order.accept();
        broadcastStatus(order);
        scheduleAsyncFill(order);

        return ResponseEntity.status(HttpStatus.CREATED).body(toMap(order));
    }

    @GetMapping("/orders/{id}")
    public ResponseEntity<Map<String, Object>> getOrder(@PathVariable("id") String id) {
        Order order = orders.get(id);
        if (order == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(toMap(order));
    }

    @DeleteMapping("/orders/{id}")
    public ResponseEntity<Map<String, Object>> cancelOrder(@PathVariable("id") String id) {
        Order order = orders.get(id);
        if (order == null) return ResponseEntity.notFound().build();
        try {
            order.cancel();
            broadcastStatus(order);
            return ResponseEntity.ok(toMap(order));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
        }
    }

    // ── Admin endpoints ──────────────────────────────────────────────────

    @PostMapping("/admin/reset")
    public ResponseEntity<Map<String, String>> reset() {
        orders.clear();
        rejectNext = false;
        fillDelayMs = DEFAULT_FILL_DELAY_MS;
        partialFillSteps = DEFAULT_PARTIAL_FILL_STEPS;
        return ResponseEntity.ok(Map.of("status", "reset"));
    }

    @PostMapping("/admin/reject-next")
    public ResponseEntity<Map<String, String>> rejectNext() {
        rejectNext = true;
        return ResponseEntity.ok(Map.of("status", "next order will be rejected"));
    }

    @PostMapping("/admin/fill-delay")
    public ResponseEntity<Map<String, String>> setFillDelay(@RequestBody Map<String, Long> body) {
        fillDelayMs = body.get("delayMs");
        return ResponseEntity.ok(Map.of("status", "fill delay set to " + fillDelayMs + "ms"));
    }

    @PostMapping("/admin/partial-fills")
    public ResponseEntity<Map<String, String>> setPartialFills(@RequestBody Map<String, Integer> body) {
        partialFillSteps = Math.max(1, body.get("steps"));
        return ResponseEntity.ok(Map.of("status", "partial fills set to " + partialFillSteps));
    }

    // ── WebSocket ────────────────────────────────────────────────────────

    @Configuration
    @EnableWebSocket
    class WsConfig implements WebSocketConfigurer {
        @Override
        public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
            registry.addHandler(new TextWebSocketHandler() {
                @Override
                public void afterConnectionEstablished(WebSocketSession session) {
                    wsSessions.add(session);
                }
                @Override
                public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
                    wsSessions.remove(session);
                }
            }, "/ws/orderstatus").setAllowedOrigins("*");

            registry.addHandler(new TextWebSocketHandler() {
                @Override
                public void afterConnectionEstablished(WebSocketSession session) {
                    orderBookSessions.add(session);
                }
                @Override
                public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
                    orderBookSessions.remove(session);
                }
            }, "/ws/orderbook").setAllowedOrigins("*");
        }
    }

    private void broadcastStatus(Order order) {
        try {
            String json = mapper.writeValueAsString(toMap(order));
            TextMessage msg = new TextMessage(json);
            for (WebSocketSession s : wsSessions) {
                if (s.isOpen()) s.sendMessage(msg);
            }
        } catch (Exception e) {
            log.warn("Failed to broadcast status for order " + order.getOrderId() + ": " + e);
        }
    }

    // ── Order book broadcasting ──────────────────────────────────────────

    @PostConstruct
    private void startOrderBookBroadcaster() {
        scheduler.scheduleAtFixedRate(this::broadcastOrderBook, 1, 1, TimeUnit.SECONDS);
    }

    private void broadcastOrderBook() {
        if (orderBookSessions.isEmpty()) return;
        try {
            String json = generateOrderBookJson();
            TextMessage msg = new TextMessage(json);
            for (WebSocketSession s : orderBookSessions) {
                if (s.isOpen()) s.sendMessage(msg);
            }
        } catch (Exception e) {
            log.warn("Failed to broadcast order book snapshot: " + e);
        }
    }

    private String generateOrderBookJson() throws Exception {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        List<Map<String, Object>> bids = generateLevels(rnd, BID_PRICE_MIN, BID_PRICE_MAX, Comparator.reverseOrder());
        List<Map<String, Object>> asks = generateLevels(rnd, ASK_PRICE_MIN, ASK_PRICE_MAX, Comparator.naturalOrder());

        Map<String, Object> book = new LinkedHashMap<>();
        book.put("symbol",    ORDER_BOOK_SYMBOL);
        book.put("bids",      bids);
        book.put("asks",      asks);
        book.put("timestamp", nextOrderBookTimestamp().toString());
        return mapper.writeValueAsString(book);
    }

    private List<Map<String, Object>> generateLevels(
            ThreadLocalRandom rnd, int priceMin, int priceMax,
            Comparator<Integer> sortOrder) {
        Set<Integer> seen = new HashSet<>();
        while (seen.size() < ORDER_BOOK_LEVELS) {
            seen.add(rnd.nextInt(priceMin, priceMax + 1));
        }
        List<Integer> prices = new ArrayList<>(seen);
        prices.sort(sortOrder);

        List<Map<String, Object>> levels = new ArrayList<>(ORDER_BOOK_LEVELS);
        for (int price : prices) {
            BigDecimal qty = QTY_MIN
                    .add(QTY_RANGE.multiply(BigDecimal.valueOf(rnd.nextDouble())))
                    .setScale(1, RoundingMode.HALF_UP);
            Map<String, Object> level = new LinkedHashMap<>();
            level.put("price",    BigDecimal.valueOf(price));
            level.put("quantity", qty);
            levels.add(level);
        }
        return levels;
    }

    private Instant nextOrderBookTimestamp() {
        Instant now = Instant.now();
        return lastOrderBookTs.updateAndGet(prev -> now.isAfter(prev) ? now : prev.plusMillis(1));
    }

    // ── Internals ────────────────────────────────────────────────────────

    private void scheduleAsyncFill(Order order) {
        BigDecimal totalQty = order.getQuantity();
        int steps = partialFillSteps;
        BigDecimal stepSize = totalQty.divide(BigDecimal.valueOf(steps), 8, RoundingMode.HALF_UP);

        for (int i = 0; i < steps; i++) {
            final boolean lastStep = (i == steps - 1);
            long delay = fillDelayMs * (i + 1);
            scheduler.schedule(() -> {
                if (!order.getStatus().isTerminal()) {
                    BigDecimal qty = lastStep ? order.getRemainingQty() : stepSize;
                    order.fill(qty);
                    broadcastStatus(order);
                }
            }, delay, TimeUnit.MILLISECONDS);
        }
    }

    private Map<String, Object> toMap(Order o) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("orderId",        o.getOrderId());
        map.put("symbol",         o.getSymbol());
        map.put("side",           o.getSide());
        map.put("price",          o.getPrice());
        map.put("quantity",       o.getQuantity());
        map.put("filledQuantity", o.getFilledQuantity());
        map.put("remainingQty",   o.getRemainingQty());
        map.put("status",         o.getStatus().name());
        map.put("createdAt",      o.getCreatedAt().toString());
        return map;
    }

    // ── Main ─────────────────────────────────────────────────────────────

    public static void main(String[] args) {
        SpringApplication.run(ExchangeMock.class, args);
    }
}
