package bfl.lab;

import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class OrderService {
    private final IdempotencyStore store;

    public OrderService(IdempotencyStore store) { this.store = store; }

    // Intentionally broken: retries create new orders; conflicts and validation are ignored.
    public Order create(String key, String item, int quantity) {
        Order order = new Order(UUID.randomUUID().toString(), item, quantity);
        store.save(key, new StoredRequest(item, quantity, order));
        return order;
    }

    public int count() { return store.size(); }
}
