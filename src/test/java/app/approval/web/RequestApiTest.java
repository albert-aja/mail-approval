package app.approval.web;

import app.approval.directory.ApplicationCreated;
import app.approval.directory.DirectoryService;
import app.approval.directory.RuleSpec;
import app.approval.support.PostgresTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
class RequestApiTest extends PostgresTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    DirectoryService directory;

    private ApplicationCreated app;
    private ApplicationCreated other;

    @BeforeEach
    void setUp() {
        directory.createUser("req@example.com", "R", false);
        directory.createUser("boss@example.com", "B", false);
        directory.createUser("two@example.com", "T", false);
        directory.createType("PO", "Purchase order");
        directory.createType("LEAVE", "Leave");
        directory.createRule(new RuleSpec("PO", null, null, null, List.of(List.of("boss@example.com"))));
        app = directory.createApplication("erp", List.of("PO", "LEAVE"), null);
        other = directory.createApplication("other", List.of(), null);
    }

    private ResultActions call(MockHttpServletRequestBuilder request, ApplicationCreated as) throws Exception {
        return mvc.perform(request.header("client-id", as.clientId()).header("client-secret", as.secret()));
    }

    private ResultActions submit(ApplicationCreated as, String type, String title, String requester) throws Exception {
        return call(post("/api/requests").contentType(MediaType.APPLICATION_JSON).content("""
                {"type":"%s","title":"%s","requester":"%s","reference":"ERP-1","amount":12.5,"currency":"USD"}"""
                .formatted(type, title, requester)), as);
    }

    private ResultActions admin(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer admin-token"));
    }

    @Test
    void wrongSecretIs401() throws Exception {
        mvc.perform(get("/api/requests/REQ-1")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/requests/REQ-1").header("client-id", app.clientId()).header("client-secret", "x"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void submitThenRepeatThenChangedRepeat() throws Exception {
        submit(app, "PO", "Laptops", "req@example.com").andExpect(status().isCreated())
                .andExpect(jsonPath("$.number").value("REQ-1")).andExpect(jsonPath("$.state").value("PENDING"));
        submit(app, "PO", "Laptops", "req@example.com").andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value("REQ-1"));
        submit(app, "PO", "Desks", "req@example.com").andExpect(status().isConflict());
    }

    @Test
    void refusalsCarryAReason() throws Exception {
        submit(other, "PO", "t", "req@example.com").andExpect(status().isForbidden());
        submit(app, "PO", "t", "ghost@example.com").andExpect(status().isUnprocessableEntity());
        submit(app, "LEAVE", "t", "req@example.com").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value("No approval rule covers this request type, amount and currency"));
    }

    @Test
    void readShowsHistoryButNoReferences() throws Exception {
        submit(app, "PO", "Laptops", "req@example.com");
        call(get("/api/requests/REQ-1"), app).andExpect(status().isOk())
                .andExpect(jsonPath("$.history[0].event").value("SUBMITTED"))
                .andExpect(jsonPath("$.requester").value("req@example.com"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsStringIgnoringCase("referenceHash"))));
    }

    @Test
    void anotherApplicationCannotReadOrCancel() throws Exception {
        submit(app, "PO", "Laptops", "req@example.com");
        call(get("/api/requests/REQ-1"), other).andExpect(status().isNotFound());
        call(post("/api/requests/REQ-1/cancel"), other).andExpect(status().isNotFound());
        call(get("/api/requests/nonsense"), app).andExpect(status().isNotFound());
        call(post("/api/requests/REQ-1/cancel"), app).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CANCELLED"));
        call(post("/api/requests/REQ-1/cancel"), app).andExpect(status().isConflict());
    }

    @Test
    void adminCanReassignAndCancel() throws Exception {
        submit(app, "PO", "Laptops", "req@example.com");
        admin(get("/admin/requests").param("state", "PENDING")).andExpect(jsonPath("$[0].number").value("REQ-1"));
        admin(get("/admin/requests/REQ-1")).andExpect(jsonPath("$.steps[0].approvers[0]").value("boss@example.com"));
        admin(post("/admin/steps/1/approvers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"approvers\":[\"two@example.com\"]}")).andExpect(status().isOk());
        admin(post("/admin/requests/REQ-1/cancel")).andExpect(jsonPath("$.state").value("CANCELLED"));
        mvc.perform(get("/admin/requests")).andExpect(status().isUnauthorized());
    }
}
