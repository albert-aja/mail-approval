package app.mailbridge.api;

import app.mailbridge.config.BridgeProperties;
import app.mailbridge.parse.Approval;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static app.mailbridge.api.SendOutcome.Kind.*;

/** Posts one approval and classifies the outcome. Never throws; never returns a configured header value. */
@Component
public class ApprovalClient {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final BridgeProperties.Api config;
    private final HttpClient http;

    @org.springframework.beans.factory.annotation.Autowired
    public ApprovalClient(BridgeProperties properties) {
        this(properties.api());
    }

    public ApprovalClient(BridgeProperties.Api config) {
        this.config = config;
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(config.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public SendOutcome send(Approval approval) {
        CompletableFuture<HttpResponse<String>> pending = null;
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(config.url())
                    .timeout(config.readTimeout())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body(approval))));
            config.headers().forEach(request::header);
            pending = http.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString());
            // bounds the whole exchange, including a body that trickles in
            return classify(pending.get(config.connectTimeout().plus(config.readTimeout()).toMillis(), TimeUnit.MILLISECONDS));
        } catch (TimeoutException e) {
            pending.cancel(true);
            return new SendOutcome(TRANSIENT, "Timed out", null);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            return new SendOutcome(cause instanceof IOException ? TRANSIENT : FATAL,
                    "Request failed: " + cause.getClass().getSimpleName(), null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new SendOutcome(INTERRUPTED, "Interrupted", null);
        } catch (IOException | RuntimeException e) {
            // the exception text can quote a header value, so only its type is kept
            return new SendOutcome(FATAL, "Cannot build request: " + e.getClass().getSimpleName(), null);
        }
    }

    private Map<String, String> body(Approval a) {
        Map<String, String> body = new LinkedHashMap<>();
        put(body, "applicationName", "Application_Name", a.applicationName());
        put(body, "category", "Category", a.category());
        put(body, "documentNo", "Document_No", a.documentNo());
        put(body, "action", "Action", a.action());
        put(body, "additionalInfo", "Additional_Info", a.additionalInfo());
        put(body, "remarks", "Remarks", a.remarks());
        put(body, "senderAddress", "Sender_Address", a.senderAddress());
        return body;
    }

    private void put(Map<String, String> body, String field, String defaultName, String value) {
        body.put(config.fieldNames().getOrDefault(field, defaultName), value == null ? "" : value);
    }

    private SendOutcome classify(HttpResponse<String> response) {
        int status = response.statusCode();
        if (status == 429 || status >= 500) {
            Duration retryAfter = response.headers().firstValue("Retry-After")
                    .filter(v -> v.matches("\\d{1,9}")).map(v -> Duration.ofSeconds(Long.parseLong(v))).orElse(null);
            return new SendOutcome(TRANSIENT, "HTTP " + status, retryAfter);
        }
        if (status < 200 || status >= 300) {
            return new SendOutcome(FATAL, "HTTP " + status, null);
        }
        try {
            JsonNode json = JSON.readTree(response.body());
            String success = json.path("success").asText("");
            String message = safe(json.path("message").asText(""));
            if (success.equalsIgnoreCase("true")) {
                return new SendOutcome(SUCCESS, message, null);
            }
            if (success.equalsIgnoreCase("false")) {
                return new SendOutcome(REJECTED, message, null);
            }
        } catch (IOException e) {
            // falls through to the unreadable case
        }
        return new SendOutcome(FATAL, "HTTP " + status + " with an unreadable body", null);
    }

    private String safe(String message) {
        String masked = message;
        for (String secret : config.headers().values()) {
            if (secret != null && secret.length() >= 4) {
                masked = masked.replace(secret, "***");
            }
        }
        return masked.length() > 500 ? masked.substring(0, 500) : masked;
    }
}
