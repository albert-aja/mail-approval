package app.approval.web;

import app.approval.config.ApprovalProperties;
import app.approval.inbound.InboundPoller;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/** Down when the mailbox has not been read for five poll intervals, for example after a token expires. */
@Component
public class PollingHealthIndicator implements HealthIndicator {

    private final InboundPoller poller;
    private final Duration allowed;

    PollingHealthIndicator(InboundPoller poller, ApprovalProperties properties) {
        this.poller = poller;
        this.allowed = properties.mail().pollInterval().multipliedBy(5);
    }

    @Override
    public Health health() {
        return health(Instant.now());
    }

    public Health health(Instant now) {
        return (Duration.between(poller.lastSuccess(), now).compareTo(allowed) > 0 ? Health.down() : Health.up()).build();
    }
}
