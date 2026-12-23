package app.approval.support;

import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;

import java.io.ByteArrayInputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads mails the application sent, and writes the replies an approver's mail client would. */
public final class MailText {

    private MailText() {
    }

    public static MimeMessage parse(byte[] raw) {
        try {
            return new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String to(byte[] raw) {
        try {
            return parse(raw).getRecipients(MimeMessage.RecipientType.TO)[0].toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String subject(byte[] raw) {
        try {
            return parse(raw).getSubject();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String part(byte[] raw, String type) {
        try {
            return find(parse(raw), type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String find(Part part, String type) throws Exception {
        if (part.getContent() instanceof MimeMultipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) {
                String found = find(multipart.getBodyPart(i), type);
                if (found != null) {
                    return found;
                }
            }
            return null;
        }
        return part.isMimeType(type) ? (String) part.getContent() : null;
    }

    /** The subject behind the Approve or Reject link of a sent mail. */
    public static String linkSubject(byte[] raw, String action) {
        Matcher m = Pattern.compile("mailto:[^\\s\"?]+\\?subject=(" + action + "[^\\s\"&]+)").matcher(part(raw, "text/plain"));
        if (!m.find()) {
            throw new IllegalStateException("no " + action + " link");
        }
        return URLDecoder.decode(m.group(1), StandardCharsets.UTF_8);
    }

    /** A reply as it reaches the mailbox, with the trace the receiving server adds. */
    public static byte[] reply(String from, String subject, String body) {
        return ("""
                Received: from out.example.com by mx.google.com with ESMTPS id x1
                Authentication-Results: mx.google.com; spf=pass; dmarc=pass (p=NONE) header.from=%s
                From: %s
                Subject: %s
                Content-Type: text/plain; charset=utf-8
                Content-Transfer-Encoding: 8bit

                %s""".formatted(from.substring(from.indexOf('@') + 1), from, subject, body))
                .replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8);
    }
}
