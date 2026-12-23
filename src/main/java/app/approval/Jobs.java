package app.approval;

import app.approval.inbound.InboundPoller;
import app.approval.inbound.Labeller;
import app.approval.mail.OutboxJob;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "approval.scheduling", havingValue = "true", matchIfMissing = true)
class Jobs {

    private final InboundPoller poller;
    private final OutboxJob outbox;
    private final Labeller labeller;

    Jobs(InboundPoller poller, OutboxJob outbox, Labeller labeller) {
        this.poller = poller;
        this.outbox = outbox;
        this.labeller = labeller;
    }

    @Scheduled(fixedDelayString = "${approval.mail.poll-interval:60s}")
    void poll() {
        poller.poll();
    }

    @Scheduled(fixedDelayString = "5s")
    void send() {
        outbox.run();
    }

    @Scheduled(fixedDelayString = "5s")
    void label() {
        labeller.apply();
    }
}
