package app.approval.mail;

import app.approval.config.ApprovalProperties;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.Properties;

/** Sends what is due in the outbox. Delivery is at least once: a crash can repeat a mail. */
@Slf4j
@Component
public class OutboxJob {

    private final OutboxMapper outbox;
    private final MailSender sender;
    private final ApprovalProperties.Outbox config;
    private final Backoff backoff;
    private final String mailbox;

    OutboxJob(OutboxMapper outbox, MailSender sender, ApprovalProperties properties) {
        this.outbox = outbox;
        this.sender = sender;
        this.config = properties.outbox();
        this.backoff = new Backoff(config.baseBackoff(), config.maxBackoff());
        this.mailbox = properties.mail().mailbox();
    }

    public void run() {
        outbox.recover(Instant.now(), config.maxAttempts());
        OutboxMail mail;
        while ((mail = outbox.claim(Instant.now(), Instant.now().plus(config.lease()))) != null) {
            try {
                sender.send(mime(mail));
                outbox.sent(mail.getId());
            } catch (IOException | MessagingException | RuntimeException e) {
                boolean givingUp = mail.getAttempts() >= config.maxAttempts();
                log.warn("Cannot send mail {} (attempt {}): {}", mail.getId(), mail.getAttempts(), e.getClass().getSimpleName());
                outbox.failed(mail.getId(), givingUp ? "FAILED" : "PENDING",
                        Instant.now().plus(backoff.delay(mail.getAttempts(), null)));
            }
        }
    }

    private byte[] mime(OutboxMail mail) throws MessagingException, IOException {
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
        message.setFrom(new InternetAddress(mailbox));
        message.setRecipient(Message.RecipientType.TO, new InternetAddress(mail.getRecipient()));
        message.setSubject(mail.getSubject(), "UTF-8");
        message.setHeader("Auto-Submitted", "auto-generated");
        MimeMultipart body = new MimeMultipart("alternative");
        MimeBodyPart text = new MimeBodyPart();
        text.setText(mail.getBodyText(), "UTF-8");
        body.addBodyPart(text);
        MimeBodyPart html = new MimeBodyPart();
        html.setText(mail.getBodyHtml(), "UTF-8", "html");
        body.addBodyPart(html);
        message.setContent(body);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        message.writeTo(out);
        return out.toByteArray();
    }
}
