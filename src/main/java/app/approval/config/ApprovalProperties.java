package app.approval.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Validated
@ConfigurationProperties("approval")
public record ApprovalProperties(
        @Valid @NotNull Mail mail,
        @Valid @NotNull Sender sender,
        @DefaultValue Outbox outbox,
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

    public record Sender(
            @NotEmpty List<@NotBlank String> allowedDomains,
            @DefaultValue("true") boolean requireAuth,
            @DefaultValue("mx.google.com") String authServerId,
            @DefaultValue("2000") int maxRemarksLength) {
    }

    public record Outbox(
            @DefaultValue("30s") Duration baseBackoff,
            @DefaultValue("30m") Duration maxBackoff,
            @DefaultValue("8") int maxAttempts,
            @DefaultValue("2m") Duration lease) {
    }

    public record Admin(String token, @DefaultValue List<String> emails) {
        @Override
        public String toString() {
            return "Admin[***]";
        }
    }
}
