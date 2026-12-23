package app.mailbridge.source;

import java.io.IOException;
import java.util.List;

/** A service mailbox. Gmail today; Graph or IMAP can implement the same four operations. */
public interface MailSource {

    /** Ids of mails that carry neither the processed nor the error label. */
    List<String> listCandidates() throws IOException;

    /** The mail as raw MIME. */
    byte[] fetchRaw(String sourceId) throws IOException;

    void addLabel(String sourceId, String label) throws IOException;

    void removeLabel(String sourceId, String label) throws IOException;
}
