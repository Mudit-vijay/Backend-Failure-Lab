import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Separate read-only probe container: emits observations, never a learner-controlled verdict. */
public final class Probe {
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();

    private record Response(int status, String body) { }

    private static Response request(String path, String key, boolean post) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:8080" + path))
                .timeout(Duration.ofSeconds(3));
        if (key != null) builder.header("Idempotency-Key", key);
        if (post) builder.POST(HttpRequest.BodyPublishers.noBody());
        var response = CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
        try (var input = response.body()) {
            byte[] body = input.readNBytes(4097);
            if (body.length > 4096) throw new IOException("Application response exceeds limit");
            return new Response(response.statusCode(), new String(body, StandardCharsets.UTF_8));
        }
    }

    private static void emit(String name, Response response) {
        String body = Base64.getEncoder().encodeToString(response.body().getBytes(StandardCharsets.UTF_8));
        System.out.println("OBS\t" + name + "\t" + response.status() + "\t" + body);
    }

    private static void observe(String name, String path, String key, boolean post) throws Exception {
        emit(name, request(path, key, post));
    }

    public static void main(String[] args) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(40).toNanos();
        boolean ready = false;
        while (System.nanoTime() < deadline) {
            try {
                var response = request("/ready", null, false);
                if (response.status() == 200 && response.body().equals("ready")) { ready = true; break; }
            } catch (IOException ignored) { }
            Thread.sleep(200);
        }
        if (!ready) { System.out.println("NOT_READY"); System.exit(2); }
        System.out.println("BFL_READY");
        observe("create", "/orders?item=book&quantity=1", "A", true);
        observe("replay", "/orders?item=book&quantity=1", "A", true);
        observe("conflict", "/orders?item=pen&quantity=1", "A", true);
        observe("after_conflict", "/orders?item=book&quantity=1", "A", true);
        observe("independent", "/orders?item=book&quantity=1", "B", true);
        observe("count_before", "/orders/count", null, false);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var requests = new ArrayList<Future<Response>>();
            var barrier = new java.util.concurrent.CountDownLatch(1);
            for (int i = 0; i < 16; i++) {
                requests.add(pool.submit(() -> {
                    barrier.await();
                    return request("/orders?item=book&quantity=1", "C", true);
                }));
            }
            barrier.countDown();
            for (int i = 0; i < requests.size(); i++) emit("concurrent_" + i, requests.get(i).get());
        }
        observe("count_after", "/orders/count", null, false);
        observe("invalid_missing", "/orders?item=book&quantity=1", null, true);
        observe("invalid_blank", "/orders?item=book&quantity=1", "", true);
        observe("invalid_item", "/orders?item=&quantity=1", "D", true);
        observe("invalid_quantity", "/orders?item=book&quantity=0", "E", true);
        observe("count_final", "/orders/count", null, false);
    }
}
