package app.mailbridge.dispatch;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

/** Exponential backoff with up to 20% jitter, never above max. */
public record Backoff(Duration base, Duration max) {

    public Duration delay(int attempt, Duration retryAfter) {
        long cap = max.toMillis();
        long millis = base.toMillis();
        for (int i = 1; i < attempt && millis < cap; i++) {
            millis *= 2;
        }
        millis = Math.min(cap, millis + ThreadLocalRandom.current().nextLong(millis / 5 + 1));
        if (retryAfter != null) {
            millis = Math.max(millis, Math.min(cap, retryAfter.toMillis()));
        }
        return Duration.ofMillis(millis);
    }
}
