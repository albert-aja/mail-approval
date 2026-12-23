package app.approval;

import app.approval.inbound.InboundPoller;
import app.approval.inbound.Labeller;
import app.approval.mail.OutboxJob;
import app.approval.support.MailText;
import app.approval.support.PostgresTest;
import app.approval.web.PollingHealthIndicator;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
class EndToEndTest extends PostgresTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    InboundPoller poller;
    @Autowired
    OutboxJob outbox;
    @Autowired
    Labeller labeller;
    @Autowired
    PollingHealthIndicator health;

    private String admin(String path, String body) throws Exception {
        return mvc.perform(post(path).header("Authorization", "Bearer admin-token")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    }

    private void approveFromMailSentTo(String who, String id) {
        outbox.run();
        byte[] asked = mail.sent.stream().filter(m -> MailText.to(m).equals(who)).findFirst().orElseThrow();
        mail.mails.put(id, MailText.reply(who, MailText.linkSubject(asked, "APPROVE"), "fine by " + who));
        poller.poll();
        outbox.run();
        labeller.apply();
    }

    @Test
    void submitEmailReplyResult() throws Exception {
        for (String n : new String[]{"req", "lead", "head"}) {
            admin("/admin/users", "{\"email\":\"" + n + "@example.com\",\"name\":\"" + n + "\"}");
        }
        admin("/admin/types", "{\"code\":\"PO\",\"name\":\"Purchase order\"}");
        admin("/admin/rules", "{\"type\":\"PO\",\"levels\":[[\"lead@example.com\"],[\"head@example.com\"]]}");
        var app = new ObjectMapper().readTree(admin("/admin/applications", "{\"name\":\"erp\",\"types\":[\"PO\"]}"));
        mvc.perform(post("/api/requests").header("client-id", app.get("clientId").asText())
                        .header("client-secret", app.get("secret").asText()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"PO\",\"title\":\"Laptops\",\"requester\":\"req@example.com\"}"))
                .andExpect(status().isCreated());

        approveFromMailSentTo("lead@example.com", "r1");
        approveFromMailSentTo("head@example.com", "r2");

        mvc.perform(get("/admin/requests/REQ-1").header("Authorization", "Bearer admin-token"))
                .andExpect(jsonPath("$.state").value("APPROVED"))
                .andExpect(jsonPath("$.history[2].remarks").value("fine by head@example.com"));
        byte[] result = mail.sent.getLast();
        assertEquals("req@example.com", MailText.to(result));
        assertTrue(MailText.subject(result).startsWith("REQ-1 approved"));
    }

    @Test
    void healthGoesDownWhenPollingIsStale() {
        poller.poll();
        assertEquals("UP", health.health(Instant.now()).getStatus().getCode());
        assertEquals("DOWN", health.health(Instant.now().plusSeconds(400)).getStatus().getCode());
    }
}
