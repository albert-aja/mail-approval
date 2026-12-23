package app.mailbridge.dispatch;

import app.mailbridge.api.ApprovalClient;
import app.mailbridge.api.SendOutcome;
import app.mailbridge.config.BridgeProperties;
import app.mailbridge.parse.Approval;
import app.mailbridge.store.MailMessage;
import app.mailbridge.store.MessageStore;
import app.mailbridge.store.State;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Sends every due message, one claim at a time. */
@Slf4j
@Component
public class Dispatcher {

    private final MessageStore store;
    private final ApprovalClient client;
    private final Backoff backoff;
    private final int maxAttempts;
    private final String owner = UUID.randomUUID().toString();

    public Dispatcher(MessageStore store, ApprovalClient client, BridgeProperties properties) {
        this.store = store;
        this.client = client;
        this.backoff = new Backoff(properties.dispatch().baseBackoff(), properties.dispatch().maxBackoff());
        this.maxAttempts = properties.dispatch().maxAttempts();
    }

    public void dispatch() {
        try {
            store.recoverExpired(Instant.now());
            Optional<MailMessage> next;
            while (!Thread.currentThread().isInterrupted()
                    && (next = store.claimNext(owner, Instant.now())).isPresent()) {
                send(next.get());
            }
        } catch (Exception e) {
            // a claimed row left in SENDING is picked up by recoverExpired once its lease runs out
            log.error("Dispatch stopped, retrying next cycle: {}", e.getClass().getSimpleName());
        }
    }

    private void send(MailMessage m) {
        SendOutcome outcome = client.send(new Approval(m.getApplicationName(), m.getCategory(), m.getDocumentNo(),
                m.getAction(), m.getAdditionalInfo(), m.getRemarks(), m.getSender()));
        if (outcome.kind() == SendOutcome.Kind.INTERRUPTED) {
            // shutting down mid-send: the API may have acted, so leave the row to crash recovery
            return;
        }
        State to = switch (outcome.kind()) {
            case SUCCESS -> State.COMPLETED;
            case REJECTED -> State.BUSINESS_REJECTED;
            case TRANSIENT -> m.getAttemptCount() >= maxAttempts ? State.DEAD_LETTER : State.RETRY_PENDING;
            case FATAL, INTERRUPTED -> State.DEAD_LETTER;
        };
        Instant nextAttempt = to == State.RETRY_PENDING
                ? Instant.now().plus(backoff.delay(m.getAttemptCount(), outcome.retryAfter())) : null;
        if (!store.finish(m, to, outcome.message(), nextAttempt)) {
            log.warn("Message {} changed while it was being sent; outcome {} not recorded", m.getId(), to);
        } else {
            log.info("Message {} doc={} attempt={} -> {}", m.getId(), m.getDocumentNo(), m.getAttemptCount(), to);
        }
    }
}
