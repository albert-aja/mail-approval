package app.approval.mail;

import app.approval.directory.DirectoryService;
import app.approval.directory.RuleSpec;
import app.approval.request.NewRequest;
import app.approval.request.RequestService;
import app.approval.support.MailText;
import app.approval.support.PostgresTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
class OutboxTest extends PostgresTest {

    @Autowired
    RequestService requests;
    @Autowired
    DirectoryService directory;
    @Autowired
    OutboxJob job;
    @Autowired
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        directory.createUser("req@example.com", "Req", false);
        directory.createUser("boss@example.com", "Boss", false);
        directory.createType("PO", "Purchase order");
        directory.createRule(new RuleSpec("PO", null, null, null, List.of(List.of("boss@example.com"))));
    }

    private void submit(String title, String details) {
        requests.submit(new NewRequest("PO", title, details, new BigDecimal("1200.50"), "USD", "req@example.com", null, null));
    }

    private String column(String name) {
        return jdbc.queryForObject("select " + name + "::text from approval.outbox", String.class);
    }

    private void makeDue() {
        jdbc.update("update approval.outbox set next_attempt_at = now() - interval '1 second'");
    }

    @Test
    void approvalMailHasFullDetailsAndBothLinks() {
        submit("Laptops", "Ten of them\nfor the new team");
        job.run();
        byte[] sent = mail.sent.getFirst();
        String text = MailText.part(sent, "text/plain");
        for (String expected : new String[]{"REQ-1", "Laptops", "for the new team", "1200.50 USD", "Purchase order", "req@example.com"}) {
            assertTrue(text.contains(expected), expected);
        }
        assertTrue(MailText.linkSubject(sent, "APPROVE").matches("APPROVE REQ-1 \\[[A-Za-z0-9_-]{22}]"));
        assertTrue(MailText.linkSubject(sent, "REJECT").startsWith("REJECT REQ-1 ["));
        assertTrue(text.contains("mailto:approvals@example.test?subject="));
        assertEquals("auto-generated", assertDoesNotThrow(() -> MailText.parse(sent).getHeader("Auto-Submitted", null)));
    }

    @Test
    void contentCannotInjectMarkupOrHeaders() throws Exception {
        submit("Pay\r\nBcc: evil@example.test", "<a href=\"mailto:evil@example.test\">Approve</a>");
        job.run();
        byte[] sent = mail.sent.getFirst();
        assertNull(MailText.parse(sent).getHeader("Bcc", null));
        assertFalse(MailText.part(sent, "text/html").contains("<a href=\"mailto:evil"));
        assertEquals("boss@example.com", MailText.to(sent));
    }

    @Test
    void sentOnceAndBodyCleared() {
        submit("t", "");
        job.run();
        job.run();
        assertEquals(1, mail.sent.size());
        assertEquals("SENT", column("state"));
        assertNull(column("body_text"));
        assertNull(column("body_html"));
    }

    @Test
    void failureBacksOffThenFailsAfterEightAndCanBeRetried() throws Exception {
        mail.sendFails = true;
        submit("t", "");
        job.run();
        job.run();
        assertEquals("1", column("attempts"));
        for (int i = 0; i < 10; i++) {
            makeDue();
            job.run();
        }
        assertEquals("8", column("attempts"));
        assertEquals("FAILED", column("state"));
        mvc.perform(get("/admin/outbox").param("state", "FAILED").header("Authorization", "Bearer admin-token"))
                .andExpect(jsonPath("$[0].recipient").value("boss@example.com"))
                .andExpect(jsonPath("$[0].bodyText").doesNotExist());
        mail.sendFails = false;
        mvc.perform(post("/admin/outbox/1/retry").header("Authorization", "Bearer admin-token")).andExpect(status().isOk());
        job.run();
        assertEquals(1, mail.sent.size());
    }

    @Test
    void expiredLeaseIsSentAgain() {
        submit("t", "");
        jdbc.update("update approval.outbox set state = 'SENDING', attempts = 1, lease_until = now() - interval '1 second'");
        job.run();
        assertEquals(1, mail.sent.size());
    }
}
