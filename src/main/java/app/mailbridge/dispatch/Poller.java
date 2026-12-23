package app.mailbridge.dispatch;

import app.mailbridge.config.BridgeProperties;
import app.mailbridge.parse.ApprovalParser;
import app.mailbridge.parse.ParseResult;
import app.mailbridge.source.MailSource;
import app.mailbridge.store.MessageStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Copies new mails into the store. A mail that cannot be read is retried on the next poll. */
@Slf4j
@Component
public class Poller {

    private final MailSource source;
    private final ApprovalParser parser;
    private final MessageStore store;
    private final String mailbox;
    private static final int MAX_READ_FAILURES = 10;

    private final Map<String, Integer> readFailures = new ConcurrentHashMap<>();
    private volatile Instant lastSuccess = Instant.now();

    public Poller(MailSource source, ApprovalParser parser, MessageStore store, BridgeProperties properties) {
        this.source = source;
        this.parser = parser;
        this.store = store;
        this.mailbox = properties.mail().mailbox().toLowerCase(Locale.ROOT);
    }

    public void poll() {
        List<String> ids;
        try {
            ids = source.listCandidates();
        } catch (Exception e) {
            log.error("Cannot list the mailbox: {}", e.toString());
            return;
        }
        lastSuccess = Instant.now();
        for (String id : ids) {
            try {
                if (!store.exists(mailbox, id)) {
                    ingest(id);
                }
            } catch (Exception e) {
                log.warn("Cannot ingest mail {}: {}", id, e.getClass().getSimpleName());
            }
        }
    }

    /** A mail that stays unreadable is recorded as failed, so it cannot age out of the window unnoticed. */
    private void ingest(String id) {
        ParseResult result;
        try {
            result = parser.parse(source.fetchRaw(id));
        } catch (Exception | OutOfMemoryError | StackOverflowError e) {
            int failures = readFailures.merge(id, 1, Integer::sum);
            log.warn("Cannot read mail {} (attempt {}): {}", id, failures, e.getClass().getSimpleName());
            if (failures < MAX_READ_FAILURES) {
                return;
            }
            result = new ParseResult(null, null, null, null, "Mail could not be read: " + e.getClass().getSimpleName());
        }
        store.ingest(mailbox, id, result);
        readFailures.remove(id);
    }

    /** When the mailbox was last listed; start-up counts, so health has a grace period. */
    public Instant lastSuccess() {
        return lastSuccess;
    }
}
