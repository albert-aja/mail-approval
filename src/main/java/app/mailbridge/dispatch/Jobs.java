package app.mailbridge.dispatch;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "bridge.scheduling", havingValue = "true", matchIfMissing = true)
class Jobs {

    private final Poller poller;
    private final Dispatcher dispatcher;
    private final Labeller labeller;

    Jobs(Poller poller, Dispatcher dispatcher, Labeller labeller) {
        this.poller = poller;
        this.dispatcher = dispatcher;
        this.labeller = labeller;
    }

    @Scheduled(fixedDelayString = "${bridge.mail.poll-interval:60s}")
    void poll() {
        poller.poll();
    }

    @Scheduled(fixedDelayString = "5s")
    void dispatch() {
        dispatcher.dispatch();
    }

    @Scheduled(fixedDelayString = "5s")
    void label() {
        labeller.apply();
    }
}
