package app.approval.inbound;

import app.approval.mail.MailSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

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
        lastSuccess = Instant.now();
        for (String id : ids) {
            try {
                if (!processor.seen(id)) {
                    read(id);
                }
            } catch (Exception e) {
                log.warn("Cannot process mail {}: {}", id, e.getClass().getSimpleName());
            }
        }
    }

    private void read(String id) {
        byte[] raw;
        try {
            raw = source.fetchRaw(id);
        } catch (Exception | OutOfMemoryError e) {
            int failures = readFailures.merge(id, 1, Integer::sum);
            log.warn("Cannot read mail {} (attempt {}): {}", id, failures, e.getClass().getSimpleName());
            if (failures >= MAX_READ_FAILURES) {
                processor.unreadable(id, e.getClass().getSimpleName());
                readFailures.remove(id);
            }
            return;
        }
        processor.process(id, raw);
        readFailures.remove(id);
    }

    /** When the mailbox was last listed; start-up counts, so health has a grace period. */
    public Instant lastSuccess() {
        return lastSuccess;
    }
}
