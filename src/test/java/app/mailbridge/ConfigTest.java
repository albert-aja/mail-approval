package app.mailbridge;

import app.mailbridge.support.FakeMailSource;
import app.mailbridge.support.PostgresTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ConfigTest extends PostgresTest {

    @Test
    void completeConfigStarts() {
        String[] args = config().entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue()).toArray(String[]::new);
        new SpringApplicationBuilder(MailBridgeApplication.class, FakeMailSource.Config.class)
                .web(WebApplicationType.NONE).run(args).close();
    }

    @Test
    void missingRequiredValueStopsStartup() {
        for (String key : new String[]{"bridge.mail.mailbox", "bridge.mail.ingest-not-before",
                "bridge.api.url", "bridge.parser.allowed-sender-domains", "bridge.api.headers[client_secret]"}) {
            Map<String, String> config = config();
            config.put(key, "");
            String[] args = config.entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue()).toArray(String[]::new);
            assertThrows(Exception.class, () -> new SpringApplicationBuilder(MailBridgeApplication.class, FakeMailSource.Config.class)
                    .web(WebApplicationType.NONE).run(args).close(), key);
        }
    }

    @Test
    void leaseShorterThanTimeoutsStopsStartup() {
        Map<String, String> config = config();
        config.put("bridge.dispatch.lease", "5s");
        String[] args = config.entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue()).toArray(String[]::new);
        assertThrows(Exception.class, () -> new SpringApplicationBuilder(MailBridgeApplication.class, FakeMailSource.Config.class)
                .web(WebApplicationType.NONE).run(args).close());
    }

    @Test
    void noConfiguredRulesStopsStartup() {
        String[] args = config().entrySet().stream().filter(e -> !e.getKey().startsWith("bridge.parser.rules"))
                .map(e -> "--" + e.getKey() + "=" + e.getValue()).toArray(String[]::new);
        assertThrows(Exception.class, () -> new SpringApplicationBuilder(MailBridgeApplication.class, FakeMailSource.Config.class)
                .web(WebApplicationType.NONE).run(args).close());
    }

    @Test
    void schemaIsPrivateWithRowSecurity() {
        Integer secured = jdbc.queryForObject("""
                select count(*) from pg_class c join pg_namespace n on n.oid = c.relnamespace
                where n.nspname = 'mail_bridge' and c.relname in ('mail_message','mail_audit') and c.relrowsecurity
                """, Integer.class);
        assertEquals(2, secured);
    }
}
