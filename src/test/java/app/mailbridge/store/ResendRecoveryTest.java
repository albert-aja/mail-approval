package app.mailbridge.store;

import app.mailbridge.support.PostgresTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

@TestPropertySource(properties = "bridge.dispatch.crash-recovery=resend")
class ResendRecoveryTest extends PostgresTest {

    @Autowired
    MessageStore store;

    @Test
    void expiredLeaseResendsWhenConfigured() {
        store.ingest("box", "1", MessageStoreTest.good());
        MailMessage m = store.claimNext("w1", Instant.now()).orElseThrow();
        Instant after = m.getLeaseUntil().plusSeconds(1);
        store.recoverExpired(after);
        assertEquals(State.RETRY_PENDING, store.byId(m.getId()).orElseThrow().getState());
        assertEquals(2, store.claimNext("w2", after.plusSeconds(1)).orElseThrow().getAttemptCount());
    }
}
