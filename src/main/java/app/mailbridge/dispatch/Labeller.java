package app.mailbridge.dispatch;

import app.mailbridge.config.BridgeProperties;
import app.mailbridge.source.MailSource;
import app.mailbridge.store.MailMessage;
import app.mailbridge.store.MessageStore;
import app.mailbridge.store.State;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Brings mailbox labels in line with stored state, separately from sending, so a label error never resends. */
@Slf4j
@Component
public class Labeller {

    private final MailSource source;
    private final MessageStore store;
    private final BridgeProperties.Mail config;

    public Labeller(MailSource source, MessageStore store, BridgeProperties properties) {
        this.source = source;
        this.store = store;
        this.config = properties.mail();
    }

    public void apply() {
        for (MailMessage m : store.labelPending()) {
            try {
                if (m.getClearErrorLabel()) {
                    source.removeLabel(m.getSourceId(), config.errorLabel());
                }
                if (m.getState() == State.COMPLETED) {
                    source.addLabel(m.getSourceId(), config.processedLabel());
                } else if (m.getState().isError()) {
                    source.addLabel(m.getSourceId(), config.errorLabel());
                }
                store.labelled(m);
            } catch (Exception e) {
                log.warn("Cannot label message {}: {}", m.getId(), e.getClass().getSimpleName());
            }
        }
    }
}
