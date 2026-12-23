package app.approval.inbound;

import app.approval.mail.MailGone;
import app.approval.mail.MailSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Reads new mails. One that fails is retried on the next poll and never blocks the others. */
@Slf4j
@Component
public class InboundPoller {

    private static final int MAX_READ_FAILURES = 10;

    private final MailSource source;
    private final ReplyProcessor processor;
    private final Map<String, Integer> readFailures = new ConcurrentHashMap<>();
    private volatile Instant lastSuccess = Instant.now();

    InboundPoller(MailSource source, ReplyProcessor processor) {
        this.source = source;
        this.processor = processor;
    }

    public void poll() {
        List<String> ids;
        try {
            ids = source.listCandidates();
        } catch (Exception e) {
            log.error("Cannot list the mailbox: {}", e.toString());
            return;
        }
        boolean allFetched = true;
        for (String id : ids) {
            try {
                if (!processor.seen(id)) {
                    allFetched &= read(id);
                }
            } catch (Exception e) {
                // for example the database is down: nothing was recorded, so the next poll retries
                log.warn("Cannot process mail {}: {}", id, e.getClass().getSimpleName());
            }
        }
        if (allFetched) {
            lastSuccess = Instant.now();
        }
    }

    /** False when the mail could not be fetched this time and should be tried again. */
    private boolean read(String id) {
        try {
            processor.process(id, source.fetchRaw(id));
        } catch (MailGone e) {
            giveUpEventually(id, e);
        } catch (OutOfMemoryError | StackOverflowError e) {
            // this mail will fail the same way every time, and must not stop the ones after it
            giveUpEventually(id, e);
        } catch (IOException e) {
            // a Gmail outage or rate limit passes; a waiting decision is never thrown away for it
            log.warn("Cannot fetch mail {}: {}", id, e.getClass().getSimpleName());
            return false;
        }
        return true;
    }

    private void giveUpEventually(String id, Throwable cause) {
        int failures = readFailures.merge(id, 1, Integer::sum);
        log.warn("Cannot read mail {} (attempt {}): {}", id, failures, cause.getClass().getSimpleName());
        if (failures >= MAX_READ_FAILURES) {
            processor.unreadable(id, cause.getClass().getSimpleName());
            readFailures.remove(id);
        }
    }

    /** When the mailbox was last listed; start-up counts, so health has a grace period. */
    public Instant lastSuccess() {
        return lastSuccess;
    }
}
