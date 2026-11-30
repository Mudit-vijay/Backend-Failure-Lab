package bfl.lab;

import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class IdempotencyStore {
    private final Map<String, StoredRequest> entries = new HashMap<>();

    public StoredRequest find(String key) { return entries.get(key); }

    public void save(String key, StoredRequest request) { entries.put(key, request); }

    public int size() { return entries.size(); }
}
