package exchange.tests;

public final class TestConstants {

    private TestConstants() {}

    // ── Symbols ──────────────────────────────────────────────────────────
    public static final String SYMBOL_BTC_USD = "BTC/USD";
    public static final String SYMBOL_ETH_USD = "ETH/USD";

    // ── Default order values ─────────────────────────────────────────────
    public static final String DEFAULT_PRICE    = "50000";
    public static final String DEFAULT_QUANTITY = "1.0";
    public static final String DEFAULT_SIDE     = "BUY";

    // ── Fill delays ──────────────────────────────────────────────────────
    public static final long FAST_FILL_DELAY_MS       = 500;
    public static final long SLOW_FILL_DELAY_MS       = 10_000;
    public static final long CANCEL_FILL_DELAY_MS     = 3_000;
    public static final long CONCURRENT_FILL_DELAY_MS = 300;

    // ── Timeouts ─────────────────────────────────────────────────────────
    public static final long WS_STATUS_TIMEOUT_MS           = 10_000;
    public static final long PARTIAL_FILL_STEP_MS           = 500;
    public static final long PARTIAL_FILL_TIMEOUT_BUFFER_MS = 2_000;
    public static final long HTTP_CONNECT_TIMEOUT_S         = 5;
    public static final long ORDER_BOOK_TIMEOUT_MS          = 5_000;

    // ── Order book ───────────────────────────────────────────────────────
    public static final String ORDER_BOOK_SYMBOL   = "BTC/USD";
    public static final int    ORDER_BOOK_LEVELS   = 5;
    public static final int    ORDER_BOOK_MESSAGES = 5;

    // ── Terminal state cancel ────────────────────────────────────────────
    public static final long TERMINAL_FILL_DELAY_MS = 500;
    public static final long TERMINAL_WS_TIMEOUT_MS = 5_000;

    // ── Idempotency ──────────────────────────────────────────────────────
    public static final int IDEMPOTENCY_ORDER_COUNT = 2;

    // ── Order book rate ──────────────────────────────────────────────────
    public static final int  ORDER_BOOK_RATE_MESSAGES   = 3;
    public static final long ORDER_BOOK_RATE_TIMEOUT_MS = 10_000;
    public static final long ORDER_BOOK_MIN_ELAPSED_MS  = 1_500;
    public static final long ORDER_BOOK_MAX_ELAPSED_MS  = 5_000;
}
