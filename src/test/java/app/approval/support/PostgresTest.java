package app.approval.support;

import app.approval.ApprovalApplication;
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

@SpringBootTest(classes = ApprovalApplication.class)
@Import(FakeMail.Config.class)
public abstract class PostgresTest {

    public static final EmbeddedPostgres PG = start();

    private static EmbeddedPostgres start() {
        try {
            return EmbeddedPostgres.start();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A complete fake configuration; no real mailbox or address. */
    public static Map<String, String> config() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("spring.datasource.url", PG.getJdbcUrl("postgres", "postgres"));
        m.put("spring.datasource.username", "postgres");
        m.put("spring.datasource.password", "postgres");
        m.put("approval.scheduling", "false");
        m.put("approval.mail.source", "fake");
        m.put("approval.mail.mailbox", "approvals@example.test");
        m.put("approval.mail.ingest-not-before", "2026-01-01T00:00:00Z");
        m.put("approval.sender.allowed-domains", "example.com");
        m.put("approval.admin.token", "admin-token");
        return m;
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        config().forEach((k, v) -> registry.add(k, () -> v));
    }

    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected FakeMail mail;

    @BeforeEach
    void clean() {
        mail.reset();
        jdbc.execute("""
                truncate approval.history, approval.outbox, approval.inbound, approval.step_approver, approval.step,
                approval.request, approval.rule_level, approval.rule, approval.application_type, approval.application,
                approval.request_type, approval.app_user restart identity cascade""");
    }
}
