package app.approval;

import app.approval.support.FakeMail;
import app.approval.support.PostgresTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ConfigTest extends PostgresTest {

    private static void run(Map<String, String> config) {
        String[] args = config.entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue()).toArray(String[]::new);
        new SpringApplicationBuilder(ApprovalApplication.class, FakeMail.Config.class)
                .web(WebApplicationType.NONE).run(args).close();
    }

    @Test
    void completeConfigStarts() {
        run(config());
    }

    @Test
    void missingRequiredValueStopsStartup() {
        for (String key : new String[]{"approval.mail.mailbox", "approval.mail.ingest-not-before", "approval.sender.allowed-domains"}) {
            Map<String, String> config = config();
            config.put(key, "");
            assertThrows(Exception.class, () -> run(config), key);
        }
    }

    @Test
    void schemaIsPrivateWithRowSecurity() {
        List<String> secured = jdbc.queryForList("""
                select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
                where n.nspname = 'approval' and c.relkind = 'r' and c.relrowsecurity order by 1""", String.class);
        assertEquals(List.of("app_user", "application", "application_type", "history", "inbound", "outbox", "request",
                "request_type", "rule", "rule_level", "step", "step_approver"), secured);
    }
}
