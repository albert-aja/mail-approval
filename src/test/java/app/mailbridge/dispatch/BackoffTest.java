package app.mailbridge.dispatch;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class BackoffTest {

    private final Backoff backoff = new Backoff(Duration.ofSeconds(30), Duration.ofMinutes(30));

    private void assertAbout(long seconds, Duration d) {
        assertTrue(d.toMillis() >= seconds * 1000 && d.toMillis() <= seconds * 1200, d.toString());
    }

    @Test
    void doublesFrom30s() {
        assertAbout(30, backoff.delay(1, null));
        assertAbout(60, backoff.delay(2, null));
        assertAbout(120, backoff.delay(3, null));
    }

    @Test
    void capsAt30Min() {
        assertEquals(Duration.ofMinutes(30), backoff.delay(20, null));
        assertEquals(Duration.ofMinutes(30), backoff.delay(10_000, null));
    }

    @Test
    void honoursRetryAfterUpToCap() {
        assertEquals(Duration.ofSeconds(300), backoff.delay(1, Duration.ofSeconds(300)));
        assertEquals(Duration.ofMinutes(30), backoff.delay(1, Duration.ofDays(2)));
    }
}
