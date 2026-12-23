package app.mailbridge.support;

import app.mailbridge.MailBridgeApplication;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;

@SpringBootTest(classes = MailBridgeApplication.class)
@Import(FakeMailSource.Config.class)
public abstract class PostgresTest {

    public static final EmbeddedPostgres PG = start();

    private static EmbeddedPostgres start() {
        try {
            return EmbeddedPostgres.start();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static final StubApi API = new StubApi();

    /** A complete fake configuration; no real mailbox or endpoint. */
    public static Map<String, String> config() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("spring.datasource.url", PG.getJdbcUrl("postgres", "postgres"));
        m.put("spring.datasource.username", "postgres");
        m.put("spring.datasource.password", "postgres");
        m.put("bridge.scheduling", "false");
        m.put("bridge.mail.source", "fake");
        m.put("bridge.mail.mailbox", "approvals@example.test");
        m.put("bridge.mail.ingest-not-before", "2026-01-01T00:00:00Z");
        m.put("bridge.parser.allowed-sender-domains", "example.com");
        m.put("bridge.api.url", API.url());
        m.put("bridge.api.headers[client_id]", "test-id");
        m.put("bridge.api.headers[client_secret]", "test-secret-value");
        m.put("bridge.parser.rules[0].name", "stm");
        m.put("bridge.parser.rules[0].subject-regex", "(?i)^STM\\s*\\|\\s*EDIT VALUE\\s*\\|\\s*(?<docNo>[^|]+?)\\s*\\|\\s*(?<action>[A-Z]+)$");
        m.put("bridge.parser.rules[0].application-name", "STM");
        m.put("bridge.parser.rules[0].category", "EDIT VALUE");
        m.put("bridge.parser.rules[0].actions.APPROVE", "APPROVE");
        return m;
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        config().forEach((k, v) -> registry.add(k, () -> v));
    }

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected FakeMailSource mail;

    @BeforeEach
    void clean() {
        API.reset();
        mail.reset();
        jdbc.execute("truncate mail_bridge.mail_audit, mail_bridge.mail_message restart identity cascade");
    }
}
