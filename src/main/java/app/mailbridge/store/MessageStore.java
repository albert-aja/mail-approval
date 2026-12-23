package app.mailbridge.store;

import app.mailbridge.config.BridgeProperties;
import app.mailbridge.parse.Approval;
import app.mailbridge.parse.ParseResult;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The only place that changes message state. Every change is audited in the same transaction. */
@Repository
public class MessageStore {

    private final MailMessageMapper messages;
    private final MailAuditMapper audits;
    private final BridgeProperties.Dispatch dispatch;
    private final TransactionTemplate tx;

    public MessageStore(MailMessageMapper messages, MailAuditMapper audits, BridgeProperties properties,
                        PlatformTransactionManager transactionManager) {
        this.messages = messages;
        this.audits = audits;
        this.dispatch = properties.dispatch();
        this.tx = new TransactionTemplate(transactionManager);
    }

    public boolean exists(String mailbox, String sourceId) {
        return messages.exists(new LambdaQueryWrapper<MailMessage>()
                .eq(MailMessage::getMailbox, mailbox).eq(MailMessage::getSourceId, sourceId));
    }

    public boolean ingest(String mailbox, String sourceId, ParseResult result) {
        MailMessage m = new MailMessage();
        m.setMailbox(mailbox);
        m.setSourceId(sourceId);
        apply(m, result);
        m.setAttemptCount(0);
        m.setVersion(0);
        m.setClearErrorLabel(false);
        m.setUpdatedAt(Instant.now());
        try {
            tx.executeWithoutResult(status -> {
                messages.insert(m);
                audit(m.getId(), null, m.getState(), m.getReason());
            });
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    public Optional<MailMessage> claimNext(String owner, Instant now) {
        return Optional.ofNullable(tx.execute(status -> {
            MailMessage m = messages.claimNext(owner, now, now.plus(dispatch.lease()));
            if (m != null) {
                audit(m.getId(), null, State.SENDING, "attempt " + m.getAttemptCount() + " by " + owner);
            }
            return m;
        }));
    }

    /** False when the row moved on since it was claimed; nothing is written then. */
    public boolean finish(MailMessage claimed, State to, String reason, Instant nextAttemptAt) {
        return transition(claimed, to, clean(reason), nextAttemptAt, reason);
    }

    public int recoverExpired(Instant now) {
        List<MailMessage> expired = messages.selectList(new LambdaQueryWrapper<MailMessage>()
                .eq(MailMessage::getState, State.SENDING).lt(MailMessage::getLeaseUntil, now));
        int recovered = 0;
        for (MailMessage m : expired) {
            boolean resend = dispatch.crashRecovery() == BridgeProperties.CrashRecovery.RESEND
                    && m.getAttemptCount() < dispatch.maxAttempts();
            String reason = "Lease expired while sending: outcome unknown" + (resend ? ", resending" : "");
            if (transition(m, resend ? State.RETRY_PENDING : State.DEAD_LETTER, reason, resend ? now : null, reason)) {
                recovered++;
            }
        }
        return recovered;
    }

    public boolean replay(long id) {
        MailMessage m = messages.selectById(id);
        if (m == null || (m.getState() != State.BUSINESS_REJECTED && m.getState() != State.DEAD_LETTER)) {
            return false;
        }
        m.setAttemptCount(0);
        m.setClearErrorLabel(true);
        return transition(m, State.RECEIVED, null, null, "replay by operator");
    }

    public boolean replayParsed(long id, ParseResult result) {
        MailMessage m = messages.selectById(id);
        if (m == null || m.getState() != State.PARSE_FAILED) {
            return false;
        }
        apply(m, result);
        m.setAttemptCount(0);
        m.setClearErrorLabel(result.failure() == null);
        State to = m.getState();
        m.setState(State.PARSE_FAILED);
        return transition(m, to, m.getReason(), null, "replay by operator");
    }

    public List<MailMessage> labelPending() {
        return messages.selectList(new LambdaQueryWrapper<MailMessage>()
                .eq(MailMessage::getLabelPending, true).orderByAsc(MailMessage::getUpdatedAt).last("limit 100"));
    }

    public void labelled(MailMessage m) {
        messages.markLabelled(m.getId(), m.getVersion());
    }

    public List<MailMessage> find(State state, int limit) {
        return messages.selectList(new LambdaQueryWrapper<MailMessage>()
                .eq(state != null, MailMessage::getState, state).orderByDesc(MailMessage::getId)
                .last("limit " + Math.max(1, Math.min(limit, 500))));
    }

    public Optional<MailMessage> byId(long id) {
        return Optional.ofNullable(messages.selectById(id));
    }

    public List<MailAudit> audit(long messageId) {
        return audits.selectList(new LambdaQueryWrapper<MailAudit>()
                .eq(MailAudit::getMessageId, messageId).orderByAsc(MailAudit::getId));
    }

    private boolean transition(MailMessage m, State to, String reason, Instant nextAttemptAt, String detail) {
        State from = m.getState();
        m.setState(to);
        m.setReason(reason);
        m.setNextAttemptAt(nextAttemptAt);
        m.setLeaseOwner(null);
        m.setLeaseUntil(null);
        m.setLabelPending(to == State.COMPLETED || to.isError() || Boolean.TRUE.equals(m.getClearErrorLabel()));
        m.setUpdatedAt(Instant.now());
        return Boolean.TRUE.equals(tx.execute(status -> {
            if (messages.updateById(m) != 1) {
                return false;
            }
            audit(m.getId(), from, to, clean(detail));
            return true;
        }));
    }

    private void audit(long messageId, State from, State to, String detail) {
        MailAudit a = new MailAudit();
        a.setMessageId(messageId);
        a.setFromState(from == null ? null : from.name());
        a.setToState(to.name());
        a.setDetail(detail);
        audits.insert(a);
    }

    private static void apply(MailMessage m, ParseResult r) {
        m.setRfcMessageId(clean(r.rfcMessageId()));
        m.setSender(clean(r.sender()));
        m.setSubject(clean(r.subject()));
        Approval a = r.approval();
        if (a != null) {
            m.setApplicationName(a.applicationName());
            m.setCategory(a.category());
            m.setDocumentNo(clean(a.documentNo()));
            m.setAction(a.action());
            m.setAdditionalInfo(clean(a.additionalInfo()));
            m.setRemarks(clean(a.remarks()));
        }
        m.setState(a == null ? State.PARSE_FAILED : State.RECEIVED);
        m.setReason(clean(r.failure()));
        m.setLabelPending(a == null);
    }

    /** PostgreSQL text cannot hold NUL; a mail containing one must not fail forever. */
    private static String clean(String value) {
        return value == null ? null : value.replace("\u0000", "");
    }
}
