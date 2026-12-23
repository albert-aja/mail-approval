package app.mailbridge.dispatch;

import app.mailbridge.store.MailMessage;
import app.mailbridge.store.MessageStore;
import app.mailbridge.store.State;
import app.mailbridge.support.PostgresTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class PipelineTest extends PostgresTest {

    private static final String SUBJECT = "STM|EDIT VALUE|D1|APPROVE";

    @Autowired
    Poller poller;
    @Autowired
    Dispatcher dispatcher;
    @Autowired
    Labeller labeller;
    @Autowired
    MessageStore store;

    private void cycle() {
        poller.poll();
        dispatcher.dispatch();
        labeller.apply();
    }

    private MailMessage only() {
        var all = store.find(null, 10);
        assertEquals(1, all.size());
        return all.getFirst();
    }

    @Test
    void approvalIsSentOnceAcrossRepeatedPolls() {
        mail.add("1", SUBJECT);
        cycle();
        cycle();
        cycle();
        assertEquals(1, API.requests.size());
        assertEquals(State.COMPLETED, only().getState());
        assertTrue(mail.labelsOf("1").contains("approval-processed"));
    }

    @Test
    void transientThenSuccess() {
        API.reply(503, "");
        mail.add("1", SUBJECT);
        cycle();
        assertEquals(State.RETRY_PENDING, only().getState());
        assertTrue(only().getNextAttemptAt().isAfter(Instant.now().plusSeconds(20)));
        assertTrue(mail.labelsOf("1").isEmpty());
        cycle();
        assertEquals(1, API.requests.size(), "not due yet");
        jdbc.update("update mail_bridge.mail_message set next_attempt_at = now() - interval '1 second'");
        cycle();
        assertEquals(State.COMPLETED, only().getState());
    }

    @Test
    void deadLetterAfterEightAttempts() {
        for (int i = 0; i < 9; i++) {
            API.reply(500, "");
        }
        mail.add("1", SUBJECT);
        for (int i = 0; i < 10; i++) {
            cycle();
            jdbc.update("update mail_bridge.mail_message set next_attempt_at = now() - interval '1 second' where state = 'RETRY_PENDING'");
        }
        assertEquals(8, API.requests.size());
        assertEquals(State.DEAD_LETTER, only().getState());
        assertTrue(mail.labelsOf("1").contains("approval-error"));
    }

    @Test
    void successFalseIsNotRetriedAndGetsErrorLabel() {
        API.reply(200, "{\"success\":\"false\",\"message\":\"already decided\"}");
        mail.add("1", SUBJECT);
        cycle();
        cycle();
        assertEquals(1, API.requests.size());
        assertEquals(State.BUSINESS_REJECTED, only().getState());
        assertEquals("already decided", only().getReason());
        assertEquals(java.util.Set.of("approval-error"), mail.labelsOf("1"));
    }

    @Test
    void parseFailureGetsErrorLabelAndIsNotSent() {
        mail.add("1", "Lunch?");
        cycle();
        assertEquals(0, API.requests.size());
        assertEquals(State.PARSE_FAILED, only().getState());
        assertTrue(mail.labelsOf("1").contains("approval-error"));
    }

    @Test
    void labelFailureRetriesLabelWithoutResend() {
        mail.labelFails = true;
        mail.add("1", SUBJECT);
        cycle();
        assertTrue(only().getLabelPending());
        mail.labelFails = false;
        cycle();
        assertEquals(1, API.requests.size());
        assertTrue(mail.labelsOf("1").contains("approval-processed"));
        assertFalse(only().getLabelPending());
    }

    @Test
    void oneBadMailDoesNotStopThePoll() {
        mail.add("1", SUBJECT);
        mail.add("2", SUBJECT);
        mail.unreadable.add("1");
        cycle();
        assertEquals("2", only().getSourceId());
        assertEquals(State.COMPLETED, only().getState());
    }

    @Test
    void listingFailureDoesNotThrowOrCountAsSuccess() {
        Instant before = poller.lastSuccess();
        mail.listFails = true;
        assertDoesNotThrow(poller::poll);
        assertEquals(before, poller.lastSuccess());
    }

    @Test
    void crashAfterSendIsHeldNotResent() {
        mail.add("1", SUBJECT);
        poller.poll();
        store.claimNext("dead-worker", Instant.now()).orElseThrow();
        jdbc.update("update mail_bridge.mail_message set lease_until = now() - interval '1 second'");
        cycle();
        assertEquals(0, API.requests.size());
        assertEquals(State.DEAD_LETTER, only().getState());
    }

    @Test
    void saveFailureAfterSendIsNotResent() {
        jdbc.execute("""
                create or replace function mail_bridge.fail_completed() returns trigger language plpgsql as
                $$ begin if new.state = 'COMPLETED' then raise exception 'db down'; end if; return new; end $$""");
        jdbc.execute("create trigger fail_completed before update on mail_bridge.mail_message "
                + "for each row execute function mail_bridge.fail_completed()");
        try {
            mail.add("1", SUBJECT);
            assertDoesNotThrow(this::cycle);
            assertEquals(State.SENDING, only().getState());
        } finally {
            jdbc.execute("drop trigger fail_completed on mail_bridge.mail_message");
        }
        jdbc.update("update mail_bridge.mail_message set lease_until = now() - interval '1 second'");
        cycle();
        assertEquals(1, API.requests.size());
        assertEquals(State.DEAD_LETTER, only().getState());
    }
}
