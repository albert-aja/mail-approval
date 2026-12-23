package app.mailbridge.api;

import app.mailbridge.config.BridgeProperties;
import app.mailbridge.parse.Approval;
import app.mailbridge.support.StubApi;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ApprovalClientTest {

    private static final Approval APPROVAL = new Approval("STM", "EDIT VALUE", "D1", "APPROVE", "", "ok", "a@example.com");
    private static final String SECRET = "s3cret-value";

    private final StubApi api = new StubApi();

    private ApprovalClient client(String url, Map<String, String> names) {
        return new ApprovalClient(new BridgeProperties.Api(URI.create(url),
                Map.of("client_id", "the-id", "client_secret", SECRET), names,
                Duration.ofSeconds(2), Duration.ofMillis(500)));
    }

    private SendOutcome send() {
        return client(api.url(), Map.of()).send(APPROVAL);
    }

    @Test
    void postsDefaultKeysAndHeaders() throws Exception {
        assertEquals(SendOutcome.Kind.SUCCESS, send().kind());
        Map<?, ?> body = new ObjectMapper().readValue(api.requests.getFirst().body(), Map.class);
        assertEquals(Map.of("Application_Name", "STM", "Category", "EDIT VALUE", "Document_No", "D1", "Action", "APPROVE",
                "Additional_Info", "", "Remarks", "ok", "Sender_Address", "a@example.com"), body);
        assertEquals("the-id", api.requests.getFirst().headers().getFirst("client_id"));
        assertEquals(SECRET, api.requests.getFirst().headers().getFirst("client_secret"));
    }

    @Test
    void honoursRenamedKeys() {
        client(api.url(), Map.of("documentNo", "Document No")).send(APPROVAL);
        assertTrue(api.requests.getFirst().body().contains("\"Document No\":\"D1\""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"success\":true}", "{\"success\":\"TRUE\",\"message\":\"m\"}"})
    void successBooleanAndString(String body) {
        api.reply(200, body);
        assertEquals(SendOutcome.Kind.SUCCESS, send().kind());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"success\":false,\"message\":\"nope\"}", "{\"success\":\"false\",\"message\":\"nope\"}"})
    void falseIsRejectedWithMessage(String body) {
        api.reply(200, body);
        SendOutcome o = send();
        assertEquals(SendOutcome.Kind.REJECTED, o.kind());
        assertEquals("nope", o.message());
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 500, 502, 503})
    void throttlingAndServerErrorsAreTransient(int status) {
        api.reply(new StubApi.Reply(status, "", Map.of("Retry-After", "120"), 0));
        SendOutcome o = send();
        assertEquals(SendOutcome.Kind.TRANSIENT, o.kind());
        assertEquals(Duration.ofSeconds(120), o.retryAfter());
    }

    @Test
    void timeoutIsTransient() {
        api.reply(new StubApi.Reply(200, "{\"success\":true}", Map.of(), 4000));
        assertEquals(SendOutcome.Kind.TRANSIENT, send().kind());
    }

    @Test
    void connectionRefusedIsTransient() {
        assertEquals(SendOutcome.Kind.TRANSIENT, client("http://127.0.0.1:1/x", Map.of()).send(APPROVAL).kind());
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404})
    void otherClientErrorsAreFatal(int status) {
        api.reply(status, "{\"success\":true}");
        assertEquals(SendOutcome.Kind.FATAL, send().kind());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "<html/>", "[]", "{}", "{\"success\":\"maybe\"}"})
    void unreadable2xxIsFatal(String body) {
        api.reply(200, body);
        assertEquals(SendOutcome.Kind.FATAL, send().kind());
    }

    @Test
    void redirectIsNotFollowed() {
        api.reply(new StubApi.Reply(302, "", Map.of("Location", api.url()), 0));
        assertEquals(SendOutcome.Kind.FATAL, send().kind());
        assertEquals(1, api.requests.size());
    }

    @Test
    void interruptionIsNotReportedAsSafeToResend() {
        Thread.currentThread().interrupt();
        try {
            assertEquals(SendOutcome.Kind.INTERRUPTED, send().kind());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void echoedSecretsAreMasked() {
        api.reply(200, "{\"success\":false,\"message\":\"bad secret " + SECRET + " for the-id\"}");
        String message = send().message();
        assertFalse(message.contains(SECRET));
        assertFalse(message.contains("the-id"));
    }
}
