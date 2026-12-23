package app.approval.web;

import app.approval.ApiException;
import app.approval.directory.DirectoryService;
import app.approval.request.Request;
import app.approval.request.RequestService;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** What the APIs return. References and their hashes are never part of it. */
@Component
class RequestViews {

    record Event(String actor, String channel, String event, String remarks, Instant at) {
    }

    record StepView(long id, int level, String state, List<String> approvers) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record View(String number, String state, String type, String title, String details, BigDecimal amount,
                String currency, String requester, String reference, List<Event> history, List<StepView> steps) {
    }

    private final RequestService requests;
    private final DirectoryService directory;

    RequestViews(RequestService requests, DirectoryService directory) {
        this.requests = requests;
        this.directory = directory;
    }

    Request require(String number) {
        if (number == null || !number.matches("REQ-\\d{1,18}")) {
            throw ApiException.notFound();
        }
        return requests.find(Long.parseLong(number.substring(4))).orElseThrow(ApiException::notFound);
    }

    View view(Request r, boolean withSteps) {
        List<Event> history = requests.history(r.getId()).stream()
                .map(h -> new Event(h.getActor(), h.getChannel(), h.getEvent(), h.getRemarks(), h.getAt())).toList();
        List<StepView> steps = !withSteps ? null : requests.steps(r.getId()).stream()
                .map(s -> new StepView(s.getId(), s.getLevel(), s.getState().name(), requests.approvers(s.getId()).stream()
                        .map(a -> email(a.getUserId())).toList())).toList();
        return new View(r.number(), r.getState().name(), directory.type(r.getTypeId()).orElseThrow().getCode(),
                r.getTitle(), r.getDetails(), r.getAmount(), r.getCurrency(), email(r.getRequesterId()),
                r.getAppReference(), history, steps);
    }

    private String email(long userId) {
        return directory.user(userId).orElseThrow().getEmail();
    }
}
