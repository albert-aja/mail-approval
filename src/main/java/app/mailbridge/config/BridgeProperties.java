package app.mailbridge.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@Validated
@ConfigurationProperties("bridge")
public record BridgeProperties(
        @Valid @NotNull Mail mail,
        @Valid @NotNull Parser parser,
        @Valid @NotNull Api api,
        @Valid @DefaultValue Dispatch dispatch,
        @DefaultValue Admin admin) {

    public record Mail(
            @NotBlank String mailbox,
            @NotNull Instant ingestNotBefore,
            @DefaultValue("14d") Duration window,
            @DefaultValue("60s") Duration pollInterval,
            @DefaultValue("approval-processed") String processedLabel,
            @DefaultValue("approval-error") String errorLabel,
            @DefaultValue Gmail gmail) {
    }

    public record Gmail(String clientId, String clientSecret, String refreshToken) {
        @Override
        public String toString() {
            return "Gmail[***]";
        }
    }

    public record Parser(
            @NotEmpty List<@NotBlank String> allowedSenderDomains,
            @DefaultValue("true") boolean requireSenderAuth,
            @DefaultValue("mx.google.com") String authServerId,
            @DefaultValue("2000") int maxRemarksLength,
            @NotEmpty List<@Valid Rule> rules) {
    }

    /** subjectRegex must define the named groups docNo and action. */
    public record Rule(
            @NotBlank String name,
            @NotBlank String subjectRegex,
            @NotBlank String applicationName,
            @NotBlank String category,
            @NotEmpty Map<String, String> actions,
            String additionalInfo,
            String additionalInfoRegex) {
    }

    public record Api(
            @NotNull URI url,
            @DefaultValue Map<String, String> headers,
            @DefaultValue Map<String, String> fieldNames,
            @DefaultValue("10s") Duration connectTimeout,
            @DefaultValue("30s") Duration readTimeout) {
        @Override
        public String toString() {
            return "Api[url=" + url + ", headers=***]";
        }
    }

    public record Dispatch(
            @DefaultValue("30s") Duration baseBackoff,
            @DefaultValue("30m") Duration maxBackoff,
            @DefaultValue("8") int maxAttempts,
            @DefaultValue("2m") Duration lease,
            @DefaultValue("HOLD") CrashRecovery crashRecovery) {
    }

    public enum CrashRecovery {HOLD, RESEND}

    public record Admin(String token) {
        @Override
        public String toString() {
            return "Admin[***]";
        }
    }

    @AssertTrue(message = "every bridge.api.headers entry needs a value")
    public boolean isHeadersComplete() {
        return api == null || api.headers().values().stream().noneMatch(v -> v == null || v.isBlank());
    }

    @AssertTrue(message = "bridge.dispatch.lease must exceed api connect-timeout plus read-timeout")
    public boolean isLeaseLongEnough() {
        return api == null || dispatch == null
                || dispatch.lease().compareTo(api.connectTimeout().plus(api.readTimeout())) > 0;
    }
}
