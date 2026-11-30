package bfl.lab;

import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class OrderService {
    private final IdempotencyStore store;

    public OrderService(IdempotencyStore store) { this.store = store; }

    // Single-instance lab: one lock covers lookup, conflict checking and creation.
    public synchronized Order create(String key, String item, int quantity) {
        if (key == null || key.isBlank() || item == null || item.isBlank() || quantity <= 0) {
            throw new IllegalArgumentException("Key, item and positive quantity are required");
        }
        StoredRequest previous = store.find(key);
        if (previous != null) {
            if (!previous.item().equals(item) || previous.quantity() != quantity) {
                throw new IdempotencyConflict();
            }
            return previous.order();
        }
        Order order = new Order(UUID.randomUUID().toString(), item, quantity);
        store.save(key, new StoredRequest(item, quantity, order));
        return order;
    }

    public synchronized int count() { return store.size(); }
}
