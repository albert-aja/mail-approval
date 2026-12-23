# Approval system: design

Date: 2026-12-23. Status: awaiting approval.
Supersedes `2026-12-23-mail-approval-connector-design.md`.

## Intent
A standalone system that holds approval requests, decides who must approve them, collects decisions by email or web, and tells the requester and the calling application the result. It needs no external approval API.

## Goals
- A decision is recorded once, only from the person it was asked of.
- An approver can decide from their mail client without signing in.
- Every request shows who decided what, when, how, and with which remarks.
- Nobody waits silently: results and refused replies are reported back.

## Non-goals (first version)
Delegation, reminders, escalation, expiry, "everyone at a level must approve", parallel levels, a visual workflow designer, mobile app, message broker.

## Approaches
| | Approach | Trade-off |
|---|---|---|
| A (chosen) | One Spring Boot application serving API, web screen and mail jobs; one database | Simplest to run; parts scale together |
| B | Separate API, mail worker and web services | Scales separately; more deployment work than this load justifies |
| C | A workflow engine (Flowable, Camunda) | Rich flows; heavy for sequential levels and hard to shape around email |

## Stack
Java 21, Spring Boot 3, MyBatis-Plus, Flyway, Supabase (PostgreSQL), Gmail API for receiving and sending, React with TypeScript built into the same container. One instance.

## Concepts
| Term | Meaning |
|---|---|
| User | Email, name, roles (`ADMIN`, or ordinary), active flag |
| Application | A calling system: name, client id, hashed secret, callback URL, allowed request types |
| Request type | For example "Purchase order" |
| Rule | For one request type: ordered levels, each with one or more approvers. Either one rule without amounts, or one rule per currency and amount range. No currency conversion |
| Request | Type, title, details, amount and currency (optional), attachments, requester, source application and its reference |
| Step | One level of one request |

## Flow
1. A request arrives by API or web form. The matching rule is found and its levels are copied onto the request, so later rule changes do not affect it. No match, or ambiguous rules: the submission is refused with the reason.
2. Level 1 opens. Each approver gets their own email.
3. The first decision at a level counts. Approve opens the next level, or completes the request. Reject ends it.
4. The requester is emailed the result; the calling application gets a callback.

Request: `PENDING` → `APPROVED`, `REJECTED` or `CANCELLED` (by the requester, while pending).
Step: `WAITING` → `OPEN` → `APPROVED` or `REJECTED`; `SKIPPED` when the request ends first.

The requester cannot approve their own request: they are removed from its approvers, and a level left empty refuses the submission.

Every approve, reject and cancel, from web or mail, goes through one locked state change on the request, so two cannot both succeed.

If a pending request can no longer be decided (for example its approvers have left), an administrator can cancel it or replace the approvers of a step; both are recorded in its history. Deactivating a user lists the pending requests waiting on them.

## Email decisions
- Each approver and level gets a random single-use reference. The mail carries the full request details and has **Approve** and **Reject** `mailto:` links whose subject carries the action, request number and reference, for example `APPROVE REQ-1042 [k7Qm9x…]`. Remarks go in the body.
- A reply is applied only if all hold: the sender passes the DMARC check already built; the reference exists; the sender is the approver it was issued to; that step is still open; the user is active.
- So a forwarded approval mail cannot be used by another person.
- A reply or forward (subject prefix, `In-Reply-To` or `References`) is never a decision, even from the right person.
- A reply refused because the sender could not be verified is shown to the administrator, since it cannot safely be answered.
- A refused reply gets an answer saying why (already decided, not yours, unreadable), only when the sender passed the DMARC check, is a known user, and the mail is not auto-generated. This stops loops and backscatter.
- Inbound mail keeps its audit trail: `RECEIVED` → `APPLIED` or `REFUSED` with a reason. Applying a decision and marking the mail happen in one database transaction, so a crash cannot apply it twice.

## Outgoing mail and callbacks
- Written to an outbox in the same transaction as the change that causes them, then sent by a job with backoff; after 8 failures they are marked failed and shown to the administrator.
- Delivery is at least once: a crash can repeat an email or callback, never a decision.
- Callback: JSON with request number, the application's reference, result, decisions and a signature (HMAC with the application's callback key). Receivers must ignore repeats.

## API for applications
Client id and secret headers. `POST /api/requests` (an application reference is unique per application, enforced by the database: an identical repeat returns the same request, a different one is refused), `GET /api/requests/{number}`, `POST /api/requests/{number}/cancel`. The requester is named by email and must be a known user; the application is trusted to name them truthfully, limited to its allowed request types. An application can read and cancel only requests it created.

## Web screen
- Sign-in with Google Workspace (OpenID Connect). Only known, active users get in. Administrators listed in configuration are created at first start.
- My pending approvals (approve or reject with remarks), my requests, new request, request detail with history.
- Administrator: users, request types and rules, applications, failed mail and callbacks with retry.
- A user sees a request only if they raised it, are or were its approver, or are an administrator.

## Data and attachments
Private schema `mail_bridge` renamed to `approval`, row level security on. Attachments stored in the database, at most 10 MB per request; emails link to the web screen instead of attaching them. History is never edited or deleted by the application.

## Reuse and removal
Reused: sender check, remarks extraction, Gmail reading and labels, leases and optimistic locking, health, container. Removed: the outbound approval API client, configured subject rules and their states. Nothing has been deployed, so the database schema starts fresh.

## Delivery in three parts, each usable
1. **Core:** users, rules and applications (managed by an admin API protected by the existing admin token, recorded in history as "admin token"), request API, approval emails, reply handling, result emails.
2. **Web:** sign-in, approver and requester screens, administrator screens.
3. **Integration extras:** callbacks, attachments.

Each part gets its own implementation plan.

## Testing
As today: embedded PostgreSQL, fake mail source and sender, stub callback server. Cases include forged and forwarded replies, two approvers replying at once, repeated mail, crash between steps, rule selection, and access to other people's requests. Live Gmail, Google sign-in and Supabase are a manual checklist.

## Needed from the owner before production
Google Cloud OAuth clients (mailbox and sign-in), Supabase credentials and a public HTTPS address. Real mail headers from approvers are needed **before part 1 is built**, to confirm the sender check.

## Left to the builder
Table and endpoint details beyond the above, screen layout, request number format, email wording.
