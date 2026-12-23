package app.approval.inbound;

import app.approval.directory.DirectoryService;
import app.approval.directory.RuleSpec;
import app.approval.mail.OutboxJob;
import app.approval.request.NewRequest;
import app.approval.request.Request;
import app.approval.request.RequestService;
import app.approval.request.RequestState;
import app.approval.support.MailText;
import app.approval.support.PostgresTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@AutoConfigureMockMvc
class ReplyFlowTest extends PostgresTest {

    @Autowired
    RequestService requests;
    @Autowired
    DirectoryService directory;
    @Autowired
    OutboxJob outbox;
    @Autowired
    InboundPoller poller;
    @Autowired
    Labeller labeller;
    @Autowired
    MockMvc mvc;

    private Request request;
    private byte[] toOne;

    @BeforeEach
    void setUp() {
        for (String n : new String[]{"req", "one", "two", "boss", "other"}) {
            directory.createUser(n + "@example.com", n, false);
        }
        directory.createType("PO", "Purchase order");
        directory.createRule(new RuleSpec("PO", null, null, null,
                List.of(List.of("one@example.com", "two@example.com"), List.of("boss@example.com"))));
        request = requests.submit(new NewRequest("PO", "Laptops", "", null, null, "req@example.com", null, null)).request();
        outbox.run();
        toOne = mail.sent.stream().filter(m -> MailText.to(m).equals("one@example.com")).findFirst().orElseThrow();
        mail.sent.clear();
    }

    private void receive(String id, byte[] raw) {
        mail.mails.put(id, raw);
        poller.poll();
        outbox.run();
        labeller.apply();
    }

    private void reply(String id, String from, String action, String body) {
        receive(id, MailText.reply(from, MailText.linkSubject(toOne, action), body));
    }

    private RequestState state() {
        return requests.find(request.getId()).orElseThrow().getState();
    }

    private String reason(String sourceId) {
        return jdbc.queryForObject("select reason from approval.inbound where source_id = ?", String.class, sourceId);
    }

    private List<String> answeredTo() {
        return mail.sent.stream().filter(m -> MailText.subject(m).startsWith("Your reply was not applied"))
                .map(MailText::to).toList();
    }

    @Test
    void approveByReplyOpensNextLevelAndRecordsRemarks() {
        reply("1", "one@example.com", "APPROVE", "looks good\n> old");
        assertEquals("boss@example.com", MailText.to(mail.sent.getFirst()));
        assertEquals("looks good", requests.history(request.getId()).get(1).getRemarks());
        assertEquals(Set.of("approval-processed"), mail.labelsOf("1"));
    }

    @Test
    void rejectByReplyTellsTheRequester() {
        reply("1", "one@example.com", "REJECT", "too dear");
        assertEquals(RequestState.REJECTED, state());
        byte[] result = mail.sent.getFirst();
        assertEquals("req@example.com", MailText.to(result));
        assertTrue(MailText.part(result, "text/plain").contains("too dear"));
    }

    @Test
    void sameMailTwiceAppliesOnce() {
        reply("1", "one@example.com", "APPROVE", "");
        poller.poll();
        poller.poll();
        assertEquals(2, requests.history(request.getId()).size());
    }

    @Test
    void referenceUsedByAnotherUserIsRefusedAndAnswered() {
        reply("1", "other@example.com", "APPROVE", "");
        assertEquals(RequestState.PENDING, state());
        assertEquals(List.of("other@example.com"), answeredTo());
        assertEquals(Set.of("approval-error"), mail.labelsOf("1"));
    }

    @Test
    void secondApproverIsToldItWasDecided() {
        reply("1", "one@example.com", "APPROVE", "");
        mail.sent.clear();
        reply("2", "one@example.com", "REJECT", "");
        assertEquals(List.of("one@example.com"), answeredTo());
        assertTrue(reason("2").contains("already"));
    }

    @Test
    void numberThatDoesNotMatchTheReferenceIsRefused() {
        receive("1", MailText.reply("one@example.com",
                MailText.linkSubject(toOne, "APPROVE").replace("REQ-1 ", "REQ-9 "), ""));
        assertEquals(RequestState.PENDING, state());
        assertEquals(1, requests.history(request.getId()).size());
    }

    @Test
    void unverifiedSenderIsRefusedSilentlyAndListed() throws Exception {
        String forged = new String(MailText.reply("one@example.com", MailText.linkSubject(toOne, "APPROVE"), ""),
                StandardCharsets.UTF_8).replace("dmarc=pass", "dmarc=fail");
        receive("1", forged.getBytes(StandardCharsets.UTF_8));
        assertEquals(RequestState.PENDING, state());
        assertTrue(mail.sent.isEmpty());
        mvc.perform(get("/admin/inbound").param("state", "REFUSED").header("Authorization", "Bearer admin-token"))
                .andExpect(jsonPath("$[0].unverified").value(true));
    }

    @Test
    void unknownSenderAndAutoReplyGetNoAnswer() {
        reply("1", "stranger@example.com", "APPROVE", "");
        String auto = "Auto-Submitted: auto-replied\r\n" + new String(
                MailText.reply("one@example.com", "Out of office", ""), StandardCharsets.UTF_8);
        receive("2", auto.getBytes(StandardCharsets.UTF_8));
        assertTrue(mail.sent.isEmpty());
        assertEquals(RequestState.PENDING, state());
    }

    @Test
    void unreadableSubjectAndDeactivatedApproverAreAnswered() {
        receive("1", MailText.reply("one@example.com", "Lunch?", ""));
        assertEquals(List.of("one@example.com"), answeredTo());
        mail.sent.clear();
        directory.deactivate(directory.findUser("one@example.com").orElseThrow().getId());
        reply("2", "one@example.com", "APPROVE", "");
        assertEquals(RequestState.PENDING, state());
        assertEquals(List.of("one@example.com"), answeredTo());
    }

    @Test
    void failureBeforeCommitReappliesOnce() {
        jdbc.execute("""
                create or replace function approval.fail_inbound() returns trigger language plpgsql as
                $$ begin if new.state = 'APPLIED' then raise exception 'db down'; end if; return new; end $$""");
        jdbc.execute("create trigger fail_inbound before update on approval.inbound for each row execute function approval.fail_inbound()");
        try {
            reply("1", "one@example.com", "APPROVE", "");
            assertEquals(1, requests.history(request.getId()).size());
        } finally {
            jdbc.execute("drop trigger fail_inbound on approval.inbound");
        }
        poller.poll();
        assertEquals(2, requests.history(request.getId()).size());
    }

    @Test
    void oneUnreadableMailDoesNotBlockOthersAndIsRecordedAfterTenPolls() {
        mail.mails.put("bad", new byte[0]);
        mail.gone.add("bad");
        reply("1", "one@example.com", "APPROVE", "");
        assertEquals(2, requests.history(request.getId()).size());
        for (int i = 0; i < 9; i++) {
            poller.poll();
        }
        assertTrue(reason("bad").contains("could not be read"));
    }

    @Test
    void approversOwnReplyAllDoesNotApprove() {
        receive("1", MailText.reply("one@example.com", "Re: " + MailText.linkSubject(toOne, "APPROVE"),
                "No, do not approve this yet"));
        assertEquals(1, requests.history(request.getId()).size());
        assertTrue(MailText.part(mail.sent.getFirst(), "text/plain").contains("REQ-1"), "the answer names the request");
    }

    @Test
    void storedSubjectsHoldNoReference() {
        String subject = MailText.linkSubject(toOne, "APPROVE");
        String reference = subject.substring(subject.indexOf('[') + 1, subject.indexOf(']'));
        receive("1", MailText.reply("other@example.com", subject, ""));
        receive("2", MailText.reply("one@example.com", subject.replace(" [", "%20%5B").replace("]", "%5D"), ""));
        for (String stored : jdbc.queryForList("select subject from approval.inbound", String.class)) {
            assertFalse(stored.contains(reference), stored);
        }
    }

    @Test
    void transientFetchFailureIsRetriedForeverAndShowsAsUnhealthy() throws InterruptedException {
        mail.mails.put("1", MailText.reply("one@example.com", MailText.linkSubject(toOne, "APPROVE"), ""));
        mail.unreadable.add("1");
        var before = poller.lastSuccess();
        Thread.sleep(5);
        for (int i = 0; i < 25; i++) {
            poller.poll();
        }
        assertEquals(before, poller.lastSuccess());
        assertEquals(0, jdbc.queryForObject("select count(*) from approval.inbound", Integer.class));
        mail.unreadable.clear();
        poller.poll();
        assertEquals(2, requests.history(request.getId()).size());
    }

    @Test
    void labelFailureIsRetried() {
        mail.labelFails = true;
        reply("1", "one@example.com", "APPROVE", "");
        mail.labelFails = false;
        labeller.apply();
        assertEquals(Set.of("approval-processed"), mail.labelsOf("1"));
    }
}
