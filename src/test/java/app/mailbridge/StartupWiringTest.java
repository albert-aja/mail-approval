package app.mailbridge;

import app.mailbridge.config.BridgeProperties;
import app.mailbridge.source.GmailMailSource;
import app.mailbridge.source.MailSource;
import app.mailbridge.support.PostgresTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The production wiring, with the real Gmail source; scheduling is off so nothing leaves the machine. */
class StartupWiringTest extends PostgresTest {

    private static ConfigurableApplicationContext run(Map<String, String> config) {
        String[] args = config.entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue()).toArray(String[]::new);
        return new SpringApplicationBuilder(MailBridgeApplication.class).web(WebApplicationType.NONE).run(args);
    }

    private static Map<String, String> gmailConfig() {
        Map<String, String> config = config();
        config.put("bridge.mail.source", "gmail");
        config.put("bridge.mail.gmail.client-id", "id");
        config.put("bridge.mail.gmail.client-secret", "secret");
        config.put("bridge.mail.gmail.refresh-token", "token");
        return config;
    }

    @Test
    void startsWithTheGmailSource() {
        try (var context = run(gmailConfig())) {
            assertInstanceOf(GmailMailSource.class, context.getBean(MailSource.class));
        }
    }

    @Test
    void missingGmailCredentialStopsStartup() {
        Map<String, String> config = gmailConfig();
        config.put("bridge.mail.gmail.refresh-token", "");
        assertThrows(Exception.class, () -> run(config).close());
    }

    @Test
    void rulesFileReplacesRulesAndAddsSettings(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("rules.yml");
        Files.writeString(file, """
                bridge:
                  parser:
                    rules:
                      - name: only
                        subject-regex: '^X (?<docNo>\\d+) (?<action>\\w+)$'
                        application-name: X
                        category: Y
                        actions: {OK: APPROVE}
                  api:
                    headers:
                      '[client-id]': dashed
                    field-names:
                      documentNo: Document No
                """);
        Map<String, String> config = gmailConfig();
        config.keySet().removeIf(k -> k.startsWith("bridge.parser.rules"));
        config.put("BRIDGE_RULES_FILE", file.toString().replace('\\', '/'));
        try (var context = run(config)) {
            BridgeProperties p = context.getBean(BridgeProperties.class);
            assertEquals(1, p.parser().rules().size());
            assertEquals("only", p.parser().rules().getFirst().name());
            assertEquals("dashed", p.api().headers().get("client-id"));
            assertEquals("test-id", p.api().headers().get("client_id"));
            assertEquals("Document No", p.api().fieldNames().get("documentNo"));
        }
    }
}
