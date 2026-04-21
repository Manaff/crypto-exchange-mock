package exchange.tests.client;

import jakarta.websocket.*;
import org.glassfish.tyrus.client.ClientManager;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

@ClientEndpoint
public class OrderBookWsClient {

    private final CopyOnWriteArrayList<String> messages = new CopyOnWriteArrayList<>();
    private final LinkedBlockingQueue<String>  incoming = new LinkedBlockingQueue<>();
    private Session session;

    public void connect(int port) throws Exception {
        session = ClientManager.createClient()
                .connectToServer(this, new URI("ws://localhost:" + port + "/ws/orderbook"));
    }

    public void disconnect() throws Exception {
        if (session != null && session.isOpen()) session.close();
    }

    @OnMessage
    public void onMessage(String raw) {
        messages.add(raw);
        incoming.offer(raw);
    }

    /**
     * Blocks until {@code count} messages have been received or {@code timeoutMs} elapses.
     * Uses {@link LinkedBlockingQueue#poll} — no Thread.sleep.
     * Returns a snapshot copy of up to {@code count} received messages.
     */
    public List<String> waitForMessages(int count, long timeoutMs) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (messages.size() < count) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) break;
            incoming.poll(remaining, TimeUnit.NANOSECONDS);
        }
        List<String> snapshot = new ArrayList<>(messages);
        return new ArrayList<>(snapshot.subList(0, Math.min(count, snapshot.size())));
    }

    /** Clears accumulated messages and drains the blocking queue. */
    public void clearMessages() {
        messages.clear();
        incoming.clear();
    }
}
