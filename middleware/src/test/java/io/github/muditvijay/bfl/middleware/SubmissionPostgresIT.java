package io.github.muditvijay.bfl.middleware;

import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = {MiddlewareApplication.class, SubmissionPostgresIT.TestOperators.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SubmissionPostgresIT {
    private static final UUID OWNER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final String PASSWORD = "fixture-only-not-an-actual-secret";
    private static final String PATH = "src/main/java/bfl/lab/OrderService.java";
    @Autowired JdbcTemplate db;
    @Autowired JobService jobs;
    @Value("${local.server.port}") int port;
    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) {
        String url = System.getenv("BFL_TEST_DB_URL");
        if (url == null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/bfl_it")
                || !"ephemeral-container".equals(System.getenv("BFL_TEST_DB_GUARD")))
            throw new IllegalStateException("Use scripts/check.py --middleware-live; an isolated PostgreSQL fixture is required");
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> "bfl_test");
        properties.add("spring.datasource.password", () -> System.getenv("BFL_TEST_DB_PASSWORD"));
        properties.add("bfl.operator-id", OWNER::toString);
        properties.add("bfl.operator-password", () -> PASSWORD);
        properties.add("bfl.sweep-delay-ms", () -> "3600000");
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class TestOperators {
        @Bean @Primary UserDetailsService testOperators() {
            return new InMemoryUserDetailsManager(User.withUsername(OWNER.toString()).password("{noop}" + PASSWORD).roles("OPERATOR").build(),
                    User.withUsername(OTHER.toString()).password("{noop}" + PASSWORD).roles("OPERATOR").build());
        }
    }
    @BeforeEach void clearDedicatedFixture() {
        db.update("DELETE FROM job_files"); db.update("DELETE FROM jobs"); db.update("DELETE FROM users");
    }
    private String config() { return db.queryForObject("SELECT configuration_sha256 FROM lab_versions WHERE id='spring-idempotency-v1'", String.class); }
    private Submission request(String content) {
        return new Submission("spring-idempotency-v1", config(), List.of(new Submission.Replacement(PATH, content)));
    }
    private HttpResponse<String> post(UUID owner, UUID key, String body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + ApiRoutes.JOBS))
                .timeout(java.time.Duration.ofSeconds(30)).header("Content-Type", "application/json");
        if (owner != null) builder.header("Authorization", "Basic " + Base64.getEncoder().encodeToString((owner + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8)));
        if (key != null) builder.header("Idempotency-Key", key.toString());
        return http.send(builder.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
    private UUID id(HttpResponse<String> response) { return UUID.fromString(json.readTree(response.body()).get("id").asText()); }
    private long count(String table) { return db.queryForObject("SELECT count(*) FROM " + table, Long.class); }

    @Test void starterEndpointReturnsVerifiedPolicyAndNoSolutions() throws Exception {
        var url = URI.create("http://127.0.0.1:" + port + ApiRoutes.LABS + "/spring-idempotency-v1");
        var response = http.send(HttpRequest.newBuilder(url)
                .header("Authorization", "Basic " + Base64.getEncoder().encodeToString((OWNER + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8)))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        var body = json.readTree(response.body());
        assertEquals(config(), body.get("configurationSha256").asText());
        assertEquals(7, body.get("requirements").size());
        int editable = 0;
        for (var file : body.get("files")) {
            String path = file.get("path").asText();
            assertFalse(path.contains("solution") || path.contains("Probe") || path.startsWith("sdk/"));
            if (file.get("editable").asBoolean()) editable++;
        }
        assertEquals(2, editable);
        assertEquals(401, http.send(HttpRequest.newBuilder(url).build(), HttpResponse.BodyHandlers.ofString()).statusCode());
        assertThrows(ApiException.class, () -> new LabCatalog(db, json).get("../solutions"));
    }

    @Test void replayConflictAndNewKeyThroughHttp() throws Exception {
        UUID key = UUID.randomUUID(); String body = json.writeValueAsString(request("class Example {}\n"));
        var first = post(OWNER, key, body); assertEquals(201, first.statusCode(), first.body());
        var retry = post(OWNER, key, body); assertEquals(200, retry.statusCode()); assertEquals(id(first), id(retry));
        assertEquals(409, post(OWNER, key, json.writeValueAsString(request("different"))).statusCode());
        assertEquals(201, post(OWNER, UUID.randomUUID(), body).statusCode());
        assertEquals(2, count("jobs")); assertEquals(2, count("job_files"));
    }
    @Test void simultaneousRetriesCreateOneCompleteSnapshot() throws Exception {
        UUID key = UUID.randomUUID(); var submission = request("concurrent");
        try (var executor = Executors.newFixedThreadPool(12)) {
            var ready = new CountDownLatch(12); var go = new CountDownLatch(1);
            var tasks = new ArrayList<Future<JobService.Accepted>>();
            for (int i = 0; i < 12; i++) tasks.add(executor.submit(() -> { ready.countDown(); go.await(); return jobs.submit(OWNER, key, submission); }));
            assertTrue(ready.await(10, TimeUnit.SECONDS)); go.countDown();
            var ids = new HashSet<UUID>(); int created = 0;
            for (var task : tasks) { var accepted = task.get(30, TimeUnit.SECONDS); ids.add(accepted.job().id()); if (accepted.created()) created++; }
            assertEquals(1, created); assertEquals(1, ids.size()); assertEquals(1, count("jobs")); assertEquals(1, count("job_files"));
        }
    }
    @Test void simultaneousConflictingReuseHasOneWinner() throws Exception {
        UUID key = UUID.randomUUID(); var gate = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> results = new ArrayList<>();
            for (String value : List.of("first", "second")) results.add(executor.submit(() -> {
                gate.await(); try { jobs.submit(OWNER, key, request(value)); return 201; }
                catch (ApiException e) { return e.status(); }
            }));
            gate.countDown(); var statuses = new ArrayList<Integer>();
            for (var result : results) statuses.add(result.get(30, TimeUnit.SECONDS));
            Collections.sort(statuses); assertEquals(List.of(201, 409), statuses); assertEquals(1, count("job_files"));
        }
    }
    @Test void concurrentNewKeysCannotOverfillQueue() throws Exception {
        try (var executor = Executors.newFixedThreadPool(12)) {
            var start = new CountDownLatch(1); var results = new ArrayList<Future<Integer>>();
            for (int i = 0; i < 12; i++) results.add(executor.submit(() -> {
                start.await(); try { jobs.submit(OWNER, UUID.randomUUID(), request("capacity")); return 201; }
                catch (ApiException e) { return e.status(); }
            }));
            start.countDown(); int created = 0; int rejected = 0;
            for (var task : results) { int status = task.get(30, TimeUnit.SECONDS); if (status == 201) created++; else if (status == 429) rejected++; else fail("Unexpected admission outcome " + status); }
            assertEquals(10, created); assertEquals(2, rejected); assertEquals(10, count("jobs")); assertEquals(10, count("job_files"));
        }
    }
    @Test void registeredLabAndAssembledSourceMatchWorkerInputs() {
        assertEquals(System.getenv("BFL_TEST_CONFIGURATION_SHA256"), config());
        var starter = jobs.submit(OWNER, UUID.randomUUID(), new Submission("spring-idempotency-v1", config(), List.of()));
        assertEquals(System.getenv("BFL_TEST_BASE_SHA256"), starter.job().expectedSourceSha256());
        var root = java.nio.file.Path.of("../labs/spring-idempotency/v1/solutions/reference");
        try {
            var files = new ArrayList<Submission.Replacement>();
            try (var paths = java.nio.file.Files.walk(root)) {
                for (var path : paths.filter(java.nio.file.Files::isRegularFile).toList())
                    files.add(new Submission.Replacement(root.relativize(path).toString().replace('\\', '/'), java.nio.file.Files.readString(path)));
            }
            var reference = jobs.submit(OWNER, UUID.randomUUID(), new Submission("spring-idempotency-v1", config(), files));
            assertEquals(System.getenv("BFL_TEST_REFERENCE_SHA256"), reference.job().expectedSourceSha256());
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }
    @Test void sameKeyIsOwnerScopedAndReadsCannotCrossOwners() throws Exception {
        UUID key = UUID.randomUUID(); String body = json.writeValueAsString(request("owned"));
        UUID first = id(post(OWNER, key, body)); UUID second = id(post(OTHER, key, body)); assertNotEquals(first, second);
        var response = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + ApiRoutes.JOBS + "/" + first))
                .header("Authorization", "Basic " + Base64.getEncoder().encodeToString((OTHER + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8))).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(404, response.statusCode());
    }
    @Test void rejectedInputDoesNotConsumeKeyOrStoreSource() throws Exception {
        UUID key = UUID.randomUUID();
        assertEquals(401, post(null, key, json.writeValueAsString(request("secret"))).statusCode());
        assertEquals(400, post(OWNER, null, json.writeValueAsString(request("secret"))).statusCode());
        var forbidden = new Submission("spring-idempotency-v1", config(), List.of(new Submission.Replacement("pom.xml", "bad")));
        assertEquals(400, post(OWNER, key, json.writeValueAsString(forbidden)).statusCode());
        assertEquals(400, post(OWNER, key, json.writeValueAsString(request("😀".repeat(20000)))).statusCode());
        var duplicate = new Submission("spring-idempotency-v1", config(), List.of(new Submission.Replacement(PATH, "a"), new Submission.Replacement(PATH, "b")));
        assertEquals(400, post(OWNER, key, json.writeValueAsString(duplicate)).statusCode());
        assertEquals(400, post(OWNER, key, "{\"labVersionId\":\"spring-idempotency-v1\",\"ownerId\":\"spoof\"}").statusCode());
        assertEquals(0, count("jobs")); assertEquals(0, count("job_files"));
        assertEquals(201, post(OWNER, key, json.writeValueAsString(request("valid"))).statusCode());
    }
    @Test void encodedJsonBodyIsBoundedEvenForChunkedTransfer() throws Exception {
        String oversized = " ".repeat(SubmissionBodyLimit.MAX_BYTES + 1);
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + ApiRoutes.JOBS))
                .header("Authorization", "Basic " + Base64.getEncoder().encodeToString((OWNER + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8)))
                .header("Idempotency-Key", UUID.randomUUID().toString()).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new java.io.ByteArrayInputStream(oversized.getBytes(StandardCharsets.UTF_8))));
        assertEquals(413, http.send(builder.build(), HttpResponse.BodyHandlers.ofString()).statusCode()); assertEquals(0, count("jobs"));
    }
    @Test void transactionRollsBackWhenAFileCannotBeStored() {
        db.execute("CREATE FUNCTION fixture_reject_file() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'fixture rollback'; END $$");
        db.execute("CREATE TRIGGER fixture_reject BEFORE INSERT ON job_files FOR EACH ROW EXECUTE FUNCTION fixture_reject_file()");
        UUID key = UUID.randomUUID();
        try {
            assertThrows(org.springframework.dao.DataAccessException.class, () -> jobs.submit(OWNER, key, request("rollback")));
            assertEquals(0, count("jobs")); assertEquals(0, count("job_files")); assertEquals(0, count("users"));
        } finally { db.execute("DROP TRIGGER fixture_reject ON job_files"); db.execute("DROP FUNCTION fixture_reject_file()"); }
        assertTrue(jobs.submit(OWNER, key, request("rollback")).created());
    }
    @Test void fullQueueStillAllowsReplaysAndExpiresOfflineJobs() throws Exception {
        UUID key = UUID.randomUUID(); var first = jobs.submit(OWNER, key, request("first"));
        for (int i = 1; i < 10; i++) jobs.submit(OWNER, UUID.randomUUID(), request("queued"));
        assertFalse(jobs.submit(OWNER, key, request("first")).created());
        assertEquals(429, assertThrows(ApiException.class, () -> jobs.submit(OWNER, UUID.randomUUID(), request("full"))).status());
        assertEquals(10, count("jobs"));
        // Fresh short-lived fixture uses actual DB time; no mutation of immutable expiry timestamps.
        clearDedicatedFixture();
        var shortLived = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(Objects.requireNonNull(db.getDataSource())));
        var shortService = new JobService(db, 10, 1);
        var expired = shortLived.execute(status -> shortService.submit(OWNER, key, request("expire")));
        Thread.sleep(1200);
        assertEquals("EXPIRED", jobs.get(OWNER, expired.job().id()).status());
        assertFalse(jobs.submit(OWNER, key, request("expire")).created());
        assertEquals("EXPIRED", jobs.submit(OWNER, key, request("expire")).job().status());
    }
    @Test void independentApplicationInstanceReplaysStoredSubmission() throws Exception {
        UUID key = UUID.randomUUID(); var original = jobs.submit(OWNER, key, request("persisted"));
        var application = new SpringApplication(MiddlewareApplication.class);
        try (var second = application.run("--server.port=0", "--spring.datasource.url=" + System.getenv("BFL_TEST_DB_URL"),
                "--spring.datasource.username=bfl_test", "--spring.datasource.password=" + System.getenv("BFL_TEST_DB_PASSWORD"),
                "--bfl.operator-id=" + OWNER, "--bfl.operator-password=" + PASSWORD)) {
            var replay = second.getBean(JobService.class).submit(OWNER, key, request("persisted"));
            assertFalse(replay.created()); assertEquals(original.job().id(), replay.job().id());
            int secondPort = Integer.parseInt(Objects.requireNonNull(second.getEnvironment().getProperty("local.server.port")));
            var authenticated = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + secondPort + ApiRoutes.JOBS + "/" + original.job().id()))
                    .header("Authorization", "Basic " + Base64.getEncoder().encodeToString((OWNER + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8)))
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, authenticated.statusCode(), authenticated.body());
        }
    }
    @Test void uniqueConstraintAndImmutableSnapshotAreDatabaseEnforced() {
        var accepted = jobs.submit(OWNER, UUID.randomUUID(), request("immutable")); UUID id = accepted.job().id();
        assertThrows(org.springframework.dao.DataAccessException.class, () -> db.update("UPDATE job_files SET replacement_content='tampered' WHERE job_id=?", id));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> db.update("UPDATE jobs SET submission_fingerprint=repeat('0',64) WHERE id=?", id));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> db.update("""
                INSERT INTO jobs SELECT ?, owner_id, lab_version_id, idempotency_key, submission_fingerprint,
                expected_source_sha256, status, created_at, expires_at FROM jobs WHERE id=?
                """, UUID.randomUUID(), id));
        assertEquals(1, count("jobs"));
    }
}
