package app.approval.request;

import app.approval.ApiException;
import app.approval.directory.DirectoryService;
import app.approval.directory.RuleSpec;
import app.approval.support.PostgresTest;
import app.approval.support.RecordingNotifications;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static app.approval.request.DecisionResult.*;
import static org.junit.jupiter.api.Assertions.*;

@Import(RequestServiceTest.Config.class)
class RequestServiceTest extends PostgresTest {

    @TestConfiguration
    static class Config {
        @Bean
        @Primary
        RecordingNotifications recordingNotifications() {
            return new RecordingNotifications();
        }
    }

    @Autowired
    RequestService requests;
    @Autowired
    DirectoryService directory;
    @Autowired
    RecordingNotifications sent;

    @BeforeEach
    void setUp() {
        sent.asked.clear();
        sent.finished.clear();
        sent.fails = false;
        for (String n : new String[]{"req", "one", "two", "boss"}) {
            directory.createUser(n + "@example.com", n, false);
        }
        directory.createType("PO", "Purchase order");
        directory.createRule(new RuleSpec("PO", null, null, null,
                List.of(List.of("one@example.com", "two@example.com"), List.of("boss@example.com"))));
    }

    private static NewRequest order(String reference) {
        return new NewRequest("PO", "Laptops", "Ten of them", new BigDecimal("100"), "USD", "req@example.com", null, reference);
    }

    private long id(String email) {
        return directory.findUser(email).orElseThrow().getId();
    }

    private Request submit() {
        return requests.submit(order(null)).request();
    }

    private DecisionResult decide(String who, boolean approve) {
        return requests.decide(sent.referenceFor(who), id(who), approve, "because", "email");
    }

    private RequestState state(Request r) {
        return requests.find(r.getId()).orElseThrow().getState();
    }

    private List<StepState> steps(Request r) {
        return requests.steps(r.getId()).stream().map(Step::getState).toList();
    }

    @Test
    void opensOnlyLevelOne() {
        Request r = submit();
        assertEquals(List.of(StepState.OPEN, StepState.WAITING), steps(r));
        assertEquals(List.of("one@example.com", "two@example.com"), sent.asked.stream().map(a -> a.email()).toList());
        assertEquals(22, sent.referenceFor("one@example.com").length());
    }

    @Test
    void approveOpensNextLevelAndLastApprovalCompletes() {
        Request r = submit();
        assertEquals(APPLIED, decide("one@example.com", true));
        assertEquals(List.of(StepState.APPROVED, StepState.OPEN), steps(r));
        assertEquals(RequestState.PENDING, state(r));
        assertEquals(APPLIED, decide("boss@example.com", true));
        assertEquals(RequestState.APPROVED, state(r));
        assertEquals(List.of("APPROVED req@example.com"), sent.finished);
    }

    @Test
    void rejectSkipsRemainingLevels() {
        Request r = submit();
        assertEquals(APPLIED, decide("two@example.com", false));
        assertEquals(RequestState.REJECTED, state(r));
        assertEquals(List.of(StepState.REJECTED, StepState.SKIPPED), steps(r));
    }

    @Test
    void firstDecisionAtALevelWins() {
        submit();
        decide("one@example.com", true);
        assertEquals(ALREADY_DECIDED, decide("two@example.com", false));
        assertEquals(ALREADY_DECIDED, decide("one@example.com", true), "a reference is single use");
    }

    @Test
    void referenceWorksOnlyForItsUser() {
        Request r = submit();
        assertEquals(NOT_YOURS, requests.decide(sent.referenceFor("one@example.com"), id("boss@example.com"), true, "", "email"));
        assertEquals(UNKNOWN_REFERENCE, requests.decide("nope", id("one@example.com"), true, "", "email"));
        assertEquals(RequestState.PENDING, state(r));
    }

    @Test
    void deactivatedApproverIsRefused() {
        submit();
        directory.deactivate(id("one@example.com"));
        assertEquals(INACTIVE, decide("one@example.com", true));
    }

    @Test
    void twentyConcurrentDecisionsApplyOnce() throws Exception {
        Request r = submit();
        String one = sent.referenceFor("one@example.com");
        String two = sent.referenceFor("two@example.com");
        long oneId = id("one@example.com");
        long twoId = id("two@example.com");
        try (var pool = Executors.newFixedThreadPool(10)) {
            var tasks = new ArrayList<Callable<DecisionResult>>();
            for (int i = 0; i < 20; i++) {
                boolean first = i % 2 == 0;
                tasks.add(() -> requests.decide(first ? one : two, first ? oneId : twoId, first, "", "email"));
            }
            int applied = 0;
            for (var f : pool.invokeAll(tasks)) {
                applied += f.get() == APPLIED ? 1 : 0;
            }
            assertEquals(1, applied);
        }
        assertEquals(2, requests.history(r.getId()).size());
    }

    @Test
    void cancelRacingApproveAppliesOne() throws Exception {
        for (int i = 0; i < 10; i++) {
            Request r = submit();
            String ref = sent.referenceFor("one@example.com");
            long one = id("one@example.com");
            requests.decide(ref, one, true, "", "email");
            String last = sent.referenceFor("boss@example.com");
            long boss = id("boss@example.com");
            try (var pool = Executors.newFixedThreadPool(2)) {
                var approve = pool.submit(() -> requests.decide(last, boss, true, "", "email") == APPLIED);
                var cancel = pool.submit(() -> requests.cancel(r.getId(), "req@example.com", "api"));
                assertNotEquals(approve.get(), cancel.get());
                assertEquals(approve.get() ? RequestState.APPROVED : RequestState.CANCELLED, state(r));
            }
        }
    }

    @Test
    void cancelSkipsOpenSteps() {
        Request r = submit();
        assertTrue(requests.cancel(r.getId(), "req@example.com", "api"));
        assertEquals(List.of(StepState.SKIPPED, StepState.SKIPPED), steps(r));
        assertFalse(requests.cancel(r.getId(), "req@example.com", "api"));
    }

    @Test
    void requesterIsRemovedFromApprovers() {
        requests.submit(new NewRequest("PO", "t", "", null, null, "one@example.com", null, null));
        assertEquals(List.of("two@example.com"), sent.asked.stream().map(a -> a.email()).toList());
    }

    @Test
    void emptyLevelRefusesSubmission() {
        var e = assertThrows(ApiException.class, () -> requests.submit(
                new NewRequest("PO", "t", "", null, null, "boss@example.com", null, null)));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.status());
        assertEquals(0, requests.list(null, 10).size());
    }

    @Test
    void invalidSubmissionsAreRefused() {
        for (NewRequest bad : new NewRequest[]{
                new NewRequest("XX", "t", "", null, null, "req@example.com", null, null),
                new NewRequest("PO", " ", "", null, null, "req@example.com", null, null),
                new NewRequest("PO", "t", "x".repeat(10_001), null, null, "req@example.com", null, null),
                new NewRequest("PO", "t", "", new BigDecimal("-1"), "USD", "req@example.com", null, null),
                new NewRequest("PO", "t", "", null, null, "ghost@example.com", null, null)}) {
            assertThrows(ApiException.class, () -> requests.submit(bad));
        }
    }

    @Test
    void titleLosesLineBreaks() {
        assertEquals("a b", requests.submit(new NewRequest("PO", "a\r\nb", "", null, null, "req@example.com", null, null))
                .request().getTitle());
    }

    @Test
    void ruleChangeDoesNotAffectExistingRequest() {
        Request r = submit();
        jdbc.update("delete from approval.rule_level");
        decide("one@example.com", true);
        assertEquals("boss@example.com", sent.asked.getLast().email());
        assertEquals(RequestState.PENDING, state(r));
    }

    @Test
    void sameReferenceReturnsSameRequestAndDifferentContentConflicts() {
        var app = directory.createApplication("erp", List.of("PO"), null);
        NewRequest first = new NewRequest("PO", "t", "", null, null, "req@example.com", app.id(), "ERP-1");
        var created = requests.submit(first);
        var repeat = requests.submit(first);
        assertTrue(created.created());
        assertFalse(repeat.created());
        assertEquals(created.request().getId(), repeat.request().getId());
        assertEquals(2, sent.asked.size());
        var e = assertThrows(ApiException.class, () -> requests.submit(
                new NewRequest("PO", "other", "", null, null, "req@example.com", app.id(), "ERP-1")));
        assertEquals(HttpStatus.CONFLICT, e.status());
    }

    @Test
    void applicationIsLimitedToItsTypes() {
        var app = directory.createApplication("erp", List.of(), null);
        var e = assertThrows(ApiException.class, () -> requests.submit(
                new NewRequest("PO", "t", "", null, null, "req@example.com", app.id(), null)));
        assertEquals(HttpStatus.FORBIDDEN, e.status());
    }

    @Test
    void reassignIssuesNewReferencesAndVoidsOld() {
        Request r = submit();
        String old = sent.referenceFor("one@example.com");
        long step = requests.steps(r.getId()).getFirst().getId();
        assertTrue(requests.reassign(step, List.of("boss@example.com"), "admin token"));
        assertEquals(UNKNOWN_REFERENCE, requests.decide(old, id("one@example.com"), true, "", "email"));
        assertEquals(APPLIED, decide("boss@example.com", true));
        assertThrows(ApiException.class, () -> requests.reassign(step, List.of("boss@example.com"), "admin token"));
        assertThrows(ApiException.class,
                () -> requests.reassign(requests.steps(r.getId()).get(1).getId(), List.of("req@example.com"), "admin token"));
    }

    @Test
    void notificationFailureRollsBackTheChange() {
        Request r = submit();
        sent.fails = true;
        assertThrows(IllegalStateException.class, () -> decide("one@example.com", true));
        sent.fails = false;
        assertEquals(List.of(StepState.OPEN, StepState.WAITING), steps(r));
        assertEquals(APPLIED, decide("one@example.com", true));
    }

    @Test
    void levelWithNoActiveApproverIsRecordedAndReported() {
        Request r = submit();
        directory.deactivate(id("boss@example.com"));
        sent.stuck.clear();
        decide("one@example.com", true);
        assertEquals(List.of(r.getId()), sent.stuck);
        assertEquals("STUCK", requests.history(r.getId()).getLast().getEvent());
    }

    @Test
    void historyRecordsEveryChange() {
        Request r = submit();
        decide("one@example.com", true);
        decide("boss@example.com", false);
        assertEquals(List.of("SUBMITTED", "APPROVED", "REJECTED"),
                requests.history(r.getId()).stream().map(History::getEvent).toList());
        assertEquals("because", requests.history(r.getId()).get(1).getRemarks());
        assertEquals("one@example.com", requests.history(r.getId()).get(1).getActor());
    }
}
