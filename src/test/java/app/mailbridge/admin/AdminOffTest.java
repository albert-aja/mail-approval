package app.mailbridge.admin;

import app.mailbridge.support.PostgresTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
class AdminOffTest extends PostgresTest {

    @Autowired
    MockMvc mvc;

    @Test
    void adminIsOffWithoutToken() throws Exception {
        mvc.perform(get("/admin/messages")).andExpect(status().isNotFound());
        mvc.perform(get("/admin/messages").header("Authorization", "Bearer ")).andExpect(status().isNotFound());
    }
}
