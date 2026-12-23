package app.mailbridge.admin;

import app.mailbridge.dispatch.Dispatcher;
import app.mailbridge.dispatch.Labeller;
import app.mailbridge.dispatch.Poller;
import app.mailbridge.store.MessageStore;
import app.mailbridge.store.State;
import app.mailbridge.support.PostgresTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
@TestPropertySource(properties = "bridge.admin.token=admin-token")
class AdminTest extends PostgresTest {

    private static final String AUTH = "Bearer admin-token";

    @Autowired
    MockMvc mvc;
    @Autowired
    Poller poller;
    @Autowired
    Dispatcher dispatcher;
    @Autowired
    Labeller labeller;
    @Autowired
    MessageStore store;

    private long ingest(String subject) {
        mail.add("1", subject);
        poller.poll();
        return store.find(null, 1).getFirst().getId();
    }

    private void cycle() {
        dispatcher.dispatch();
        labeller.apply();
    }

    @Test
    void missingOrWrongTokenIs401() throws Exception {
        mvc.perform(get("/admin/messages")).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/messages").header("Authorization", "Bearer nope")).andExpect(status().isUnauthorized());
        mvc.perform(post("/admin/messages/1/replay")).andExpect(status().isUnauthorized());
    }

    @Test
    void listsByStateAndShowsAudit() throws Exception {
        long id = ingest("Lunch?");
        mvc.perform(get("/admin/messages").param("state", "PARSE_FAILED").header("Authorization", AUTH))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].subject").value("Lunch?"));
        mvc.perform(get("/admin/messages").param("state", "COMPLETED").header("Authorization", AUTH))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/admin/messages/" + id).header("Authorization", AUTH))
                .andExpect(jsonPath("$.audit[0].toState").value("PARSE_FAILED"));
        mvc.perform(get("/admin/messages/999").header("Authorization", AUTH)).andExpect(status().isNotFound());
    }

    @Test
    void replayOfParseFailedRefetchesAndReparses() throws Exception {
        long id = ingest("Lunch?");
        cycle();
        assertTrue(mail.labelsOf("1").contains("approval-error"));
        mail.add("1", "STM|EDIT VALUE|D9|APPROVE");
        mvc.perform(post("/admin/messages/" + id + "/replay").header("Authorization", AUTH)).andExpect(status().isOk());
        cycle();
        assertEquals(State.COMPLETED, store.byId(id).orElseThrow().getState());
        assertEquals(java.util.Set.of("approval-processed"), mail.labelsOf("1"));
    }

    @Test
    void replayTwiceSendsOnceAndCompletedIsRefused() throws Exception {
        API.reply(200, "{\"success\":false,\"message\":\"no\"}");
        long id = ingest("STM|EDIT VALUE|D1|APPROVE");
        cycle();
        mvc.perform(post("/admin/messages/" + id + "/replay").header("Authorization", AUTH)).andExpect(status().isOk());
        mvc.perform(post("/admin/messages/" + id + "/replay").header("Authorization", AUTH)).andExpect(status().isConflict());
        cycle();
        assertEquals(2, API.requests.size());
        assertTrue(!mail.labelsOf("1").contains("approval-error"));
        mvc.perform(post("/admin/messages/" + id + "/replay").header("Authorization", AUTH)).andExpect(status().isConflict());
        mvc.perform(post("/admin/messages/999/replay").header("Authorization", AUTH)).andExpect(status().isNotFound());
    }

    @Test
    void healthIsUpAndShowsNoDetails() throws Exception {
        poller.poll();
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test
    void healthGoesDownWhenPollingIsStale() {
        var indicator = new PollingHealthIndicator(poller, java.time.Duration.ofSeconds(60));
        assertEquals("UP", indicator.health(Instant.now()).getStatus().getCode());
        assertEquals("DOWN", indicator.health(Instant.now().plusSeconds(400)).getStatus().getCode());
    }
}
