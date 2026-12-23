# Mail Approval Connector: design

Date: 2026-12-23. Status: awaiting approval.

## Intent
A standalone worker that replaces MuleSoft in a `mailto:` approval workflow. It reads approval mails from a service mailbox, forwards each one to the target approval API, and records what happened.

## Goals
- No duplicate approvals from polling, restarts, crashes or concurrent workers.
- Every mail ends in a visible state with a reason.
- Every environment difference is configuration.

## Non-goals and anti-goals
- No visual mapper or workflow engine. No message broker.
- No React console in v1 (v1.1).
- No Microsoft Graph or IMAP reader in v1; the reader sits behind an interface so one can be added.
- Failure even if it "works": a forged sender approves a document, a secret reaches a log, or a mail disappears silently.

## Approaches
| | Approach | Trade-off |
|---|---|---|
| A (chosen) | Spring Boot 3, MyBatis-Plus, one worker | Scheduling, health and admin endpoints come ready; larger image |
| B | Plain Java 21 | Smaller, but scheduling, config and HTTP are hand-built |
| C | Spring Boot, several instances from day one | More operational work than v1 needs |

The user chose A, with Supabase (PostgreSQL) as the database.

## Stack
Java 21, Spring Boot 3, Maven, MyBatis-Plus (optimistic locker), PostgreSQL JDBC, Flyway, Google Gmail API client, JUnit 5. Single container.

## Parts
| Part | Does | Depends on |
|---|---|---|
| `MailSource` (interface), `GmailMailSource` | List candidate mails, fetch one, add a label | Gmail API |
| `ApprovalParser` | Raw mail to payload, or a failure reason; no I/O | config |
| `ApprovalClient` | POST payload, classify the outcome | HTTP |
| `MessageStore` | State, leases, audit | MyBatis-Plus |
| `Poller`, `Dispatcher`, `Labeller` | Scheduled: ingest, send, apply labels | the above |
| `AdminController` | List, inspect, replay | `MessageStore` |

## Ingestion
- Gmail auth: OAuth client plus a refresh token consented as the service mailbox (scope `gmail.modify`), so the worker can reach that mailbox only.
- Search: all mail including Spam (not Trash or Sent), newer than a configurable window (default 14 days), without the processed or error label. All pages are read; mails already stored are skipped.
- `ingest-not-before` (required): older mail is never processed, so a first start cannot re-send what MuleSoft already handled.
- Cut-over: MuleSoft must stop reading the mailbox before the worker starts. The two never run against one mailbox together.
- `/actuator/health` reports down when polling keeps failing (for example an expired token), so monitoring can alert.
- Unique key: (mailbox, Gmail message id).

## Sender checks
- Exactly one `From` address, lowercased, display name removed. Missing or multiple: `PARSE_FAILED`.
- `require-sender-auth` (default on): the topmost `Authentication-Results` header from the configured server id (`mx.google.com`) must show `dmarc=pass`. Otherwise `PARSE_FAILED`.
- Allowed sender domains (required; an empty list stops startup).
- A sender-written `Authentication-Results` header must never count; only one added by the receiving server does. The exact position rule is fixed from a real QA sample before this check is built.
- The target API must still check that the sender may approve that document (STM does).
- Auto-generated mail (`Auto-Submitted` other than `no`, or `Precedence: bulk/auto_reply`) is `PARSE_FAILED`, so an out-of-office reply with `Re:` cannot approve.
- To verify in QA with a real sample: mail sent inside one Workspace domain may carry no DMARC result.

## Parsing
- Strip any run of `Re:`, `Fwd:`, `FW:` prefixes; trim around delimiters.
- Configured rules, first match wins. Each rule has a subject regex with named groups `docNo` and `action`, the `Application_Name` and `Category` to send, and an action map (for example `A` and `APPROVE` to `APPROVE`). Unmatched subject or action: `PARSE_FAILED`.
- Sample rules cover `STM|EDIT VALUE|<doc>|APPROVE` and `<SYSTEM> <TYPE> | <DOC_NO>|<ACTION>`.
- Remarks: the plain-text part (HTML converted to text if there is none), cut at quoted replies (`>` lines, "On ... wrote:", "-----Original Message-----", Outlook header block) and the `-- ` signature marker; length-capped. May be empty.
- Additional Info: optional per rule, a fixed value or a body regex; empty by default.

## Outbound contract
- JSON keys default to `Application_Name`, `Category`, `Document_No`, `Action`, `Additional_Info`, `Remarks`, `Sender_Address`, each renamable in config.
- Auth headers are a configured name-to-value map (default names `client_id`, `client_secret`; nginx needs them allowed or dashed). Values are never logged.
- One payload per mail; comma-separated document numbers are passed through.
- `success` is accepted as boolean or string.

| Response | Result |
|---|---|
| 2xx, `success` true | `COMPLETED` |
| 2xx, `success` false | `BUSINESS_REJECTED`, no automatic retry |
| 429, 5xx, timeout, connection error | `RETRY_PENDING` |
| Other status, or unreadable 2xx body | `DEAD_LETTER` |

Note: STM answers `success:false` for its own internal errors too. Those land in `BUSINESS_REJECTED` and need a manual replay.

## State machine
`RECEIVED` → `SENDING` → `COMPLETED`, `BUSINESS_REJECTED`, `RETRY_PENDING` or `DEAD_LETTER`. `RETRY_PENDING` → `SENDING`. Parsing failure: `PARSE_FAILED`.

- Claim: one atomic update that sets `SENDING`, lease owner, lease expiry, attempt count and `version + 1`, only where id and version match and the row is due. The result is written only if the version still matches.
- Backoff: 30 s, doubling, capped at 30 min, with jitter; `Retry-After` honoured up to the cap. After 8 attempts: `DEAD_LETTER`. All configurable.
- Crash recovery: a `SENDING` row whose lease expired has an unknown outcome. Default `hold`: move it to `DEAD_LETTER` with reason "outcome unknown" for an operator to check and replay. Optional `resend`: retry it.
- Limit: a timeout can also follow a request the API did process. It is retried, as required, so the receiving API must tolerate a repeat (STM ignores already-decided documents).
- Every transition writes an audit row.
- Two separate mails for one document are both sent; the receiving API decides (STM ignores the second). A new target system must be checked for this before it is added.
- v1 sends no reply mail on failure. Failures show as the error label, the admin API and logs.

## Labels
`COMPLETED` gets the processed label. `PARSE_FAILED`, `BUSINESS_REJECTED` and `DEAD_LETTER` get the error label. Labelling is separate from sending and retried until it succeeds, so a label failure never causes a resend.

## Database (Supabase)
- Tables `mail_message` and `mail_audit` in a private schema `mail_bridge`, row level security on, so Supabase's public Data API does not expose them.
- Connect with the session pooler (port 5432) and `sslmode=require`; URL, user and password from environment.
- Stored: ids, sender, subject, parsed fields, remarks, state, reasons. Not the full body.

## Admin endpoints
`/actuator/health`; `GET /admin/messages?state=`; `GET /admin/messages/{id}` with audit; `POST /admin/messages/{id}/replay`. Bearer token from config; endpoints are off if no token is set. Replay is allowed from `PARSE_FAILED` (parses the mail again), `BUSINESS_REJECTED` and `DEAD_LETTER`; never from `COMPLETED` or `SENDING`. Replay resets the attempt count, removes the error label, and is audited.

## Configuration
Environment variables only for secrets and per-environment values: mailbox, API URL, auth headers, database, Gmail credentials, poll interval, label names, rules file. DEV/QA and PRD differ only in these. No real mailbox or endpoint is committed. A missing required value stops startup.

## Testing
JUnit 5 with a fake mail source, a stub HTTP server and an embedded PostgreSQL: subject and body edge cases, sender checks, idempotency, concurrent claims, crash recovery, backoff transitions, `success:false`, replay rules, no secrets in logs. Live Gmail and Supabase need credentials and are a manual QA checklist in the README.

## Left to the builder
Class and column names, log format, Dockerfile details, default length caps.
