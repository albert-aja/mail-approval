package app.approval.web;

import app.approval.ApiException;
import app.approval.inbound.Inbound;
import app.approval.inbound.ReplyProcessor;
import app.approval.mail.OutboxMail;
import app.approval.mail.OutboxMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** What went wrong with mail, for an administrator. */
@RestController
@RequestMapping("/admin")
class OperationsController {

    private final OutboxMapper outbox;
    private final ReplyProcessor replies;

    OperationsController(OutboxMapper outbox, ReplyProcessor replies) {
        this.outbox = outbox;
        this.replies = replies;
    }

    @GetMapping("/outbox")
    List<OutboxMail> outbox(@RequestParam(defaultValue = "FAILED") String state) {
        return outbox.selectList(new LambdaQueryWrapper<OutboxMail>().eq(OutboxMail::getState, state)
                .orderByDesc(OutboxMail::getId).last("limit 200"));
    }

    @PostMapping("/outbox/{id}/retry")
    Map<String, Boolean> retry(@PathVariable long id) {
        if (outbox.retry(id, Instant.now()) != 1) {
            throw ApiException.conflict("Only a failed mail can be retried");
        }
        return Map.of("retrying", true);
    }

    @GetMapping("/inbound")
    List<Inbound> inbound(@RequestParam(required = false) String state, @RequestParam(defaultValue = "100") int limit) {
        return replies.list(state, limit);
    }
}
