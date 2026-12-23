# Approval system

Holds approval requests, emails the approvers, records their decisions from email replies and tells the requester the result.
Design: [docs/superpowers/specs/2026-12-23-approval-system-design.md](docs/superpowers/specs/2026-12-23-approval-system-design.md).

This is part 1 of 3. There is no web screen or application callback yet.

## Build and run

Needs JDK 21 and Maven 3.9. Tests start their own PostgreSQL.

    mvn verify
    java -jar target/approval-system.jar      # reads the APPROVAL_* environment variables
    docker build -t approval-system . && docker run --env-file .env -p 8080:8080 approval-system

Run **one** instance. All variables are listed in [.env.example](.env.example).

## Set up

All `/admin` calls need `Authorization: Bearer $APPROVAL_ADMIN_TOKEN`. Serve them over TLS only.

    POST /admin/users          {"email":"lead@your-domain","name":"Team lead"}
    POST /admin/types          {"code":"PO","name":"Purchase order"}
    POST /admin/rules          {"type":"PO","currency":"USD","min":0,"max":1000,"levels":[["lead@your-domain"]]}
    POST /admin/applications   {"name":"erp","types":["PO"]}      -> clientId and secret, shown once

A rule without `currency` applies whatever the amount. A type has either one such rule, or rules per currency and amount range (`min` included, `max` excluded). `levels` run in order; any one person at a level decides.

## Submit a request

    POST /api/requests
    client-id: ...
    client-secret: ...
    {"type":"PO","title":"Laptops","details":"...","amount":900,"currency":"USD","requester":"someone@your-domain","reference":"ERP-1"}

Repeating a `reference` with the same content returns the same request. `GET /api/requests/REQ-1` shows its state and history; `POST /api/requests/REQ-1/cancel` cancels it. An application is trusted to name the requester correctly, so give each only the types it needs.

## Operate

| Call | For |
|---|---|
| `GET /admin/requests?state=PENDING` | what is waiting, with step ids |
| `POST /admin/requests/REQ-1/cancel` | close a stuck request |
| `POST /admin/steps/{id}/approvers` `{"approvers":[...]}` | replace approvers; old links stop working |
| `POST /admin/users/{id}/deactivate` or `/activate` | deactivating returns the requests that were waiting on them |
| `GET /admin/rules`, `POST /admin/rules/{id}/deactivate` | retire a rule before adding its replacement |
| `GET /admin/applications`, `POST /admin/applications/{id}/secret` or `/deactivate` | rotate or revoke an application |
| `GET /admin/inbound?state=REFUSED` | replies that changed nothing; **`unverified: true` ones got no answer** |
| `GET /admin/outbox?state=FAILED`, `POST /admin/outbox/{id}/retry` | mail that could not be sent |

`/actuator/health` reports `DOWN` when the database is unreachable or the mailbox has not been listed for five poll intervals.

## Supabase and Gmail

Use the Supabase **session pooler** URL with `sslmode=require`. The first start creates the private schema `approval`; do not expose it through the Data API.

In Google Cloud, enable the Gmail API, create an OAuth client with an **internal** consent screen, and authorise it as the service mailbox for `https://www.googleapis.com/auth/gmail.modify` (reads, labels and sends).

## Things to know

- A crash can send an email twice. It cannot record a decision twice.
- Approval links are personal: forwarding one does not let someone else approve.
- Only the Approve and Reject buttons count. An ordinary reply or forward is answered and ignored.
- Approvers must be in an allowed sender domain.
- A requester never approves their own request.

## QA checklist before production

- [ ] **Sender check with real mails** from approvers. In "Show original", the first `Authentication-Results` header must start `mx.google.com;`, hold one `dmarc=pass` with `header.from=<their domain>`, and sit below a `Received:` containing `by mx.google.com`, with only `Received: by 2002:...` hops above that. If not, their approvals are refused and `SenderVerifier` needs revisiting. Do not just turn the check off.
- [ ] A forged `From` from outside changes nothing.
- [ ] Approve and reject from every mail client in use; check remarks and that the links fill in the subject.
- [ ] A forwarded approval mail cannot be used by someone else.
- [ ] The buttons in every mail client open a **new** message, with no `In-Reply-To` header; otherwise genuine decisions are refused.
- [ ] Out-of-office replies change nothing.
- [ ] Logs hold no secret, password, token or approval reference.
