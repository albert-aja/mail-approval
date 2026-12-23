package app.mailbridge.source;

import app.mailbridge.config.BridgeProperties;
import com.google.api.client.http.LowLevelHttpRequest;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.client.testing.http.MockHttpTransport;
import com.google.api.client.testing.http.MockLowLevelHttpRequest;
import com.google.api.client.testing.http.MockLowLevelHttpResponse;
import com.google.api.services.gmail.Gmail;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GmailMailSourceTest {

    private final List<String> calls = new ArrayList<>();
    private String labels = "{\"labels\":[]}";
    private String account = "Box@Example.test";

    private final MockHttpTransport transport = new MockHttpTransport() {
        @Override
        public LowLevelHttpRequest buildRequest(String method, String url) {
            return new MockLowLevelHttpRequest(url) {
                @Override
                public com.google.api.client.testing.http.MockLowLevelHttpResponse execute() throws IOException {
                    String body = getContentAsString();
                    String decoded = URLDecoder.decode(url, StandardCharsets.UTF_8);
                    calls.add(method + " " + decoded + " " + body);
                    String reply = "{}";
                    if (decoded.contains("/profile")) {
                        reply = "{\"emailAddress\":\"" + account + "\"}";
                    } else if (decoded.contains("/labels")) {
                        reply = method.equals("GET") ? labels : "{\"id\":\"L-new\"}";
                    } else if (decoded.contains("format=raw")) {
                        reply = "{\"raw\":\"" + Base64.getUrlEncoder().encodeToString("From: ü>?".getBytes(StandardCharsets.UTF_8)) + "\"}";
                    } else if (decoded.contains("pageToken=p2")) {
                        reply = "{\"messages\":[{\"id\":\"b\"}]}";
                    } else if (decoded.contains("/messages?")) {
                        reply = "{\"messages\":[{\"id\":\"a\"}],\"nextPageToken\":\"p2\"}";
                    }
                    return new MockLowLevelHttpResponse().setContentType("application/json").setContent(reply);
                }
            };
        }
    };

    private GmailMailSource source(Instant notBefore) {
        Gmail gmail = new Gmail.Builder(transport, GsonFactory.getDefaultInstance(), null).setApplicationName("t").build();
        return new GmailMailSource(gmail, new BridgeProperties.Mail("box@example.test", notBefore,
                Duration.ofDays(14), Duration.ofSeconds(60), "approval-processed", "approval-error", null));
    }

    @Test
    void queryExcludesLabelsAndOldMailAcrossAllPages() throws IOException {
        Instant notBefore = Instant.now().minusSeconds(3600);
        assertEquals(List.of("a", "b"), source(notBefore).listCandidates());
        String query = firstList();
        assertTrue(query.contains("after:" + notBefore.getEpochSecond()), query);
        assertTrue(query.contains("-label:\"approval-processed\"") && query.contains("-label:\"approval-error\""), query);
        assertTrue(query.contains("-in:trash -in:sent -in:drafts") && query.contains("includeSpamTrash=true"), query);
    }

    private String firstList() {
        return calls.stream().filter(c -> c.contains("/messages?")).findFirst().orElseThrow();
    }

    @Test
    void refusesAnotherAccountsMailbox() {
        account = "qa-box@example.test";
        assertThrows(IOException.class, () -> source(Instant.now()).listCandidates());
        assertTrue(calls.stream().noneMatch(c -> c.contains("/messages")));
    }

    @Test
    void windowBoundsAnOldCutoff() throws IOException {
        source(Instant.parse("2020-01-01T00:00:00Z")).listCandidates();
        assertFalse(firstList().contains("after:" + Instant.parse("2020-01-01T00:00:00Z").getEpochSecond()));
    }

    @Test
    void decodesRawUrlSafeBase64() throws IOException {
        assertEquals("From: ü>?", new String(source(Instant.now()).fetchRaw("a"), StandardCharsets.UTF_8));
    }

    @Test
    void createsMissingLabelThenApplies() throws IOException {
        GmailMailSource source = source(Instant.now());
        source.addLabel("a", "approval-error");
        source.addLabel("b", "approval-error");
        assertEquals(1, calls.stream().filter(c -> c.startsWith("POST") && c.contains("/labels")).count());
        assertEquals(2, calls.stream().filter(c -> c.contains("/modify") && c.contains("\"addLabelIds\":[\"L-new\"]")).count());
    }

    @Test
    void reusesExistingLabelAndRemovesIt() throws IOException {
        labels = "{\"labels\":[{\"id\":\"L1\",\"name\":\"approval-error\"}]}";
        source(Instant.now()).removeLabel("a", "approval-error");
        assertTrue(calls.getLast().contains("\"removeLabelIds\":[\"L1\"]"));
        assertFalse(calls.stream().anyMatch(c -> c.startsWith("POST") && c.endsWith("/labels")));
    }
}
