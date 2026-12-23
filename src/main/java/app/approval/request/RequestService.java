package app.approval.request;

import app.approval.ApiException;
import app.approval.Tokens;
import app.approval.directory.DirectoryService;
import app.approval.directory.RequestType;
import app.approval.directory.User;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** The only code that changes a request. Every change locks the request row first and writes history. */
@Service
public class RequestService {

    private static final int MAX_TITLE = 200;
    private static final int MAX_DETAILS = 10_000;

    private final RequestMapper requests;
    private final StepMapper steps;
    private final StepApproverMapper approvers;
    private final HistoryMapper history;
    private final DirectoryService directory;
    private final Notifications notifications;
    private final TransactionTemplate tx;

    RequestService(RequestMapper requests, StepMapper steps, StepApproverMapper approvers, HistoryMapper history,
                   DirectoryService directory, Notifications notifications, PlatformTransactionManager transactions) {
        this.requests = requests;
        this.steps = steps;
        this.approvers = approvers;
        this.history = history;
        this.directory = directory;
        this.notifications = notifications;
        this.tx = new TransactionTemplate(transactions);
    }

    public Submitted submit(NewRequest n) {
        try {
            return tx.execute(status -> create(n));
        } catch (DuplicateKeyException e) {
            // lost a race with an identical submission: answer as the repeat it is
            return tx.execute(status -> create(n));
        }
    }

    private Submitted create(NewRequest n) {
        RequestType type = directory.type(n.typeCode() == null ? "" : n.typeCode())
                .orElseThrow(() -> ApiException.invalid("Unknown request type"));
        if (n.applicationId() != null && !directory.mayUse(n.applicationId(), type.getId())) {
            throw ApiException.forbidden("This application may not submit this request type");
        }
        String title = n.title() == null ? "" : n.title().replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        String details = n.details() == null ? "" : n.details().replace("\u0000", "");
        if (title.isEmpty() || title.length() > MAX_TITLE || details.length() > MAX_DETAILS) {
            throw ApiException.invalid("A title of up to " + MAX_TITLE + " characters is required, details up to " + MAX_DETAILS);
        }
        BigDecimal amount = n.amount();
        if (amount != null && (amount.signum() < 0 || amount.precision() - amount.scale() > 15 || amount.scale() > 4)) {
            throw ApiException.invalid("Amount must be positive, with at most 4 decimals");
        }
        String currency = DirectoryService.currency(n.currency());
        User requester = directory.activeUser(n.requesterEmail())
                .orElseThrow(() -> ApiException.invalid("The requester is not a known, active user"));
        String reference = n.appReference() == null || n.appReference().isBlank() ? null : n.appReference().trim();

        String contentHash = Tokens.hash(String.join("\u001f", type.getCode(), title, details,
                amount == null ? "" : amount.stripTrailingZeros().toPlainString(), Objects.toString(currency, ""),
                requester.getEmail()));
        if (n.applicationId() != null && reference != null) {
            Request existing = requests.selectOne(new LambdaQueryWrapper<Request>()
                    .eq(Request::getApplicationId, n.applicationId()).eq(Request::getAppReference, reference));
            if (existing != null) {
                if (!existing.getContentHash().equals(contentHash)) {
                    throw ApiException.conflict("This reference was already used for a different request");
                }
                return new Submitted(existing, false);
            }
        }

        List<List<Long>> levels = directory.levelsFor(type.getId(), amount, currency).stream()
                .map(level -> level.stream().filter(id -> !id.equals(requester.getId()))
                        .filter(id -> directory.user(id).map(User::getActive).orElse(false)).toList())
                .toList();
        if (levels.stream().anyMatch(List::isEmpty)) {
            throw ApiException.invalid("A level would have no active approver other than the requester");
        }

        Request request = new Request();
        request.setTypeId(type.getId());
        request.setTitle(title);
        request.setDetails(details);
        request.setAmount(amount);
        request.setCurrency(currency);
        request.setRequesterId(requester.getId());
        request.setApplicationId(n.applicationId());
        request.setAppReference(n.applicationId() == null ? null : reference);
        request.setState(RequestState.PENDING);
        request.setContentHash(contentHash);
        request.setUpdatedAt(Instant.now());
        requests.insert(request);

        Step first = null;
        for (int i = 0; i < levels.size(); i++) {
            Step step = new Step();
            step.setRequestId(request.getId());
            step.setLevel(i + 1);
            step.setState(StepState.WAITING);
            steps.insert(step);
            for (Long userId : levels.get(i)) {
                addApprover(step.getId(), userId);
            }
            first = first == null ? step : first;
        }
        record(request, requester.getEmail(), n.applicationId() == null ? "web" : "api", "SUBMITTED", null);
        open(request, first);
        return new Submitted(request, true);
    }

    public DecisionResult decide(String reference, long userId, boolean approve, String remarks, String channel) {
        return tx.execute(status -> {
            StepApprover found = approvers.selectOne(new LambdaQueryWrapper<StepApprover>()
                    .eq(StepApprover::getReferenceHash, Tokens.hash(reference)));
            if (found == null) {
                return DecisionResult.UNKNOWN_REFERENCE;
            }
            if (found.getUserId() != userId) {
                return DecisionResult.NOT_YOURS;
            }
            User user = directory.user(userId).orElseThrow();
            if (!user.getActive()) {
                return DecisionResult.INACTIVE;
            }
            Request request = requests.lock(steps.selectById(found.getStepId()).getRequestId());
            Step step = steps.selectById(found.getStepId());
            // a reassignment may have removed the approver while we waited for the lock
            if (approvers.selectById(found.getId()) == null) {
                return DecisionResult.UNKNOWN_REFERENCE;
            }
            if (request.getState() != RequestState.PENDING || step.getState() != StepState.OPEN) {
                return DecisionResult.ALREADY_DECIDED;
            }
            found.setDecided(true);
            approvers.updateById(found);
            setState(step, approve ? StepState.APPROVED : StepState.REJECTED);
            record(request, user.getEmail(), channel, approve ? "APPROVED" : "REJECTED", remarks);
            if (!approve) {
                finish(request, RequestState.REJECTED);
            } else {
                Optional<Step> next = steps(request.getId()).stream()
                        .filter(s -> s.getState() == StepState.WAITING).findFirst();
                if (next.isPresent()) {
                    open(request, next.get());
                } else {
                    finish(request, RequestState.APPROVED);
                }
            }
            return DecisionResult.APPLIED;
        });
    }

    /** The request a reference was issued for, if any. */
    public Optional<Long> requestOf(String reference) {
        return Optional.ofNullable(approvers.selectOne(new LambdaQueryWrapper<StepApprover>()
                        .eq(StepApprover::getReferenceHash, Tokens.hash(reference))))
                .map(a -> steps.selectById(a.getStepId()).getRequestId());
    }

    public boolean cancel(long requestId, String actor, String channel) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            Request request = requests.lock(requestId);
            if (request == null || request.getState() != RequestState.PENDING) {
                return false;
            }
            record(request, actor, channel, "CANCELLED", null);
            finish(request, RequestState.CANCELLED);
            return true;
        }));
    }

    /** Replaces the approvers of an undecided step; references issued before stop working. */
    public boolean reassign(long stepId, List<String> emails, String actor) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            Step found = steps.selectById(stepId);
            if (found == null) {
                throw ApiException.notFound();
            }
            Request request = requests.lock(found.getRequestId());
            Step step = steps.selectById(stepId);
            if (request.getState() != RequestState.PENDING
                    || (step.getState() != StepState.OPEN && step.getState() != StepState.WAITING)) {
                throw ApiException.conflict("This step can no longer be changed");
            }
            if (emails == null || emails.isEmpty()) {
                throw ApiException.invalid("A step needs an approver");
            }
            List<User> users = emails.stream().map(email -> directory.activeUser(email)
                    .filter(u -> !u.getId().equals(request.getRequesterId()) && directory.canReply(u.getEmail()))
                    .orElseThrow(() -> ApiException.invalid("Not an active approver for this request: " + email))).toList();
            approvers.delete(new LambdaQueryWrapper<StepApprover>().eq(StepApprover::getStepId, stepId));
            users.stream().map(User::getId).distinct().forEach(id -> addApprover(stepId, id));
            record(request, actor, "admin", "REASSIGNED",
                    "Level " + step.getLevel() + ": " + String.join(", ", users.stream().map(User::getEmail).toList()));
            if (step.getState() == StepState.OPEN) {
                open(request, step);
            }
            return true;
        }));
    }

    public Optional<Request> find(long id) {
        return Optional.ofNullable(requests.selectById(id));
    }

    public List<Request> list(RequestState state, int limit) {
        return requests.selectList(new LambdaQueryWrapper<Request>()
                .eq(state != null, Request::getState, state).orderByDesc(Request::getId)
                .last("limit " + Math.max(1, Math.min(limit, 500))));
    }

    public List<Step> steps(long requestId) {
        return steps.selectList(new LambdaQueryWrapper<Step>()
                .eq(Step::getRequestId, requestId).orderByAsc(Step::getLevel));
    }

    public List<StepApprover> approvers(long stepId) {
        return approvers.selectList(new LambdaQueryWrapper<StepApprover>()
                .eq(StepApprover::getStepId, stepId).orderByAsc(StepApprover::getId));
    }

    public List<History> history(long requestId) {
        return history.selectList(new LambdaQueryWrapper<History>()
                .eq(History::getRequestId, requestId).orderByAsc(History::getId));
    }

    private void addApprover(long stepId, long userId) {
        StepApprover approver = new StepApprover();
        approver.setStepId(stepId);
        approver.setUserId(userId);
        approver.setDecided(false);
        approvers.insert(approver);
    }

    /** Gives each active approver of the step a fresh single-use reference and tells them. */
    private void open(Request request, Step step) {
        setState(step, StepState.OPEN);
        int told = 0;
        for (StepApprover approver : approvers(step.getId())) {
            User user = directory.user(approver.getUserId()).orElseThrow();
            if (user.getActive()) {
                String reference = Tokens.random(16);
                approver.setReferenceHash(Tokens.hash(reference));
                approvers.updateById(approver);
                notifications.approvalNeeded(request, user, reference);
                told++;
            }
        }
        if (told == 0) {
            record(request, "system", "system", "STUCK", "No active approver at level " + step.getLevel());
            notifications.stuck(request);
        }
    }

    private void finish(Request request, RequestState state) {
        for (Step step : steps(request.getId())) {
            if (step.getState() == StepState.OPEN || step.getState() == StepState.WAITING) {
                setState(step, StepState.SKIPPED);
            }
        }
        request.setState(state);
        request.setUpdatedAt(Instant.now());
        requests.updateById(request);
        notifications.finished(request, directory.user(request.getRequesterId()).orElseThrow());
    }

    private void setState(Step step, StepState state) {
        step.setState(state);
        steps.updateById(step);
    }

    private void record(Request request, String actor, String channel, String event, String remarks) {
        History row = new History();
        row.setRequestId(request.getId());
        row.setActor(actor);
        row.setChannel(channel);
        row.setEvent(event);
        row.setRemarks(remarks == null || remarks.isBlank() ? null : remarks.replace("\u0000", ""));
        history.insert(row);
    }
}
