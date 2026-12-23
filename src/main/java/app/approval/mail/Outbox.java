package app.approval.mail;

import app.approval.config.ApprovalProperties;
import app.approval.directory.DirectoryService;
import app.approval.directory.User;
import app.approval.request.History;
import app.approval.request.HistoryMapper;
import app.approval.request.Notifications;
import app.approval.request.Request;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Writes outgoing mail to the outbox inside the caller's transaction; OutboxJob sends it. */
@Component
public class Outbox implements Notifications {

    private final OutboxMapper outbox;
    private final DirectoryService directory;
    private final HistoryMapper history;
    private final String mailbox;

    Outbox(OutboxMapper outbox, DirectoryService directory, HistoryMapper history, ApprovalProperties properties) {
        this.outbox = outbox;
        this.directory = directory;
        this.history = history;
        this.mailbox = properties.mail().mailbox();
    }

    @Override
    public void approvalNeeded(Request r, User approver, String reference) {
        String details = summary(r);
        String approve = link("APPROVE", r, reference);
        String reject = link("REJECT", r, reference);
        String note = "Write any remarks in the body of your reply. Do not change the subject.";
        String text = details + "\n\nApprove: " + approve + "\nReject: " + reject + "\n\n" + note;
        String html = html(details) + "<p>" + button(approve, "Approve", "#1a7f37") + " &nbsp; "
                + button(reject, "Reject", "#b42318") + "</p><p>" + note + "</p>";
        add("APPROVAL", approver.getEmail(), "Approval needed: " + r.number() + " " + r.getTitle(), text, html, r.getId());
    }

    @Override
    public void finished(Request r, User requester) {
        String outcome = r.getState().name().toLowerCase(Locale.ROOT);
        StringBuilder text = new StringBuilder("Your request was " + outcome + ".\n\n" + summary(r) + "\n\nHistory:");
        for (History h : history.selectList(new LambdaQueryWrapper<History>()
                .eq(History::getRequestId, r.getId()).orderByAsc(History::getId))) {
            text.append("\n- ").append(h.getEvent().toLowerCase(Locale.ROOT)).append(" by ").append(h.getActor());
            if (h.getRemarks() != null) {
                text.append(": ").append(h.getRemarks());
            }
        }
        add("RESULT", requester.getEmail(), r.number() + " " + outcome + ": " + r.getTitle(),
                text.toString(), html(text.toString()), r.getId());
    }

    @Override
    public void stuck(Request r) {
        String text = r.number() + " cannot be decided: no active approver is left at its current level. "
                + "Replace the approvers or cancel it.\n\n" + summary(r);
        directory.users().stream().filter(u -> u.getAdmin() && u.getActive()).forEach(admin ->
                add("STUCK", admin.getEmail(), r.number() + " is stuck: " + r.getTitle(), text, html(text), r.getId()));
    }

    /** Tells a verified, known sender why their reply changed nothing. */
    public void refusal(String recipient, Long requestId, String reason) {
        String about = requestId == null ? "Your reply" : "Your reply about REQ-" + requestId;
        String text = about + " was not applied: " + reason + ".";
        add("REFUSAL", recipient, "Your reply was not applied" + (requestId == null ? "" : ": REQ-" + requestId),
                text, html(text), null);
    }

    private String summary(Request r) {
        StringBuilder s = new StringBuilder("Request " + r.number() + ": " + r.getTitle()
                + "\nType: " + directory.type(r.getTypeId()).orElseThrow().getName()
                + "\nRequested by: " + directory.user(r.getRequesterId()).orElseThrow().getEmail());
        if (r.getAmount() != null) {
            s.append("\nAmount: ").append(r.getAmount().stripTrailingZeros().scale() < 2
                    ? r.getAmount().setScale(2).toPlainString() : r.getAmount().stripTrailingZeros().toPlainString());
            if (r.getCurrency() != null) {
                s.append(' ').append(r.getCurrency());
            }
        }
        if (!r.getDetails().isBlank()) {
            s.append("\n\n").append(r.getDetails());
        }
        return s.toString();
    }

    private String link(String action, Request r, String reference) {
        String subject = action + " " + r.number() + " [" + reference + "]";
        return "mailto:" + mailbox + "?subject=" + URLEncoder.encode(subject, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** Request content is escaped, so it cannot add links or markup of its own. */
    private static String html(String text) {
        return "<p style=\"white-space:pre-wrap\">" + HtmlUtils.htmlEscape(text, "UTF-8") + "</p>";
    }

    private static String button(String href, String label, String colour) {
        return "<a href=\"" + HtmlUtils.htmlEscape(href, "UTF-8") + "\" style=\"display:inline-block;padding:10px 20px;background:"
                + colour + ";color:#fff;text-decoration:none;border-radius:4px\">" + label + "</a>";
    }

    private void add(String kind, String recipient, String subject, String text, String html, Long requestId) {
        OutboxMail mail = new OutboxMail();
        mail.setKind(kind);
        mail.setRecipient(recipient);
        mail.setSubject(subject.replaceAll("[\\r\\n]+", " "));
        mail.setBodyText(text);
        mail.setBodyHtml(html);
        mail.setRequestId(requestId);
        outbox.insert(mail);
    }
}
