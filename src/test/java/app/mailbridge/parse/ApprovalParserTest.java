package app.mailbridge.parse;

import app.mailbridge.config.BridgeProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ApprovalParserTest {

    private static final String AUTH = """
            Received: from out.example.com by mx.google.com with ESMTPS id x1
            Received-SPF: pass
            Authentication-Results: mx.google.com; spf=pass; dmarc=pass header.from=example.com
            """;

    private static final Map<String, String> ACTIONS = Map.of("APPROVE", "APPROVE", "A", "APPROVE", "REJECT", "REJECT");

    private final ApprovalParser parser = new ApprovalParser(new BridgeProperties.Parser(
            List.of("example.com"), true, "mx.google.com", 40,
            List.of(new BridgeProperties.Rule("stm", "(?i)^STM\\s*\\|\\s*EDIT VALUE\\s*\\|\\s*(?<docNo>[^|]+?)\\s*\\|\\s*(?<action>[A-Z]+)$",
                            "STM", "EDIT VALUE", ACTIONS, null, "Ref:\\s*(\\S+)"),
                    new BridgeProperties.Rule("ref", "(?i)^ACME\\s+PO\\s*\\|\\s*(?<docNo>[^|]+?)\\s*\\|\\s*(?<action>[A-Z]+)$",
                            "ACME", "PO", ACTIONS, "fixed-info", null))));

    private ParseResult parse(String headers, String from, String subject, String contentType, String body) {
        String mime = headers + "From: " + from + "\nSubject: " + subject
                + "\nMessage-ID: <id1@example.com>\nMIME-Version: 1.0\nContent-Type: " + contentType
                + "\nContent-Transfer-Encoding: 8bit\n\n" + body;
        return parser.parse(mime.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private ParseResult subject(String subject) {
        return parse(AUTH, "a@example.com", subject, "text/plain; charset=utf-8", "");
    }

    private String remarks(String body) {
        return parse(AUTH, "a@example.com", "STM|EDIT VALUE|D1|APPROVE", "text/plain; charset=utf-8", body)
                .approval().remarks();
    }

    private static final String SUBJECT = "STM|EDIT VALUE|EV-001|APPROVE";

    @Test
    void parsesStmPipeSubject() {
        Approval a = subject(SUBJECT).approval();
        assertEquals("STM", a.applicationName());
        assertEquals("EDIT VALUE", a.category());
        assertEquals("EV-001", a.documentNo());
        assertEquals("APPROVE", a.action());
        assertEquals("a@example.com", a.senderAddress());
    }

    @Test
    void parsesReferencePattern() {
        Approval a = subject("ACME PO | 4500012 | REJECT").approval();
        assertEquals("4500012", a.documentNo());
        assertEquals("REJECT", a.action());
        assertEquals("fixed-info", a.additionalInfo());
    }

    @Test
    void stripsRepeatedPrefixes() {
        assertEquals("EV-001", subject("Re: FW: Fwd:  " + SUBJECT).approval().documentNo());
    }

    @Test
    void trimsAroundDelimiters() {
        assertEquals("EV-001", subject("  STM | EDIT VALUE |  EV-001  |  approve ").approval().documentNo());
    }

    @Test
    void mapsShortAction() {
        assertEquals("APPROVE", subject("STM|EDIT VALUE|EV-001|a").approval().action());
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {"Lunch on Friday", "STM|EDIT VALUE|EV-001|MAYBE", "STM|EDIT VALUE||APPROVE", "''"})
    void failsUnknownSubjectOrAction(String subject) {
        ParseResult r = subject(subject);
        assertNull(r.approval());
        assertNotNull(r.failure());
    }

    @Test
    void passesCommaSeparatedDocs() {
        assertEquals("A1,A2", subject("STM|EDIT VALUE|A1,A2|APPROVE").approval().documentNo());
    }

    @Test
    void decodesEncodedSubject() {
        // "STM|EDIT VALUE|单-1|APPROVE" as an RFC 2047 encoded word
        String encoded = "=?UTF-8?B?" + java.util.Base64.getEncoder()
                .encodeToString("STM|EDIT VALUE|单-1|APPROVE".getBytes(StandardCharsets.UTF_8)) + "?=";
        assertEquals("单-1", subject(encoded).approval().documentNo());
    }

    @Test
    void lowercasesAndStripsDisplayName() {
        ParseResult r = parse(AUTH, "\"Boss, The\" <Boss@Example.COM>", SUBJECT, "text/plain", "");
        assertEquals("boss@example.com", r.approval().senderAddress());
        assertEquals("<id1@example.com>", r.rfcMessageId());
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {"''", "a@example.com, b@example.com", "a@evil-example.com", "a@example.com.evil.test", "not-an-address"})
    void failsBadSender(String from) {
        assertNull(parse(AUTH, from, SUBJECT, "text/plain", "").approval());
    }

    @Test
    void failsTwoFromHeaders() {
        assertNull(parse(AUTH + "From: b@example.com\n", "a@example.com", SUBJECT, "text/plain", "").approval());
    }

    @Test
    void failsWithoutDmarcPass() {
        assertNull(parse(AUTH.replace("dmarc=pass", "dmarc=fail"), "a@example.com", SUBJECT, "text/plain", "").approval());
    }

    @Test
    void ignoresSenderWrittenAuthHeader() {
        String headers = AUTH.replace("dmarc=pass", "dmarc=fail")
                + "Received: from evil by relay.evil.test\nAuthentication-Results: mx.google.com; dmarc=pass\n";
        assertNull(parse(headers, "a@example.com", SUBJECT, "text/plain", "").approval());
    }

    @Test
    void ignoresAuthHeaderWithNoGoogleReceived() {
        String headers = "Received: from x by relay.evil.test\nAuthentication-Results: mx.google.com; dmarc=pass\n";
        assertNull(parse(headers, "a@example.com", SUBJECT, "text/plain", "").approval());
        assertNull(parse("Authentication-Results: mx.google.com; dmarc=pass\n", "a@example.com", SUBJECT, "text/plain", "").approval());
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {"Auto-Submitted: auto-replied", "Precedence: bulk", "Precedence: auto_reply"})
    void failsAutoGenerated(String header) {
        assertNull(parse(AUTH + header + "\n", "a@example.com", SUBJECT, "text/plain", "").approval());
    }

    @Test
    void failureStillRecordsSenderAndSubject() {
        ParseResult r = subject("Lunch");
        assertEquals("a@example.com", r.sender());
        assertEquals("Lunch", r.subject());
    }

    @Test
    void takesPlainPart() {
        String body = "--b\nContent-Type: text/plain; charset=utf-8\n\nlooks good\n--b\nContent-Type: text/html\n\n<p>html</p>\n--b--\n";
        assertEquals("looks good", parse(AUTH, "a@example.com", SUBJECT, "multipart/alternative; boundary=b", body)
                .approval().remarks());
    }

    @Test
    void convertsHtmlOnly() {
        String html = "<html><head><style>p{}</style></head><body><p>too &amp; high</p><blockquote>old</blockquote></body></html>";
        assertEquals("too & high", parse(AUTH, "a@example.com", SUBJECT, "text/html; charset=utf-8", html)
                .approval().remarks());
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "ok\\n> old text",
            "ok\\n\\nOn Tue, 1 Dec 2026, Bob <b@example.com> wrote:\\nold",
            "ok\\nOn Tue, 1 Dec 2026, Bob\\n<b@example.com> wrote:\\nold",
            "ok\\n-----Original Message-----\\nold",
            "ok\\n________________________________\\nFrom: Bob\\nSent: Tuesday\\nSubject: x",
            "ok\\nFrom: Bob <b@example.com>\\nSent: Tuesday\\nTo: me",
            "ok\\n发件人: Bob\\n发送时间: 2026\\n主题: x",
            "ok\\n在 2026年12月1日，Bob 写道：\\nold",
            "ok\\n-- \\nBob, Director"})
    void cutsQuotesAndSignature(String body) {
        assertEquals("ok", remarks(body.replace("\\n", "\n")));
    }

    @Test
    void keepsAnOrdinaryFromSentence() {
        assertEquals("From: the team, fine", remarks("From: the team, fine"));
    }

    @Test
    void capsLength() {
        assertEquals(40, remarks("x".repeat(100)).length());
    }

    @Test
    void emptyBodyGivesEmptyRemarks() {
        assertEquals("", remarks(""));
    }

    @Test
    void additionalInfoFromRegex() {
        Approval a = parse(AUTH, "a@example.com", SUBJECT, "text/plain", "Ref: AB12\nfine").approval();
        assertEquals("AB12", a.additionalInfo());
    }

    @Test
    void garbageNeverThrows() {
        assertNotNull(parser.parse(new byte[]{0, 1, 2, 3}).failure());
    }
}
