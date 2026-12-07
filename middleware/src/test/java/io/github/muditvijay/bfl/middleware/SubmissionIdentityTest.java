package io.github.muditvijay.bfl.middleware;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SubmissionIdentityTest {
    @Test void canonicalOrderingPreservesExactContent() {
        var first = new LinkedHashMap<String, String>(); first.put("b.java", "β"); first.put("a.java", "a\n");
        var second = new LinkedHashMap<String, String>(); second.put("a.java", "a\n"); second.put("b.java", "β");
        assertEquals(SubmissionIdentity.request("lab", "hash", first), SubmissionIdentity.request("lab", "hash", second));
        second.put("a.java", "a\r\n");
        assertNotEquals(SubmissionIdentity.request("lab", "hash", first), SubmissionIdentity.request("lab", "hash", second));
        assertNotEquals(SubmissionIdentity.request("lab", "hash", first), SubmissionIdentity.request("other", "hash", first));
    }
    @Test void utf8MatchesWorkerRestrictions() {
        assertEquals(4, SubmissionIdentity.utf8("😀").length);
        assertThrows(ApiException.class, () -> SubmissionIdentity.utf8("\ud800"));
        assertThrows(ApiException.class, () -> SubmissionIdentity.utf8("\0"));
    }
    @Test void assembledIdentityUsesWorkerCanonicalFormat() {
        String digest = SubmissionIdentity.sha256("hello".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String expected = SubmissionIdentity.sha256(("Main.java\0" + digest + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(expected, SubmissionIdentity.assembled(Map.of("Main.java", digest)));
    }
}
