package bfl.lab;

import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class IdempotencyStore {
    private final Map<String, StoredRequest> entries = new HashMap<>();

    // Intentionally broken: previously stored requests are never found.
    public StoredRequest find(String key) { return null; }

    public void save(String key, StoredRequest request) { entries.put(key, request); }

    public int size() { return entries.size(); }
}
