package app.approval.mail;

import java.io.IOException;

/** The mail no longer exists, so trying again cannot help. */
public class MailGone extends IOException {
    public MailGone(String sourceId) {
        super("Mail " + sourceId + " no longer exists");
    }
}
