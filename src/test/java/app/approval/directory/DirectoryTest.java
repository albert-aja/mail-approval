package app.approval.directory;

import app.approval.ApiException;
import app.approval.support.PostgresTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
@TestPropertySource(properties = "approval.admin.emails=Root@Example.com")
class DirectoryTest extends PostgresTest {

    @Autowired
    DirectoryService directory;
    @Autowired
    AdminBootstrap bootstrap;
    @Autowired
    MockMvc mvc;

    private long typeWithApprovers() {
        directory.createUser("a@example.com", "A", false);
        directory.createUser("b@example.com", "B", false);
        return directory.createType("PO", "Purchase order");
    }

    private static RuleSpec rule(String currency, String min, String max, String approver) {
        return new RuleSpec("PO", currency, min == null ? null : new BigDecimal(min),
                max == null ? null : new BigDecimal(max), List.of(List.of(approver)));
    }

    private static void assertStatus(HttpStatus status, Runnable action) {
        assertEquals(status, assertThrows(ApiException.class, action::run).status());
    }

    @Test
    void adminApiNeedsToken() throws Exception {
        mvc.perform(get("/admin/users")).andExpect(status().isUnauthorized());
        mvc.perform(post("/admin/users").header("Authorization", "Bearer admin-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"z@example.com\",\"name\":\"Z\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.email").value("z@example.com"));
    }

    @Test
    void emailIsLowercasedAndUnique() {
        assertEquals("a@example.com", directory.createUser(" A@Example.com ", "A", false).getEmail());
        assertStatus(HttpStatus.CONFLICT, () -> directory.createUser("a@example.com", "A2", false));
        assertStatus(HttpStatus.UNPROCESSABLE_ENTITY, () -> directory.createUser("nonsense", "N", false));
    }

    @Test
    void secretIsStoredHashed() {
        typeWithApprovers();
        var created = directory.createApplication("erp", List.of("PO"), URI.create("https://erp.example.test/cb"));
        String stored = jdbc.queryForObject("select secret_hash from approval.application", String.class);
        assertNotEquals(created.secret(), stored);
        assertTrue(directory.authenticate(created.clientId(), created.secret()).isPresent());
        assertTrue(directory.authenticate(created.clientId(), "wrong").isEmpty());
        assertTrue(directory.authenticate("nobody", created.secret()).isEmpty());
    }

    @Test
    void selectsRuleByAmountAndCurrency() {
        long type = typeWithApprovers();
        directory.createRule(rule("USD", null, "1000", "a@example.com"));
        directory.createRule(rule("USD", "1000", null, "b@example.com"));
        long a = directory.activeUser("a@example.com").orElseThrow().getId();
        long b = directory.activeUser("b@example.com").orElseThrow().getId();
        assertEquals(List.of(List.of(a)), directory.levelsFor(type, new BigDecimal("999.99"), "USD"));
        assertEquals(List.of(List.of(b)), directory.levelsFor(type, new BigDecimal("1000"), "usd"), "min inclusive, max exclusive");
        assertStatus(HttpStatus.UNPROCESSABLE_ENTITY, () -> directory.levelsFor(type, BigDecimal.ONE, "EUR"));
        assertStatus(HttpStatus.UNPROCESSABLE_ENTITY, () -> directory.levelsFor(type, null, null));
    }

    @Test
    void amountlessRuleMatchesAnyRequest() {
        long type = typeWithApprovers();
        directory.createRule(rule(null, null, null, "a@example.com"));
        assertEquals(1, directory.levelsFor(type, null, null).size());
        assertEquals(1, directory.levelsFor(type, BigDecimal.TEN, "USD").size());
    }

    @Test
    void overlappingAndMixedRulesAreRefused() {
        typeWithApprovers();
        directory.createRule(rule("USD", "0", "1000", "a@example.com"));
        assertStatus(HttpStatus.CONFLICT, () -> directory.createRule(rule("USD", "999", null, "b@example.com")));
        assertStatus(HttpStatus.CONFLICT, () -> directory.createRule(rule(null, null, null, "b@example.com")));
        directory.createRule(rule("EUR", "0", "1000", "a@example.com"));
    }

    @Test
    void invalidRulesAreRefused() {
        typeWithApprovers();
        assertStatus(HttpStatus.UNPROCESSABLE_ENTITY, () -> directory.createRule(rule(null, "1", null, "a@example.com")));
        assertStatus(HttpStatus.UNPROCESSABLE_ENTITY, () -> directory.createRule(rule("USD", "5", "5", "a@example.com")));
        assertStatus(HttpStatus.UNPROCESSABLE_ENTITY, () -> directory.createRule(rule(null, null, null, "nobody@example.com")));
        assertStatus(HttpStatus.UNPROCESSABLE_ENTITY,
                () -> directory.createRule(new RuleSpec("PO", null, null, null, List.of())));
    }

    @Test
    void approversMustBeAbleToReply() {
        typeWithApprovers();
        directory.createUser("x@elsewhere.test", "X", false);
        assertStatus(HttpStatus.UNPROCESSABLE_ENTITY, () -> directory.createRule(rule(null, null, null, "x@elsewhere.test")));
    }

    @Test
    void rulesApplicationsAndUsersCanBeChanged() throws Exception {
        long type = typeWithApprovers();
        long first = directory.createRule(rule(null, null, null, "a@example.com"));
        var app = directory.createApplication("erp", List.of("PO"), null);
        for (String path : new String[]{"/admin/rules/" + first + "/deactivate", "/admin/applications/" + app.id() + "/secret"}) {
            mvc.perform(post(path).header("Authorization", "Bearer admin-token")).andExpect(status().isOk());
        }
        directory.createRule(rule(null, null, null, "b@example.com"));
        assertEquals(1, directory.levelsFor(type, null, null).size());
        assertTrue(directory.authenticate(app.clientId(), app.secret()).isEmpty(), "rotated");
        String fresh = directory.rotateSecret(app.id()).secret();
        assertTrue(directory.authenticate(app.clientId(), fresh).isPresent());
        mvc.perform(post("/admin/applications/" + app.id() + "/deactivate").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());
        assertTrue(directory.authenticate(app.clientId(), fresh).isEmpty());
        long a = directory.activeUser("a@example.com").orElseThrow().getId();
        directory.deactivate(a);
        mvc.perform(post("/admin/users/" + a + "/activate").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk());
        assertTrue(directory.activeUser("a@example.com").isPresent());
        mvc.perform(get("/admin/rules").header("Authorization", "Bearer admin-token")).andExpect(status().isOk());
        mvc.perform(get("/admin/applications").header("Authorization", "Bearer admin-token"))
                .andExpect(jsonPath("$[0].secretHash").doesNotExist());
    }

    @Test
    void deactivationListsWaitingRequests() {
        long type = typeWithApprovers();
        long a = directory.activeUser("a@example.com").orElseThrow().getId();
        long request = jdbc.queryForObject("insert into approval.request (type_id, title, requester_id, state, content_hash) "
                + "values (?, 't', ?, 'PENDING', 'h') returning id", Long.class, type, a);
        long step = jdbc.queryForObject("insert into approval.step (request_id, level, state) values (?, 1, 'OPEN') returning id",
                Long.class, request);
        jdbc.update("insert into approval.step_approver (step_id, user_id) values (?, ?)", step, a);
        assertEquals(List.of(request), directory.deactivate(a));
        assertTrue(directory.activeUser("a@example.com").isEmpty());
    }

    @Test
    void configuredAdminsAreCreatedOnce() {
        bootstrap.run(null);
        bootstrap.run(null);
        assertTrue(directory.activeUser("root@example.com").orElseThrow().getAdmin());
    }
}
