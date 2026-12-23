package app.mailbridge.parse;

import jakarta.mail.MessagingException;
import jakarta.mail.Part;
import jakarta.mail.internet.ContentType;
import jakarta.mail.internet.MimeMultipart;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** The text the sender typed: the body without quoted replies and signature. */
final class RemarksExtractor {

    private static final Pattern SEPARATOR = Pattern.compile(
            "(?i)^(-{2,}\\s*(original message|forwarded message|原始邮件|转发邮件)\\s*-{2,}.*|_{8,}|--)$");
    private static final Pattern HEADER_FROM = Pattern.compile("(?i)^\\*?(from|发件人|寄件者)\\*?\\s*[:：].*");
    private static final Pattern HEADER_NEXT = Pattern.compile(
            "(?i)^\\*?(sent|date|to|subject|发送时间|日期|收件人|主题|寄件日期|傳送時間|收件者|主旨)\\*?\\s*[:：].*");

    private static final int MAX_HTML = 200_000;

    private RemarksExtractor() {
    }

    static String body(Part message) throws MessagingException, IOException {
        String plain = find(message, "text/plain", 0);
        if (plain != null) {
            return plain;
        }
        String html = find(message, "text/html", 0);
        return html == null ? "" : htmlToText(html);
    }

    private static String find(Part part, String type, int depth) throws MessagingException, IOException {
        if (depth > 10 || Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition())) {
            return null;
        }
        if (part.isMimeType("multipart/*")) {
            MimeMultipart multipart = (MimeMultipart) part.getContent();
            for (int i = 0; i < multipart.getCount(); i++) {
                String found = find(multipart.getBodyPart(i), type, depth + 1);
                if (found != null) {
                    return found;
                }
            }
            return null;
        }
        if (!part.isMimeType(type)) {
            return null;
        }
        try (InputStream in = part.getInputStream()) {
            return new String(in.readAllBytes(), charset(part));
        }
    }

    private static Charset charset(Part part) {
        try {
            String name = new ContentType(part.getContentType()).getParameter("charset");
            return name == null ? StandardCharsets.UTF_8 : Charset.forName(name);
        } catch (Exception e) {
            return StandardCharsets.UTF_8;
        }
    }

    private static String htmlToText(String html) {
        // every pattern stops at the next "<" or runs to the end, so hostile markup cannot make it quadratic
        String text = html.substring(0, Math.min(html.length(), MAX_HTML))
                .replaceAll("(?s)<!--.*?(-->|\\z)", "")
                .replaceAll("(?is)<(style|script|head|title)\\b[^<>]*>.*?(</\\1\\s*>|\\z)", "")
                // everything from the first quoted block on is earlier mail
                .replaceAll("(?is)(<blockquote|<div\\b[^<>]*class=[\"']?gmail_quote|<div\\b[^<>]*id=[\"']?(divRplyFwdMsg|appendonsend)).*", "")
                .replaceAll("[\\r\\n]+", " ")
                .replaceAll("(?i)<br\\s*/?>|</(p|div|tr|li|h[1-6])>", "\n")
                .replaceAll("<[^<>]*>", "");
        return HtmlUtils.htmlUnescape(text).replace('\u00a0', ' ');
    }

    static String stripQuotes(String body) {
        String[] lines = body.replace('\u00a0', ' ').split("\\R", -1);
        List<String> kept = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            if (startsQuote(lines, i)) {
                if (lines[i].strip().matches(".*(写道|寫道)[:：]$|^wrote:$")) {
                    dropAttribution(kept);
                }
                break;
            }
            kept.add(lines[i].strip());
        }
        return String.join("\n", kept).strip();
    }

    /** Removes the name, address and date lines that a mail client wrapped above "wrote:". */
    private static void dropAttribution(List<String> kept) {
        for (int back = 1; back <= Math.min(3, kept.size()); back++) {
            String line = kept.get(kept.size() - back);
            if (line.contains("@") && (line.contains("于") || line.contains("於") || line.startsWith("在"))) {
                kept.subList(kept.size() - back, kept.size()).clear();
                return;
            }
        }
    }

    private static boolean startsQuote(String[] lines, int i) {
        String line = lines[i].strip();
        if (line.startsWith(">") || SEPARATOR.matcher(line).matches() || line.matches(".*(写道|寫道)[:：]$")) {
            return true;
        }
        if (line.startsWith("On ") || line.startsWith("At ")) {
            // "On <date>, <name> wrote:" is often wrapped onto the next lines
            for (int j = i; j < Math.min(i + 5, lines.length); j++) {
                if (lines[j].strip().endsWith("wrote:")) {
                    return true;
                }
            }
        }
        if (HEADER_FROM.matcher(line).matches()) {
            for (int j = i + 1; j < Math.min(i + 4, lines.length); j++) {
                if (HEADER_NEXT.matcher(lines[j].strip()).matches()) {
                    return true;
                }
            }
        }
        return false;
    }
}
