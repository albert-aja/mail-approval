package app.mailbridge.store;

import app.mailbridge.parse.Approval;
import app.mailbridge.parse.ParseResult;
import app.mailbridge.support.PostgresTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

class MessageStoreTest extends PostgresTest {

    @Autowired
    MessageStore store;

    static ParseResult good() {
        return new ParseResult("<m@x>", "a@example.com", "S",
                new Approval("STM", "EDIT VALUE", "D1", "APPROVE", "", "ok", "a@example.com"), null);
    }

    static ParseResult bad() {
        return new ParseResult("<m@x>", "a@example.com", "Lunch", null, "no match");
    }

    private MailMessage claimed(String id) {
        store.ingest("box", id, good());
        return store.claimNext("w1", Instant.now()).orElseThrow();
    }

    private State stateOf(long id) {
        return store.byId(id).orElseThrow().getState();
    }

    @Test
    void ingestIsIdempotent() {
        assertTrue(store.ingest("box", "1", good()));
        assertFalse(store.ingest("box", "1", good()));
        assertTrue(store.exists("box", "1"));
        assertEquals(1, store.find(State.RECEIVED, 10).size());
    }

    @Test
    void parseFailureIsStoredAndNotClaimable() {
        store.ingest("box", "1", bad());
        MailMessage m = store.find(State.PARSE_FAILED, 10).getFirst();
        assertEquals("no match", m.getReason());
        assertTrue(m.getLabelPending());
        assertTrue(store.claimNext("w1", Instant.now()).isEmpty());
    }

    @Test
    void nulCharactersDoNotBlockIngest() {
        assertTrue(store.ingest("box", "1", new ParseResult(null, "a@example.com", "a\u0000b", null, "x")));
    }

    @Test
    void claimSetsLeaseAndVersion() {
        MailMessage m = claimed("1");
        assertEquals(State.SENDING, m.getState());
        assertEquals("w1", m.getLeaseOwner());
        assertEquals(1, m.getAttemptCount());
        assertEquals(1, m.getVersion());
        assertTrue(m.getLeaseUntil().isAfter(Instant.now().plusSeconds(60)));
        assertEquals("D1", m.getDocumentNo());
    }

    @Test
    void twentyThreadsClaimOneRowOnce() throws Exception {
        store.ingest("box", "1", good());
        try (var pool = Executors.newFixedThreadPool(20)) {
            var tasks = new ArrayList<Callable<Boolean>>();
            for (int i = 0; i < 20; i++) {
                tasks.add(() -> store.claimNext("w", Instant.now()).isPresent());
            }
            int wins = 0;
            for (Future<Boolean> f : pool.invokeAll(tasks)) {
                wins += f.get() ? 1 : 0;
            }
            assertEquals(1, wins);
        }
    }

    @Test
    void notDueRetryIsNotClaimed() {
        MailMessage m = claimed("1");
        Instant later = Instant.now().plusSeconds(600);
        assertTrue(store.finish(m, State.RETRY_PENDING, "503", later));
        assertTrue(store.claimNext("w1", Instant.now()).isEmpty());
        assertEquals(2, store.claimNext("w1", later.plusSeconds(1)).orElseThrow().getAttemptCount());
    }

    @Test
    void staleFinishIsRejected() {
        MailMessage m = claimed("1");
        store.recoverExpired(m.getLeaseUntil().plusSeconds(1));
        assertFalse(store.finish(m, State.COMPLETED, null, null));
        assertEquals(State.DEAD_LETTER, stateOf(m.getId()));
    }

    @Test
    void expiredLeaseIsHeldByDefault() {
        MailMessage m = claimed("1");
        assertEquals(0, store.recoverExpired(Instant.now()));
        assertEquals(1, store.recoverExpired(m.getLeaseUntil().plusSeconds(1)));
        MailMessage after = store.byId(m.getId()).orElseThrow();
        assertEquals(State.DEAD_LETTER, after.getState());
        assertTrue(after.getReason().contains("outcome unknown"));
        assertNull(after.getLeaseOwner());
    }

    @Test
    void replayAllowedOnlyFromFailedStates() {
        MailMessage m = claimed("1");
        assertFalse(store.replay(m.getId()), "SENDING");
        store.finish(m, State.COMPLETED, null, null);
        assertFalse(store.replay(m.getId()), "COMPLETED");
        store.ingest("box", "2", good());
        assertFalse(store.replay(store.find(State.RECEIVED, 1).getFirst().getId()), "RECEIVED");
        store.ingest("box", "3", bad());
        assertFalse(store.replay(store.find(State.PARSE_FAILED, 1).getFirst().getId()), "PARSE_FAILED needs a new parse");
    }

    @Test
    void replayResetsAttemptsAndAudits() {
        MailMessage m = claimed("1");
        store.finish(m, State.BUSINESS_REJECTED, "no", null);
        assertTrue(store.replay(m.getId()));
        MailMessage after = store.byId(m.getId()).orElseThrow();
        assertEquals(State.RECEIVED, after.getState());
        assertEquals(0, after.getAttemptCount());
        assertNull(after.getReason());
        assertTrue(after.getClearErrorLabel());
        assertTrue(store.audit(m.getId()).getLast().getDetail().contains("replay"));
    }

    @Test
    void replayParsedUpdatesTheApproval() {
        store.ingest("box", "1", bad());
        long id = store.find(State.PARSE_FAILED, 1).getFirst().getId();
        assertTrue(store.replayParsed(id, good()));
        assertEquals("D1", store.byId(id).orElseThrow().getDocumentNo());
        assertEquals(State.RECEIVED, stateOf(id));
        assertFalse(store.replayParsed(id, good()));
    }

    @Test
    void concurrentReplaySucceedsOnce() throws Exception {
        MailMessage m = claimed("1");
        store.finish(m, State.DEAD_LETTER, "x", null);
        try (var pool = Executors.newFixedThreadPool(8)) {
            var tasks = new ArrayList<Callable<Boolean>>();
            for (int i = 0; i < 8; i++) {
                tasks.add(() -> store.replay(m.getId()));
            }
            int wins = 0;
            for (Future<Boolean> f : pool.invokeAll(tasks)) {
                wins += f.get() ? 1 : 0;
            }
            assertEquals(1, wins);
        }
    }

    @Test
    void labelBookkeepingDoesNotInvalidateAClaim() {
        MailMessage m = claimed("1");
        store.finish(m, State.DEAD_LETTER, "x", null);
        store.replay(m.getId());
        MailMessage pending = store.labelPending().getFirst();
        MailMessage inFlight = store.claimNext("w1", Instant.now()).orElseThrow();
        store.labelled(pending);
        assertTrue(store.finish(inFlight, State.COMPLETED, null, null));
    }

    @Test
    void everyTransitionIsAudited() {
        MailMessage m = claimed("1");
        store.finish(m, State.RETRY_PENDING, "503", Instant.now().minus(Duration.ofSeconds(1)));
        store.finish(store.claimNext("w1", Instant.now()).orElseThrow(), State.COMPLETED, null, null);
        assertEquals(java.util.List.of("RECEIVED", "SENDING", "RETRY_PENDING", "SENDING", "COMPLETED"),
                store.audit(m.getId()).stream().map(MailAudit::getToState).toList());
    }
}
