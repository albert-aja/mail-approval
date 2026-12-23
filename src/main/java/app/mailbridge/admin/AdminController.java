package app.mailbridge.admin;

import app.mailbridge.parse.ApprovalParser;
import app.mailbridge.source.MailSource;
import app.mailbridge.store.MailAudit;
import app.mailbridge.store.MailMessage;
import app.mailbridge.store.MessageStore;
import app.mailbridge.store.State;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/admin/messages")
class AdminController {

    record Detail(MailMessage message, List<MailAudit> audit) {
    }

    private final MessageStore store;
    private final ApprovalParser parser;
    private final MailSource source;

    AdminController(MessageStore store, ApprovalParser parser, MailSource source) {
        this.store = store;
        this.parser = parser;
        this.source = source;
    }

    @GetMapping
    List<MailMessage> list(@RequestParam(required = false) State state,
                           @RequestParam(defaultValue = "100") int limit) {
        return store.find(state, limit);
    }

    @GetMapping("/{id}")
    Detail detail(@PathVariable long id) {
        return new Detail(require(id), store.audit(id));
    }

    /** Refused with 409 unless the message is in a failed state, so a success cannot be sent again. */
    @PostMapping("/{id}/replay")
    MailMessage replay(@PathVariable long id) throws IOException {
        MailMessage m = require(id);
        boolean done = m.getState() == State.PARSE_FAILED
                ? store.replayParsed(id, parser.parse(source.fetchRaw(m.getSourceId())))
                : store.replay(id);
        if (!done) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot replay from state " + m.getState());
        }
        return require(id);
    }

    private MailMessage require(long id) {
        return store.byId(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
