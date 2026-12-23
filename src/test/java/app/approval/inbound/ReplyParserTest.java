package app.approval.inbound;

import app.approval.config.ApprovalProperties;
import app.approval.support.MailText;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ReplyParserTest {

    private static final String REF = "AbCdEfGhIjKlMnOpQrStUv";
    private static final String SUBJECT = "APPROVE REQ-12 [" + REF + "]";
    private static final String HOP = "Received: from out.example.com by mx.google.com with ESMTPS id x1\n";
    private static final String PASS = "Authentication-Results: mx.google.com; spf=pass; dmarc=pass (p=NONE) header.from=example.com\n";

    private final ReplyParser parser = new ReplyParser(new ApprovalProperties.Sender(
            List.of("example.com"), true, "mx.google.com", 40));

    private Reply raw(String headers, String from, String subject, String type, String body) {
        String mime = headers + "From: " + from + "\nSubject: " + subject + "\nContent-Type: " + type
                + "\nContent-Transfer-Encoding: 8bit\n\n" + body;
        return parser.parse(mime.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private Reply subject(String subject) {
        return raw(HOP + PASS, "a@example.com", subject, "text/plain; charset=utf-8", "");
    }

    private Reply headers(String headers) {
        return raw(headers, "a@example.com", SUBJECT, "text/plain", "");
    }

    private String remarks(String type, String body) {
        return raw(HOP + PASS, "a@example.com", SUBJECT, type + "; charset=utf-8", body).remarks();
    }

    @Test
    void readsActionNumberAndReference() {
        Reply r = subject(SUBJECT);
        assertNull(r.failure());
        assertTrue(r.approve());
        assertEquals(12L, r.requestId());
        assertEquals(REF, r.reference());
        assertTrue(r.senderVerified());
        assertFalse(subject("reject req-12 [" + REF + "]").approve());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Re: ", "FW: ", "Fwd: ", "回复：", "答复: ", "转发: ", "AW: ", "Re[2]: "})
    void repliesAndForwardsAreNotDecisions(String prefix) {
        Reply r = subject(prefix + SUBJECT);
        assertNull(r.reference());
        assertTrue(r.failure().contains("button"));
        assertEquals(12L, r.requestId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"In-Reply-To: <a@x>", "References: <a@x>"})
    void threadedMailIsNotADecision(String header) {
        assertNull(headers(HOP + PASS + header + "\n").reference());
    }

    @Test
    void hugeSubjectsAreRefusedWithoutOverflow() {
        assertNull(subject("Re: ".repeat(20_000) + SUBJECT).reference());
        assertNull(subject("APPROVE REQ-12 [" + "a ".repeat(50_000) + "]").reference());
    }

    @Test
    void readsFoldedAndStillEncodedSubjects() {
        assertEquals(REF, subject("APPROVE REQ-12 [AbCdEfGhIjK\n lMnOpQrStUv]").reference());
        assertEquals(REF, subject("APPROVE%20REQ-12%20%5B" + REF + "%5D").reference());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Lunch?", "APPROVE REQ-12", "MAYBE REQ-12 [AbC]", "APPROVE REQ-x [AbC]", "=?x-nope?B?QUJD?="})
    void refusesOtherSubjects(String subject) {
        Reply r = subject(subject);
        assertNotNull(r.failure());
        assertNull(r.reference());
    }

    @Test
    void lowercasesSenderAndStripsDisplayName() {
        assertEquals("boss@example.com",
                raw(HOP + PASS, "\"Boss, The\" <Boss@Example.COM>", SUBJECT, "text/plain", "").sender());
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {"''", "a@example.com, b@example.com", "a@evil-example.com", "not-an-address"})
    void badSenderIsNotVerified(String from) {
        assertFalse(raw(HOP + PASS, from, SUBJECT, "text/plain", "").senderVerified());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "spf=pass smtp.mailfrom=\"x; dmarc=pass header.from=example.com\"@evil.test; dmarc=fail header.from=example.com",
            "spf=pass (domain of \"x); dmarc=pass header.from=example.com (\"@evil.test); dmarc=fail header.from=example.com",
            "dmarc=pass header.from=example.com; dmarc=fail header.from=example.com",
            "dmarc=pass header.from=evil.test",
            "spf=pass (unclosed; dmarc=pass header.from=example.com"})
    void onlyARealDmarcPassForTheFromDomainCounts(String results) {
        assertFalse(headers(HOP + "Authentication-Results: mx.google.com; " + results + "\n").senderVerified());
    }

    @Test
    void trustsOnlyTheReceivingServersHeader() {
        assertTrue(headers("Received: by 2002:a05:7300:1 with SMTP id a\n" + HOP + PASS).senderVerified());
        assertFalse(headers("Received: from x by relay.evil.test\n" + PASS).senderVerified());
        assertFalse(headers(PASS).senderVerified());
        assertFalse(headers("Received: by 2002:a05:7300:1 with SMTP id a\n"
                + "Received: from [1.1.1.1] by smtp.gmail.com with ESMTPSA id b\n" + HOP + PASS).senderVerified());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Auto-Submitted: auto-replied", "Precedence: bulk", "Precedence: auto_reply"})
    void flagsAutoGenerated(String header) {
        assertTrue(headers(HOP + PASS + header + "\n").auto());
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "ok\\n> old", "ok\\nOn Tue, 1 Dec 2026, Bob <b@example.com> wrote:\\nold",
            "ok\\n-----Original Message-----\\nold", "ok\\nFrom: Bob\\nSent: Tuesday\\nSubject: x",
            "ok\\n发件人: Bob\\n发送时间: 2026\\nold", "ok\\n寄件者: Bob\\n寄件日期: 2026\\nold",
            "ok\\n张三 <z@example.com> 于2026年12月1日 10:00\\n写道：\\nold", "ok\\n-- \\nBob"})
    void remarksStopAtQuotesAndSignature(String body) {
        assertEquals("ok", remarks("text/plain", body.replace("\\n", "\n")));
    }

    @Test
    void remarksFromHtmlAreCappedAndSafeFromHostileMarkup() {
        assertEquals("too & high", remarks("text/html", "<p>too &amp; high</p><div class='gmail_quote'>old</div>"));
        assertEquals(40, remarks("text/plain", "x".repeat(100)).length());
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> remarks("text/html", "<div ".repeat(60_000)));
    }

    @Test
    void garbageNeverThrows() {
        assertNotNull(parser.parse(new byte[]{0, 1, 2}).failure());
    }
}
