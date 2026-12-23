package app.mailbridge.dispatch;

import app.mailbridge.store.State;
import app.mailbridge.store.MessageStore;
import app.mailbridge.support.PostgresTest;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.*;

class HardeningPipelineTest extends PostgresTest {

    @Autowired
    Poller poller;
    @Autowired
    Dispatcher dispatcher;
    @Autowired
    MessageStore store;
    @Autowired
    DataSource dataSource;

    @Test
    void mailThatStaysUnreadableBecomesVisible() {
        mail.add("1", "x");
        mail.unreadable.add("1");
        for (int i = 0; i < 9; i++) {
            poller.poll();
        }
        assertTrue(store.find(null, 10).isEmpty());
        poller.poll();
        var row = store.find(State.PARSE_FAILED, 10).getFirst();
        assertTrue(row.getReason().contains("could not be read"));
    }

    @Test
    void shutdownLeavesTheRowForRecoveryAndStopsClaiming() {
        mail.add("1", "STM|EDIT VALUE|D1|APPROVE");
        poller.poll();
        Thread.currentThread().interrupt();
        try {
            dispatcher.dispatch();
        } finally {
            Thread.interrupted();
        }
        assertEquals(State.RECEIVED, store.find(null, 1).getFirst().getState());
        assertEquals(0, API.requests.size());
    }

    @Test
    void databaseCallsCannotHangForever() {
        var properties = ((HikariDataSource) dataSource).getDataSourceProperties();
        assertNotNull(properties.getProperty("socketTimeout"));
        assertEquals("true", properties.getProperty("tcpKeepAlive"));
    }
}
