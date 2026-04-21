package exchange.mock;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public class Order {

    private final String orderId = UUID.randomUUID().toString();
    private final String symbol;
    private final String side;       // BUY or SELL
    private final BigDecimal price;
    private final BigDecimal quantity;
    private BigDecimal filledQuantity = BigDecimal.ZERO;
    private OrderStatus status = OrderStatus.NEW;
    private final Instant createdAt = Instant.now();

    public Order(String symbol, String side, BigDecimal price, BigDecimal quantity) {
        this.symbol   = symbol;
        this.side     = side.toUpperCase();
        this.price    = price;
        this.quantity = quantity;
    }

    // -- State transitions --

    public synchronized void accept()  { transition(OrderStatus.ACCEPTED); }
    public synchronized void reject()  { transition(OrderStatus.REJECTED); }
    public synchronized void cancel()  { transition(OrderStatus.CANCELLED); }

    public synchronized void fill(BigDecimal qty) {
        if (status.isTerminal()) throw new IllegalStateException("Order already " + status);
        filledQuantity = filledQuantity.add(qty);
        status = filledQuantity.compareTo(quantity) >= 0
                ? OrderStatus.FILLED
                : OrderStatus.PARTIALLY_FILLED;
    }

    private void transition(OrderStatus to) {
        if (status.isTerminal()) throw new IllegalStateException("Order already " + status);
        status = to;
    }

    // -- Getters --

    public String getOrderId()            { return orderId; }
    public String getSymbol()             { return symbol; }
    public String getSide()               { return side; }
    public BigDecimal getPrice()          { return price; }
    public BigDecimal getQuantity()       { return quantity; }
    public BigDecimal getFilledQuantity() { return filledQuantity; }
    public BigDecimal getRemainingQty()   { return quantity.subtract(filledQuantity); }
    public OrderStatus getStatus()        { return status; }
    public Instant getCreatedAt()         { return createdAt; }
}
