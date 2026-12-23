package app.mailbridge.admin;

import app.mailbridge.config.BridgeProperties;
import app.mailbridge.dispatch.Poller;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/** Down when the mailbox has not been read for five poll intervals, for example after a token expires. */
@Component
class PollingHealthIndicator implements HealthIndicator {

    private final Poller poller;
    private final Duration allowed;

    @org.springframework.beans.factory.annotation.Autowired
    PollingHealthIndicator(Poller poller, BridgeProperties properties) {
        this(poller, properties.mail().pollInterval());
    }

    PollingHealthIndicator(Poller poller, Duration pollInterval) {
        this.poller = poller;
        this.allowed = pollInterval.multipliedBy(5);
    }

    @Override
    public Health health() {
        return health(Instant.now());
    }

    Health health(Instant now) {
        return (Duration.between(poller.lastSuccess(), now).compareTo(allowed) > 0 ? Health.down() : Health.up()).build();
    }
}
