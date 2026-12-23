package app.approval.mail;

import java.io.IOException;

public interface MailSender {
    void send(byte[] rawMime) throws IOException;
}
