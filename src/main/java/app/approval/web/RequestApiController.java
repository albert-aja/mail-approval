package app.approval.web;

import app.approval.ApiException;
import app.approval.directory.Application;
import app.approval.directory.DirectoryService;
import app.approval.request.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.Map;

/** For calling applications, authenticated by client id and secret; each sees only its own requests. */
@RestController
@RequestMapping("/api/requests")
class RequestApiController {

    record Submission(String type, String title, String details, BigDecimal amount, String currency,
                      String requester, String reference) {
    }

    private final RequestService requests;
    private final DirectoryService directory;
    private final RequestViews views;

    RequestApiController(RequestService requests, DirectoryService directory, RequestViews views) {
        this.requests = requests;
        this.directory = directory;
        this.views = views;
    }

    @PostMapping
    ResponseEntity<Map<String, String>> submit(@RequestHeader(name = "client-id", required = false) String id,
                                               @RequestHeader(name = "client-secret", required = false) String secret,
                                               @RequestBody Submission body) {
        Application application = authenticate(id, secret);
        Submitted result = requests.submit(new NewRequest(body.type(), body.title(), body.details(), body.amount(),
                body.currency(), body.requester(), application.getId(), body.reference()));
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(Map.of("number", result.request().number(), "state", result.request().getState().name()));
    }

    @GetMapping("/{number}")
    RequestViews.View read(@RequestHeader(name = "client-id", required = false) String id,
                           @RequestHeader(name = "client-secret", required = false) String secret,
                           @PathVariable String number) {
        return views.view(own(authenticate(id, secret), number), false);
    }

    @PostMapping("/{number}/cancel")
    RequestViews.View cancel(@RequestHeader(name = "client-id", required = false) String id,
                             @RequestHeader(name = "client-secret", required = false) String secret,
                             @PathVariable String number) {
        Application application = authenticate(id, secret);
        Request request = own(application, number);
        if (!requests.cancel(request.getId(), application.getName(), "api")) {
            throw ApiException.conflict("The request is no longer pending");
        }
        return views.view(views.require(number), false);
    }

    private Application authenticate(String id, String secret) {
        return directory.authenticate(id, secret)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Unknown client id or secret"));
    }

    private Request own(Application application, String number) {
        Request request = views.require(number);
        if (!application.getId().equals(request.getApplicationId())) {
            throw ApiException.notFound();
        }
        return request;
    }
}
