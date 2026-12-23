package app.mailbridge.parse;

import app.mailbridge.config.BridgeProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Cases found by the code review. */
class HardeningTest {

    private static final String HOP = "Received: from out.example.com by mx.google.com with ESMTPS id x1\n";
    private static final String PASS = "Authentication-Results: mx.google.com; spf=pass; dmarc=pass (p=NONE) header.from=example.com\n";
    private static final String SUBJECT = "STM|EDIT VALUE|D1|APPROVE";

    private final ApprovalParser parser = new ApprovalParser(new BridgeProperties.Parser(
            List.of("example.com"), true, "mx.google.com", 2000,
            List.of(new BridgeProperties.Rule("stm", "(?i)^STM\\s*\\|\\s*EDIT VALUE\\s*\\|\\s*(?<docNo>[^|]+?)\\s*\\|\\s*(?<action>[A-Z]+)$",
                    "STM", "EDIT VALUE", Map.of("APPROVE", "APPROVE"), null, null))));

    private ParseResult parse(String headers, String subject, String type, String body) {
        String mime = headers + "From: a@example.com\nSubject: " + subject + "\nContent-Type: " + type
                + "\nContent-Transfer-Encoding: 8bit\n\n" + body;
        return parser.parse(mime.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private ParseResult headers(String headers) {
        return parse(headers, SUBJECT, "text/plain", "");
    }

    private String remarks(String type, String body) {
        return parse(HOP + PASS, SUBJECT, type + "; charset=utf-8", body).approval().remarks();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "spf=pass smtp.mailfrom=\"x; dmarc=pass header.from=example.com\"@evil.test; dmarc=fail header.from=example.com",
            "spf=pass (domain of \"x); dmarc=pass header.from=example.com (\"@evil.test) smtp.mailfrom=e@evil.test; dmarc=fail header.from=example.com",
            "spf=pass (note; dmarc=pass header.from=example.com); dmarc=fail header.from=example.com",
            "dmarc=pass header.from=example.com; dmarc=fail header.from=example.com",
            "dmarc=pass header.from=evil.test",
            "dmarc=pass",
            "spf=pass (unclosed; dmarc=pass header.from=example.com"})
    void onlyARealDmarcPassForTheFromDomainCounts(String results) {
        assertNull(headers(HOP + "Authentication-Results: mx.google.com; " + results + "\n").approval());
    }

    @Test
    void acceptsGoogleInternalHopsAboveTheInboundHop() {
        assertNotNull(headers("Received: by 2002:a05:7300:1 with SMTP id a\n" + HOP + PASS).approval());
    }

    @Test
    void rejectsForgedHopBelowTheSendersOwnSubmission() {
        String forged = "Received: by 2002:a05:7300:1 with SMTP id a\n"
                + "Received: from [1.1.1.1] by smtp.gmail.com with ESMTPSA id b\n" + HOP + PASS;
        assertNull(headers(forged).approval());
    }

    @ParameterizedTest
    @ValueSource(strings = {"回复: ", "答复：", "转发: ", "回覆: ", "Re[2]: ", "AW: "})
    void stripsOtherReplyPrefixes(String prefix) {
        assertNotNull(parse(HOP + PASS, prefix + SUBJECT, "text/plain", "").approval());
    }

    @Test
    void readsRawUtf8Subject() {
        assertEquals("单-1", parse(HOP + PASS, "STM|EDIT VALUE|单-1|APPROVE", "text/plain", "").approval().documentNo());
    }

    @Test
    void refusesUndecodableSubject() {
        assertNull(parse(HOP + PASS, "STM|EDIT VALUE|=?x-nope?B?QUJD?=|APPROVE", "text/plain", "").approval());
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "ok\\n寄件者: Bob\\n寄件日期: 2026\\n收件者: me\\nold",
            "ok\\n寄件者: Bob\\n傳送時間: 2026\\n主旨: x\\nold",
            "ok\\n------------------\u00a0原始邮件\u00a0------------------\\nold",
            "ok\\nOn Tue, 1 Dec 2026\\nat 10:00, Bob Longname\\n<bob.longname@example.com>\\nwrote:\\nold",
            "ok\\n张三 <z@example.com> 于2026年12月1日周二 10:00\\n写道：\\nold",
            "ok\\nAt 2026-12-01 10:00:00, \"Bob\" <b@example.com> wrote:\\nold"})
    void cutsMoreQuoteStyles(String body) {
        assertEquals("ok", remarks("text/plain", body.replace("\\n", "\n")));
    }

    @Test
    void cutsSingleQuotedGmailQuote() {
        assertEquals("ok", remarks("text/html", "<div>ok</div><div class='gmail_quote'>old</div>"));
    }

    @Test
    void hostileHtmlIsHandledQuickly() {
        for (String unit : new String[]{"<div ", "<style>", "<!-- ", "<a "}) {
            assertTimeoutPreemptively(Duration.ofSeconds(5), () -> remarks("text/html", unit.repeat(60_000)), unit);
        }
    }
}
