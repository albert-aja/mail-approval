package app.approval.web;

import app.approval.ApiException;
import app.approval.request.Request;
import app.approval.request.RequestService;
import app.approval.request.RequestState;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/admin")
class AdminRequestController {

    private static final String ACTOR = "admin token";

    record Approvers(List<String> approvers) {
    }

    private final RequestService requests;
    private final RequestViews views;

    AdminRequestController(RequestService requests, RequestViews views) {
        this.requests = requests;
        this.views = views;
    }

    @GetMapping("/requests")
    List<RequestViews.View> list(@RequestParam(required = false) RequestState state,
                                 @RequestParam(defaultValue = "100") int limit) {
        return requests.list(state, limit).stream().map(r -> views.view(r, true)).toList();
    }

    @GetMapping("/requests/{number}")
    RequestViews.View read(@PathVariable String number) {
        return views.view(views.require(number), true);
    }

    @PostMapping("/requests/{number}/cancel")
    RequestViews.View cancel(@PathVariable String number) {
        Request request = views.require(number);
        if (!requests.cancel(request.getId(), ACTOR, "admin")) {
            throw ApiException.conflict("The request is no longer pending");
        }
        return views.view(views.require(number), true);
    }

    @PostMapping("/steps/{id}/approvers")
    Map<String, Boolean> reassign(@PathVariable long id, @RequestBody Approvers body) {
        return Map.of("reassigned", requests.reassign(id, body.approvers(), ACTOR));
    }
}
