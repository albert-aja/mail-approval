package app.approval.inbound;

import app.approval.config.ApprovalProperties;
import app.approval.directory.DirectoryService;
import app.approval.directory.User;
import app.approval.mail.Outbox;
import app.approval.request.DecisionResult;
import app.approval.request.RequestService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Applies one reply. The record of the mail and the decision commit together, so a crash cannot apply it twice. */
@Service
public class ReplyProcessor {

    private final ReplyParser parser;
    private final InboundMapper inbound;
    private final RequestService requests;
    private final DirectoryService directory;
    private final Outbox outbox;
    private final TransactionTemplate tx;
    private final String mailbox;

    ReplyProcessor(ReplyParser parser, InboundMapper inbound, RequestService requests, DirectoryService directory,
                   Outbox outbox, ApprovalProperties properties, PlatformTransactionManager transactions) {
        this.parser = parser;
        this.inbound = inbound;
        this.requests = requests;
        this.directory = directory;
        this.outbox = outbox;
        this.tx = new TransactionTemplate(transactions);
        this.mailbox = properties.mail().mailbox().toLowerCase(Locale.ROOT);
    }

    public boolean seen(String sourceId) {
        return inbound.exists(new LambdaQueryWrapper<Inbound>()
                .eq(Inbound::getMailbox, mailbox).eq(Inbound::getSourceId, sourceId));
    }

    public void process(String sourceId, byte[] rawMime) {
        Reply reply = parser.parse(rawMime);
        tx.executeWithoutResult(status -> {
            Long id = inbound.record(mailbox, sourceId);
            if (id != null) {
                String refusal = apply(reply);
                finish(id, reply.sender(), reply.subject(), refusal, !reply.senderVerified() && !reply.auto());
            }
        });
    }

    /** Records a mail that could not be fetched, so it does not age out unnoticed. */
    public void unreadable(String sourceId, String cause) {
        tx.executeWithoutResult(status -> {
            Long id = inbound.record(mailbox, sourceId);
            if (id != null) {
                finish(id, null, null, "The mail could not be read: " + cause, true);
            }
        });
    }

    public List<Inbound> list(String state, int limit) {
        return inbound.selectList(new LambdaQueryWrapper<Inbound>().eq(state != null, Inbound::getState, state)
                .orderByDesc(Inbound::getId).last("limit " + Math.max(1, Math.min(limit, 500))));
    }

    /** Null when the decision was applied, otherwise why not. Only verified, known people are answered. */
    private String apply(Reply reply) {
        if (reply.auto()) {
            return "Automatic reply";
        }
        if (!reply.senderVerified()) {
            return reply.failure();
        }
        Optional<User> user = directory.findUser(reply.sender());
        if (user.isEmpty()) {
            return "The sender is not a user";
        }
        String refusal = reply.failure() != null ? reply.failure() : decide(reply, user.get());
        if (refusal != null) {
            outbox.refusal(user.get().getEmail(), reply.requestId(), refusal);
        }
        return refusal;
    }

    private String decide(Reply reply, User user) {
        Optional<Long> issuedFor = requests.requestOf(reply.reference());
        if (issuedFor.isPresent() && !issuedFor.get().equals(reply.requestId())) {
            return "The request number does not match the reference in the subject";
        }
        DecisionResult result = requests.decide(reply.reference(), user.getId(), reply.approve(), reply.remarks(), "email");
        return switch (result) {
            case APPLIED -> null;
            case UNKNOWN_REFERENCE -> "This approval link is no longer valid";
            case NOT_YOURS -> "This approval was addressed to someone else";
            case ALREADY_DECIDED -> "This step was already decided or the request is closed";
            case INACTIVE -> "Your account is not active";
        };
    }

    private void finish(long id, String sender, String subject, String refusal, boolean unverified) {
        Inbound row = new Inbound();
        row.setId(id);
        row.setSender(text(sender));
        row.setSubject(withoutReference(text(subject)));
        row.setState(refusal == null ? "APPLIED" : "REFUSED");
        row.setReason(refusal);
        row.setUnverified(unverified);
        inbound.updateById(row);
    }

    /** A reference still works after some refusals, so it is cut from what is stored and shown. */
    private static String withoutReference(String subject) {
        if (subject == null) {
            return null;
        }
        String cut = subject.replaceFirst("(?is)(\\[|%5B).*", "[…]").replaceAll("[A-Za-z0-9_-]{16,}", "…");
        return cut.length() > 500 ? cut.substring(0, 500) : cut;
    }

    private static String text(String value) {
        return value == null ? null : value.replace("\u0000", "");
    }
}
