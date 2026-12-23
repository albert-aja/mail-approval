# Approval System Part 1 (Core) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Requests submitted by API are emailed to the right approvers, decided by email reply, and the result is emailed back.

**Architecture:** One Spring Boot application. `RequestService` is the only code that changes a request; inbound replies and APIs call it. Outgoing mail is written to an outbox in the same transaction and sent by a job.

**Tech Stack:** As in the existing project: Java 21, Spring Boot 3.5, MyBatis-Plus, Flyway, PostgreSQL, Gmail API, Jakarta Mail, JUnit 5, embedded PostgreSQL.

**Spec:** `docs/superpowers/specs/2026-12-23-approval-system-design.md`

## Global Constraints
- Base package becomes `app.approval`, config prefix `approval`, env prefix `APPROVAL_`, schema `approval` with row level security on every table.
- Request: `PENDING`, `APPROVED`, `REJECTED`, `CANCELLED`. Step: `WAITING`, `OPEN`, `APPROVED`, `REJECTED`, `SKIPPED`. Inbound: `RECEIVED`, `APPLIED`, `REFUSED`. Outbox: `PENDING`, `SENDING`, `SENT`, `FAILED`.
- Reply subject: `APPROVE REQ-1042 [<reference>]` or `REJECT …`; reference is 128 random bits, base64url, stored only as SHA-256.
- Outbox: backoff 30 s doubling to 30 min, `FAILED` after 8 attempts.
- Application secrets and references never appear in logs or API responses.
- Every change to a request writes a `history` row (who, how, what, remarks, when). History rows are never updated or deleted.
- No real mailbox, address or endpoint in the repository (it may be public).

## Review Focus
- The same reply mail delivered twice, or two approvers replying at once: one decision (Tasks 3, 6).
- A reply forwarded by, or a reference copied to, another known user: refused (Task 6).
- A mail client that rewrites the subject (prefixes, line folding, `%5B` left encoded): still read or clearly refused (Task 6).
- An approver deactivated after the mail went out: refused, and the admin sees the request is stuck (Tasks 3, 6).
- Request title or details containing HTML or line breaks: cannot inject mail headers or markup (Task 5).

---

### Task 1: Rename, remove the forwarder, new schema
**Files:** Move `src/*/java/app/mailbridge` → `app/approval`; delete `api/`, `dispatch/Dispatcher.java`, `dispatch/Poller.java`, `dispatch/Labeller.java`, `store/`, subject-rule code in `parse/`, `rules.example.yml` and their tests; rewrite `db/migration/V1__init.sql`, `config/ApprovalProperties.java`, `application.yml`, `pom.xml` (artifact `approval-system`).

**Interfaces — Produces:**
- `record ApprovalProperties(Mail mail, Sender sender, Outbox outbox, Admin admin)`; `Mail(String mailbox, Instant ingestNotBefore, Duration window, Duration pollInterval, String processedLabel, String errorLabel, Gmail gmail)`; `Sender(List<String> allowedDomains, boolean requireAuth, String authServerId, int maxRemarksLength)`; `Outbox(Duration baseBackoff, Duration maxBackoff, int maxAttempts, Duration lease)`; `Admin(String token, List<String> emails)`.
- Tables: `app_user(id, email unique lowercase, name, admin bool, active bool)`, `application(id, name, client_id unique, secret_hash, callback_url, active)`, `application_type(application_id, type_id)`, `request_type(id, code unique, name)`, `rule(id, type_id, currency null, min_amount null, max_amount null, active)`, `rule_level(rule_id, level, user_id)`, `request(id, type_id, title, details, amount, currency, requester_id, application_id, app_reference, state, content_hash, version, created_at, updated_at, unique(application_id, app_reference))`, `step(id, request_id, level, state)`, `step_approver(id, step_id, user_id, reference_hash unique, decided bool)`, `history(id, request_id, actor, channel, event, remarks, at)`, `outbox(id, kind, recipient, subject, body_text, body_html, state, attempts, next_attempt_at, lease_until, version, request_id)`, `inbound(id, mailbox, source_id, sender, subject, state, reason, unverified bool, label_pending bool, at, unique(mailbox, source_id))`.

- [ ] Test `schemaIsPrivateWithRowSecurity` covers every table above; `ConfigTest` missing mailbox, cut-off or allowed domains stops startup.
- [ ] Run `mvn -q test`; expect FAIL. Implement. Run; expect PASS (sender and remarks tests still pass). Commit `refactor: replace the forwarder with the approval system skeleton`.

### Task 2: Users, applications, types, rules
**Files:** Create `directory/DirectoryService.java`, `directory/DirectoryAdminController.java`, entities and mappers under `directory/`; move `AdminAuth` to `web/AdminAuth.java`. Test `directory/DirectoryTest.java`.

**Interfaces — Produces:**
- `User createUser(String email, String name, boolean admin)`, `Optional<User> activeUser(String email)`, `DeactivationResult deactivate(long userId)` (lists pending request ids waiting on the user)
- `ApplicationCreated createApplication(String name, List<String> typeCodes, URI callbackUrl)` (secret returned once), `Optional<Application> authenticate(String clientId, String secret)`
- `long createType(String code, String name)`, `long createRule(RuleSpec spec)`; `record RuleSpec(String typeCode, String currency, BigDecimal min, BigDecimal max, List<List<String>> levels)`
- `List<List<Long>> levelsFor(long typeId, BigDecimal amount, String currency)`; throws `NoRule` or `AmbiguousRule`
- `/admin/users`, `/admin/applications`, `/admin/types`, `/admin/rules` (bearer admin token); addresses in `approval.admin.emails` become admin users at start.

- [ ] Tests: `adminApiNeedsToken`, `emailIsLowercasedAndUnique`, `secretIsStoredHashed`, `selectsRuleByAmountAndCurrency`, `amountlessRuleMatchesAmountlessRequest`, `unknownCurrencyHasNoRule`, `overlappingRulesAreRefusedOnCreate`, `mixedAmountlessAndAmountRulesAreRefused`, `boundsAreInclusiveMinExclusiveMax`, `deactivationListsWaitingRequests`, `configuredAdminsAreCreated`.
- [ ] Run; expect FAIL. Implement. Run; expect PASS. Commit `feat: directory of users, applications and rules`.

### Task 3: Request lifecycle
**Files:** Create `request/RequestService.java`, `request/RequestState.java`, `request/StepState.java`, entities and mappers, `request/Notifications.java`. Test `request/RequestServiceTest.java`.

**Interfaces — Consumes:** Task 2. **Produces:**
- `record NewRequest(String typeCode, String title, String details, BigDecimal amount, String currency, String requesterEmail, Long applicationId, String appReference)`
- `Request submit(NewRequest n)` — throws `Invalid`, `Conflict`
- `DecisionResult decide(String reference, long userId, boolean approve, String remarks, String channel)`; `enum DecisionResult {APPLIED, UNKNOWN_REFERENCE, NOT_YOURS, ALREADY_DECIDED, INACTIVE}`
- `boolean cancel(long requestId, String actor, String channel)`; `boolean reassign(long stepId, List<String> emails, String actor)`
- `interface Notifications { void approvalNeeded(Request r, User approver, String reference); void finished(Request r, User requester); }` — called inside the transaction.

`decide`, `cancel`, `reassign` lock the request row (`select … for update`) before reading state.

- [ ] Tests: `opensOnlyLevelOne`, `approveOpensNextLevel`, `lastApprovalCompletes`, `rejectSkipsRemainingLevels`, `firstDecisionAtALevelWins`, `twentyConcurrentDecisionsApplyOnce`, `cancelRacingApproveAppliesOne`, `referenceWorksOnlyForItsUser`, `referenceIsSingleUse`, `requesterIsRemovedFromApprovers`, `emptyLevelRefusesSubmission`, `ruleChangeDoesNotAffectExistingRequest`, `sameAppReferenceReturnsSameRequest`, `differentContentSameReferenceConflicts`, `reassignIssuesNewReferencesAndVoidsOld`, `notificationFailureRollsBackTheChange`, `historyRecordsEveryChange`.
- [ ] Run; expect FAIL. Implement. Run; expect PASS. Commit `feat: request lifecycle`.

### Task 4: Application API
**Files:** Create `web/RequestApiController.java`, `web/ApplicationAuth.java`, `web/AdminRequestController.java`. Test `web/RequestApiTest.java`.

**Interfaces — Produces:** `POST /api/requests`, `GET /api/requests/{number}`, `POST /api/requests/{number}/cancel` (headers `client-id`, `client-secret`); `GET /admin/requests`, `GET /admin/requests/{number}`, `POST /admin/requests/{number}/cancel`, `POST /admin/steps/{id}/approvers`.

- [ ] Tests: `wrongSecretIs401`, `submitReturnsNumber`, `disallowedTypeIs403`, `unknownRequesterIs422`, `noRuleIs422WithReason`, `repeatReturns200SameNumber`, `changedRepeatIs409`, `otherApplicationCannotReadOrCancel` (404), `responsesCarryNoReferences`, `adminCanCancelAndReassign`, `oversizedDetailsAre422` (10,000 characters).
- [ ] Run; expect FAIL. Implement. Run; expect PASS. Commit `feat: request API`.

### Task 5: Outgoing mail
**Files:** Create `mail/MailSender.java`, `mail/MailComposer.java`, `mail/Outbox.java`, `mail/OutboxJob.java`, `mail/GmailMailSource.java` (moved; adds sending). Test `mail/OutboxTest.java`, `mail/MailComposerTest.java`.

**Interfaces — Consumes:** `Notifications`, `Backoff`. **Produces:**
- `interface MailSender { void send(byte[] rawMime) throws IOException; }`
- `Outbox implements Notifications`, plus `void refusal(String recipient, String reason)`
- Mails carry `Auto-Submitted: auto-generated`; the body is cleared once `SENT`. `GET /admin/outbox?state=FAILED`, `POST /admin/outbox/{id}/retry`.

- [ ] Tests: `approvalMailHasFullDetailsAndBothLinks`, `linksEncodeSubjectWithReference`, `detailsAreHtmlEscaped`, `newlinesInTitleCannotAddHeaders`, `sentOnceAcrossRepeatedRuns`, `failureBacksOffThenFailsAfterEight`, `expiredLeaseIsResent`, `bodyIsClearedAfterSend`, `resultMailGoesToRequester`, `retryResendsFailedMail`.
- [ ] Run; expect FAIL. Implement. Run; expect PASS. Commit `feat: outbox and approval mails`.

### Task 6: Email replies
**Files:** Create `inbound/ReplyParser.java`, `inbound/ReplyProcessor.java`, `inbound/InboundPoller.java`, `inbound/Labeller.java`; keep `parse/SenderVerifier.java`, `parse/RemarksExtractor.java`. Test `inbound/ReplyParserTest.java`, `inbound/ReplyFlowTest.java`.

**Interfaces — Consumes:** `RequestService.decide`, `Outbox.refusal`, `MailSource`. **Produces:**
- `record Reply(String sender, String subject, Boolean approve, String reference, String remarks, String failure, boolean senderVerified, boolean auto)`; `Reply ReplyParser.parse(byte[] rawMime)`
- `ReplyProcessor.process(String sourceId, byte[] rawMime)` — inbound row and decision in one transaction.

Refusal answers only when `senderVerified && !auto` and the sender is an active or known user. Unverified refusals set `unverified`; `GET /admin/inbound?state=REFUSED` lists them.

- [ ] Tests: `approveAndRejectByReply`, `remarksComeFromBody`, `prefixedAndFoldedSubjectIsRead`, `unreadableSubjectIsRefused`, `unverifiedSenderIsRefusedSilently`, `forwardedReferenceFromAnotherUserIsRefused`, `unknownSenderGetsNoAnswer`, `autoReplyGetsNoAnswer`, `alreadyDecidedGetsAnswer`, `deactivatedApproverIsRefused`, `sameMailTwiceAppliesOnce`, `crashBeforeCommitReappliesOnce`, `oneUnreadableMailDoesNotBlockOthers`, `unreadableAfterTenPollsIsRecorded`, `labelsFollowTheOutcome`.
- [ ] Run; expect FAIL. Implement. Run; expect PASS. Commit `feat: decide by email reply`.

### Task 7: Operations and documentation
**Files:** Modify `web/PollingHealthIndicator.java`, `Dockerfile`, `.env.example`, `README.md`, `docs/IDEAS.md`. Test `EndToEndTest.java`.

- [ ] Test `submitEmailReplyResult`: two-level request through the HTTP API, both replies built from the sent mails' `mailto:` links, result mail to the requester. Test health down when polling is stale.
- [ ] Run; expect FAIL or PASS with a reason recorded. Update the documents (setup, first users and rules with `curl`, QA checklist including real header samples). `mvn -q verify` passes; smoke-start the jar with `APPROVAL_*` variables; `podman build` if available. Commit `docs: operate the approval system`.
