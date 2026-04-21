package exchange.tests.client;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.websocket.*;
import org.glassfish.tyrus.client.ClientManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

@ClientEndpoint
public class OrderStatusWsClient {

    private static final Logger log = LoggerFactory.getLogger(OrderStatusWsClient.class);

    private final ObjectMapper mapper = new ObjectMapper();
    private final List<Map<String, Object>> messages = new CopyOnWriteArrayList<>();
    private final BlockingQueue<Map<String, Object>> incoming = new LinkedBlockingQueue<>();
    private Session session;

    public void connect(int port) throws Exception {
        session = ClientManager.createClient()
                .connectToServer(this, new URI("ws://localhost:" + port + "/ws/orderstatus"));
    }

    public void disconnect() throws Exception {
        if (session != null && session.isOpen()) session.close();
    }

    @OnMessage
    public void onMessage(String raw) {
        try {
            Map<String, Object> msg = mapper.readValue(raw, new TypeReference<>() {});
            messages.add(msg);
            incoming.offer(msg);
        } catch (Exception e) {
            log.warn("Failed to parse order status WS message: {} | raw={}", e.toString(), raw);
        }
    }

    public List<Map<String, Object>> messagesForOrder(String orderId) {
        return messages.stream().filter(m -> orderId.equals(m.get("orderId"))).toList();
    }

    public boolean waitForStatus(String orderId, String expectedStatus, long timeoutMs) throws InterruptedException {
        if (matches(orderId, expectedStatus)) return true;

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (true) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) return false;
            Map<String, Object> msg = incoming.poll(remaining, TimeUnit.NANOSECONDS);
            if (msg == null) return false;
            if (orderId.equals(msg.get("orderId")) && expectedStatus.equals(msg.get("status"))) {
                return true;
            }
        }
    }

    private boolean matches(String orderId, String expectedStatus) {
        return messagesForOrder(orderId).stream()
                .anyMatch(m -> expectedStatus.equals(m.get("status")));
    }
}
