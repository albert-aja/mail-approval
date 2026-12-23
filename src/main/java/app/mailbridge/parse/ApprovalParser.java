package app.mailbridge.parse;

import app.mailbridge.config.BridgeProperties;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Raw MIME bytes in, a payload or the reason there is none out. No I/O; never throws for bad input. */
@Component
public class ApprovalParser {

    private static final Pattern PREFIXES = Pattern.compile("(?i)^\\s*((re|fw|fwd|aw|回复|答复|回覆|转发|轉寄)(\\[\\d+])?\\s*[:：]\\s*)+");

    private record CompiledRule(Pattern subject, Pattern info, Map<String, String> actions, BridgeProperties.Rule rule) {
    }

    private final SenderVerifier verifier;
    private final List<CompiledRule> rules;
    private final int maxRemarks;

    public ApprovalParser(BridgeProperties.Parser config) {
        this.verifier = new SenderVerifier(config.allowedSenderDomains(), config.requireSenderAuth(), config.authServerId());
        this.maxRemarks = config.maxRemarksLength();
        this.rules = config.rules().stream().map(rule -> new CompiledRule(
                Pattern.compile(rule.subjectRegex()),
                rule.additionalInfoRegex() == null ? null : Pattern.compile(rule.additionalInfoRegex()),
                rule.actions().entrySet().stream().collect(Collectors.toMap(
                        e -> e.getKey().toUpperCase(Locale.ROOT), Map.Entry::getValue)),
                rule)).toList();
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ApprovalParser(BridgeProperties properties) {
        this(properties.parser());
    }

    public ParseResult parse(byte[] rawMime) {
        String messageId = null;
        String sender = null;
        String subject = null;
        try {
            Properties session = new Properties();
            session.setProperty("mail.mime.allowutf8", "true");
            MimeMessage message = new MimeMessage(Session.getInstance(session), new ByteArrayInputStream(rawMime));
            messageId = message.getMessageID();
            subject = message.getSubject();
            sender = verifier.address(message);
            if (sender == null) {
                return fail(messageId, null, subject, "From must be exactly one address");
            }
            String problem = verifier.problem(message, sender);
            if (problem != null) {
                return fail(messageId, sender, subject, problem);
            }
            return match(message, messageId, sender, subject);
        } catch (MessagingException | IOException | RuntimeException e) {
            return fail(messageId, sender, subject, "Unreadable mail: " + e.getClass().getSimpleName());
        }
    }

    private ParseResult match(MimeMessage message, String messageId, String sender, String subject)
            throws MessagingException, IOException {
        if (subject != null && isGarbled(subject)) {
            return fail(messageId, sender, subject, "Subject could not be decoded");
        }
        String cleaned = PREFIXES.matcher(subject == null ? "" : subject).replaceFirst("").strip();
        for (CompiledRule r : rules) {
            Matcher m = r.subject().matcher(cleaned);
            if (!m.matches()) {
                continue;
            }
            String documentNo = m.group("docNo").strip();
            String action = r.actions().get(m.group("action").strip().toUpperCase(Locale.ROOT));
            if (documentNo.isEmpty() || action == null) {
                return fail(messageId, sender, subject, documentNo.isEmpty() ? "Missing document number" : "Unknown action");
            }
            String text = RemarksExtractor.stripQuotes(RemarksExtractor.body(message));
            String remarks = text.length() > maxRemarks ? text.substring(0, maxRemarks) : text;
            return new ParseResult(messageId, sender, subject, new Approval(r.rule().applicationName(),
                    r.rule().category(), documentNo, action, additionalInfo(r, text), remarks, sender), null);
        }
        return fail(messageId, sender, subject, "Subject matches no configured pattern");
    }

    /** A document number taken from a half-decoded subject would be wrong, so such a subject is refused. */
    private static boolean isGarbled(String subject) {
        return subject.contains("=?") || subject.indexOf('\uFFFD') >= 0
                || subject.chars().anyMatch(c -> Character.isISOControl(c) && c != '\t' && c != '\r' && c != '\n');
    }

    private static String additionalInfo(CompiledRule r, String text) {
        if (r.info() != null) {
            Matcher m = r.info().matcher(text);
            if (m.find()) {
                return m.group(1);
            }
        }
        return r.rule().additionalInfo() == null ? "" : r.rule().additionalInfo();
    }

    private static ParseResult fail(String messageId, String sender, String subject, String reason) {
        return new ParseResult(messageId, sender, subject, null, reason);
    }
}
