# Mail Approval Connector Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A standalone worker that reads approval mails from a service mailbox and forwards each one once to the approval API, with tracked state.

**Architecture:** One Spring Boot process with three scheduled jobs (poll, dispatch, label) over two PostgreSQL tables. Parsing is pure (raw MIME bytes in, payload or reason out); only `MessageStore` changes state.

**Tech Stack:** Java 21, Spring Boot 3, Maven, `mybatis-plus-spring-boot3-starter` 3.5.x, PostgreSQL JDBC, Flyway, Jakarta Mail, `google-api-services-gmail` + `google-auth-library-oauth2-http`, JUnit 5, `io.zonky.test:embedded-postgres`, JDK `HttpServer` as stub API.

**Spec:** `docs/superpowers/specs/2026-12-23-mail-approval-connector-design.md`

## Global Constraints
- States exactly: `RECEIVED`, `PARSE_FAILED`, `SENDING`, `RETRY_PENDING`, `BUSINESS_REJECTED`, `COMPLETED`, `DEAD_LETTER`.
- JSON keys default `Application_Name`, `Category`, `Document_No`, `Action`, `Additional_Info`, `Remarks`, `Sender_Address`; each renamable.
- Auth header values, database password and Gmail tokens never appear in logs, errors, audit rows or endpoints.
- No real mailbox or endpoint committed. Secrets come from environment variables only.
- Schema `mail_bridge`, row level security on both tables.
- Defaults: poll 60 s, search window 14 days, backoff 30 s doubling to 30 min, 8 attempts, crash recovery `hold`, `require-sender-auth` true.
- `ingest-not-before` and allowed sender domains are required.
- Base package `app.mailbridge` (paths below are under `src/main/java/app/mailbridge/`, tests under `src/test/java/app/mailbridge/`).
- Commit steps run only if the user has approved a git repository.

## Review Focus
- A sender-written `Authentication-Results: mx.google.com; dmarc=pass` header: must not be trusted (Task 2).
- Encoded non-ASCII subject, HTML-only body, Chinese reply quoting (`发件人:` block, `写道：`): parsed, quoted text not sent as Remarks (Task 2).
- One mail that cannot be fetched or decoded: the others in that poll are still processed (Task 5).
- Replay pressed twice at once: one send (Tasks 3, 6).
- Database unreachable during a job: the job logs and runs again next cycle; a result that could not be saved ends as "outcome unknown", never a silent resend (Task 5).

---

### Task 1: Project skeleton, configuration, schema
**Files:** Create `pom.xml`, `MailBridgeApplication.java`, `config/BridgeProperties.java`, `src/main/resources/application.yml`, `src/main/resources/db/migration/V1__init.sql`, `.gitignore`; Test `ConfigTest.java`, `support/PostgresTest.java`.

**Interfaces — Produces:**
- `record BridgeProperties(Mail mail, Parser parser, Api api, Dispatch dispatch, Admin admin)` bound from prefix `bridge`, `@Validated`. `Mail(String mailbox, Instant ingestNotBefore, Duration window, Duration pollInterval, String processedLabel, String errorLabel, Gmail gmail)`; `Gmail(String clientId, String clientSecret, String refreshToken)`; `Parser(List<String> allowedSenderDomains, boolean requireSenderAuth, String authServerId, int maxRemarksLength, List<Rule> rules)`; `Rule(String name, String subjectRegex, String applicationName, String category, Map<String,String> actions, String additionalInfo, String additionalInfoRegex)`; `Api(URI url, Map<String,String> headers, Map<String,String> fieldNames, Duration connectTimeout, Duration readTimeout)`; `Dispatch(Duration baseBackoff, Duration maxBackoff, int maxAttempts, Duration lease, CrashRecovery crashRecovery)`, `enum CrashRecovery {HOLD, RESEND}`; `Admin(String token)`.
- `PostgresTest`: abstract `@SpringBootTest` base with one embedded PostgreSQL, tables truncated per test, a complete fake `bridge.*` config, scheduling disabled (`bridge.scheduling=false`).
- Tables: `mail_message(id identity, mailbox, source_id, rfc_message_id, sender, subject, application_name, category, document_no, action, additional_info, remarks, state, reason, attempt_count int default 0, next_attempt_at timestamptz, lease_owner, lease_until timestamptz, label_pending bool default false, clear_error_label bool default false, version int default 0, created_at, updated_at, unique(mailbox, source_id))`; `mail_audit(id identity, message_id fk, from_state, to_state, detail, at timestamptz)`.

- [ ] Test `missingRequiredValueStopsStartup`: context fails for absent mailbox, `ingestNotBefore`, API URL, and empty `allowedSenderDomains`.
- [ ] Test `schemaIsPrivateWithRowSecurity`: both tables are in `mail_bridge` and `pg_class.relrowsecurity` is true.
- [ ] Run `./mvnw -q test`; expect FAIL (classes missing).
- [ ] Implement. `application.yml` maps `bridge.*` to env vars and imports optional `file:${BRIDGE_RULES_FILE}`; sample rules for `STM|EDIT VALUE|<doc>|APPROVE` and `<SYSTEM> <TYPE> | <DOC_NO>|<ACTION>`.
- [ ] Run `./mvnw -q test`; expect PASS. Commit `chore: project skeleton, config and schema`.

### Task 2: Parser
**Files:** Create `parse/ApprovalParser.java`, `parse/SenderVerifier.java`, `parse/RemarksExtractor.java`, `parse/ParseResult.java`, `parse/Approval.java`; Test `parse/*Test.java`.

**Interfaces — Consumes:** `BridgeProperties.Parser`. **Produces:**
- `record Approval(String applicationName, String category, String documentNo, String action, String additionalInfo, String remarks, String senderAddress)`
- `record ParseResult(String rfcMessageId, String sender, String subject, Approval approval, String failure)`; `approval` is null exactly when `failure` is non-null.
- `ParseResult ApprovalParser.parse(byte[] rawMime)`; never throws for bad input.

Sender trust rule: use the first `Authentication-Results` header; trust it only if its server id equals `authServerId` and the nearest `Received` header above it contains `by <authServerId>`; then require `dmarc=pass`. (To be confirmed against a real QA sample.)

- [ ] Subject tests: `parsesStmPipeSubject` (`STM|EDIT VALUE|EV-001|APPROVE`), `parsesReferencePattern` (`ACME PO | 4500012 | REJECT`), `stripsRepeatedPrefixes` (`Re: FW: Fwd: ...`), `trimsAroundDelimiters`, `mapsShortAction` (`A` → `APPROVE`), `failsUnknownSubject`, `failsUnknownAction`, `passesCommaSeparatedDocs`, `decodesEncodedSubject`.
- [ ] Sender tests: `lowercasesAndStripsDisplayName`, `failsMissingFrom`, `failsTwoFromAddresses`, `failsDisallowedDomain` (also `evil-example.com` against allowed `example.com`), `failsWithoutDmarcPass`, `ignoresSenderWrittenAuthHeader`, `ignoresAuthHeaderWithNoGoogleReceived`, `failsAutoSubmitted`, `failsPrecedenceBulk`.
- [ ] Body tests: `takesPlainPart`, `convertsHtmlOnly`, `cutsGtQuotes`, `cutsOnWrote`, `cutsOriginalMessage`, `cutsOutlookHeaderBlock`, `cutsChineseQuote`, `cutsSignature`, `capsLength`, `emptyBodyGivesEmptyRemarks`, `additionalInfoFromRegex`.
- [ ] Run `./mvnw -q test -Dtest='app.mailbridge.parse.*'`; expect FAIL.
- [ ] Implement with Jakarta Mail `MimeMessage`.
- [ ] Run again; expect PASS. Commit `feat: defensive mail parser`.

### Task 3: Message store and state machine
**Files:** Create `store/MailMessage.java`, `store/MailAudit.java`, `store/State.java`, `store/MailMessageMapper.java`, `store/MailAuditMapper.java`, `store/MessageStore.java`, `config/MybatisConfig.java` (optimistic locker); Test `store/MessageStoreTest.java`.

**Interfaces — Consumes:** `ParseResult`. **Produces** (`MessageStore`):
- `boolean exists(String mailbox, String sourceId)`
- `boolean ingest(String mailbox, String sourceId, ParseResult r)` — false if already stored; `RECEIVED` or `PARSE_FAILED`.
- `Optional<MailMessage> claimNext(String owner, Instant now)` — atomic SQL: `SENDING`, lease, `attempt_count+1`, `version+1`; returns the claimed row.
- `boolean finish(MailMessage claimed, State to, String reason, Instant nextAttemptAt)` — false if the version moved.
- `int recoverExpired(Instant now)` — per `crashRecovery`: `HOLD` → `DEAD_LETTER` reason `outcome unknown`; `RESEND` → `RETRY_PENDING`, due now (`DEAD_LETTER` once attempts are used up).
- `boolean replay(long id)`, `boolean replayParsed(long id, ParseResult r)`
- `List<MailMessage> labelPending()`, `void labelled(MailMessage m)`, `List<MailMessage> find(State s, int limit)`, `Optional<MailMessage> byId(long id)`, `List<MailAudit> audit(long id)`

`label_pending` is set on entering `COMPLETED`, `PARSE_FAILED`, `BUSINESS_REJECTED`, `DEAD_LETTER`.

- [ ] Tests: `ingestIsIdempotent`, `claimSetsLeaseAndVersion`, `twentyThreadsClaimOneRowOnce`, `notDueRetryIsNotClaimed`, `staleFinishIsRejected`, `expiredLeaseIsHeldByDefault`, `expiredLeaseResendsWhenConfigured`, `replayAllowedOnlyFromFailedStates` (false for `COMPLETED`, `SENDING`, `RECEIVED`), `replayResetsAttemptsAndAudits`, `concurrentReplaySucceedsOnce`, `everyTransitionIsAudited`.
- [ ] Run `./mvnw -q test -Dtest=MessageStoreTest`; expect FAIL.
- [ ] Implement; `claimNext` is one `UPDATE … WHERE id = (SELECT … FOR UPDATE SKIP LOCKED LIMIT 1) RETURNING *`.
- [ ] Run again; expect PASS. Commit `feat: message store with leases and audit`.

### Task 4: Approval API client and backoff
**Files:** Create `api/ApprovalClient.java`, `api/SendOutcome.java`, `dispatch/Backoff.java`; Test `api/ApprovalClientTest.java`, `dispatch/BackoffTest.java`.

**Interfaces — Consumes:** `Approval`, `BridgeProperties.Api`, `Dispatch`. **Produces:**
- `record SendOutcome(Kind kind, String message, Duration retryAfter)`, `enum Kind {SUCCESS, REJECTED, TRANSIENT, FATAL}`
- `SendOutcome ApprovalClient.send(Approval a)`; never throws.
- `Duration Backoff.delay(int attempt, Duration retryAfter)` — `base*2^(attempt-1)` plus up to 20 % jitter, never above max; a larger `retryAfter` wins, capped.

- [ ] Client tests: `postsDefaultKeysAndHeaders`, `honoursRenamedKeys`, `successBooleanAndString`, `falseIsRejectedWithMessage`, `429And5xxAreTransient` (with `Retry-After`), `timeoutIsTransient`, `connectionRefusedIsTransient`, `401And404AreFatal`, `unreadable2xxIsFatal`, `redirectIsNotFollowed`, `secretsNeverLoggedOrReturned` (stub echoes the secret in its body; assert it is masked).
- [ ] Backoff tests: `doublesFrom30s`, `capsAt30Min`, `honoursRetryAfterUpToCap`.
- [ ] Run; expect FAIL. Implement with `java.net.http.HttpClient`. Run; expect PASS. Commit `feat: approval client and backoff`.

### Task 5: Poll, dispatch, label
**Files:** Create `source/MailSource.java`, `dispatch/Poller.java`, `dispatch/Dispatcher.java`, `dispatch/Labeller.java`; Test `support/FakeMailSource.java`, `dispatch/PipelineTest.java`.

**Interfaces — Consumes:** Tasks 2–4. **Produces:**
- `interface MailSource { List<String> listCandidates(); byte[] fetchRaw(String sourceId); void addLabel(String sourceId, String label); void removeLabel(String sourceId, String label); }`
- `void Poller.poll()`, `void Dispatcher.dispatch()`, `void Labeller.apply()`; `Instant Poller.lastSuccess()`.

`Dispatcher.dispatch()` runs `recoverExpired`, then claims and sends until nothing is due. The lease must exceed connect plus read timeout (startup check).

- [ ] Tests: `approvalIsSentOnceAcrossRepeatedPolls`, `transientThenSuccess`, `deadLetterAfterEightAttempts`, `successFalseIsNotRetriedAndGetsErrorLabel`, `parseFailureGetsErrorLabelAndIsNotSent`, `labelFailureRetriesLabelWithoutResend`, `oneBadMailDoesNotStopThePoll`, `crashAfterSendIsHeldNotResent`, `saveFailureAfterSendIsNotResent`, `leaseShorterThanTimeoutsStopsStartup`.
- [ ] Run `./mvnw -q test -Dtest=PipelineTest`; expect FAIL. Implement; jobs `@Scheduled(fixedDelay…)`, off when `bridge.scheduling=false`. Run; expect PASS. Commit `feat: ingest and dispatch pipeline`.

### Task 6: Admin endpoints and health
**Files:** Create `admin/AdminController.java`, `admin/AdminAuthFilter.java`, `admin/PollingHealthIndicator.java`; Test `admin/AdminTest.java`.

**Interfaces — Consumes:** `MessageStore`, `ApprovalParser`, `MailSource`, `Poller.lastSuccess()`.

- [ ] Tests: `adminIsOffWithoutToken` (404), `wrongTokenIs401`, `listsByState`, `showsAudit`, `replayOfParseFailedRefetchesAndReparses`, `replayOfCompletedIs409`, `replayTwiceSendsOnce`, `replayRemovesErrorLabel`, `healthDownWhenPollingStale` (no success for 5 poll intervals), `healthShowsNoSecrets`.
- [ ] Run; expect FAIL. Implement (constant-time token compare). Run; expect PASS. Commit `feat: admin endpoints and health`.

### Task 7: Gmail source, container, README
**Files:** Create `source/GmailMailSource.java`, `Dockerfile`, `.dockerignore`, `.env.example`, `README.md`; Test `source/GmailMailSourceTest.java`.

**Interfaces — Produces:** `GmailMailSource implements MailSource`, built from a `com.google.api.services.gmail.Gmail` client and `BridgeProperties.Mail`.

Query: `-in:trash -in:sent -in:drafts after:<max(now-window, ingestNotBefore) epoch seconds> -label:"<processed>" -label:"<error>"`, `includeSpamTrash=true`, all pages. Missing labels are created.

- [ ] Tests with the client's `MockHttpTransport`: `queryExcludesLabelsAndOldMail`, `readsAllPages`, `decodesRawUrlSafeBase64`, `createsMissingLabel`, `reusesExistingLabel`.
- [ ] Run; expect FAIL. Implement. Run; expect PASS.
- [ ] Dockerfile: multi-stage, JRE 21, non-root user. README: env variables, Supabase session-pooler URL (`…:5432/postgres?sslmode=require`), Gmail refresh-token setup, cut-over from MuleSoft, replay, manual QA checklist including the header sample.
- [ ] Verify `./mvnw -q verify` passes; `podman build -t mail-bridge .` if Podman can run, else record it as not verified. Commit `feat: gmail source, container and docs`.
