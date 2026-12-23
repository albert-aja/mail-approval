package app.mailbridge.api;

import java.time.Duration;

public record SendOutcome(Kind kind, String message, Duration retryAfter) {
    public enum Kind {SUCCESS, REJECTED, TRANSIENT, FATAL, INTERRUPTED}
}
