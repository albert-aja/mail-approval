# Mail Approval Connector

Reads approval mails from a service mailbox and forwards each one to the approval API. Replaces MuleSoft in the `mailto:` approval workflow.
Design: [docs/superpowers/specs](docs/superpowers/specs/2026-12-23-mail-approval-connector-design.md).

## Build and run

Needs JDK 21 and Maven 3.9. Tests start their own PostgreSQL.

    mvn verify
    java -jar target/mail-bridge.jar          # reads the BRIDGE_* environment variables
    docker build -t mail-bridge .
    docker run --env-file .env -p 8080:8080 -v "$PWD/rules.yml:/app/rules.yml:ro" mail-bridge

Run **one** instance. All variables are listed in [.env.example](.env.example). A missing required value stops startup.

## Rules and overrides

`BRIDGE_RULES_FILE` (default `./rules.yml`) is an extra Spring config file that must define `bridge.parser.rules`; without rules the service does not start. Start from [rules.example.yml](rules.example.yml).

```yaml
bridge:
  parser:
    rules:
      - name: stm-edit-value
        # must define the groups docNo and action
        subject-regex: '(?i)^STM\s*\|\s*EDIT VALUE\s*\|\s*(?<docNo>[^|]+?)\s*\|\s*(?<action>[A-Z]+)$'
        application-name: STM
        category: EDIT VALUE
        actions: {APPROVE: APPROVE, REJECT: REJECT}
        # additional-info: fixed text
        # additional-info-regex: 'Ref:\s*(\S+)'
  api:
    field-names:            # only if the receiver wants other JSON keys
      documentNo: Document No
    headers:                # extra headers; keep the brackets
      '[client-id]': ${BRIDGE_API_CLIENT_ID}
```

nginx drops headers containing `_` unless `underscores_in_headers on`; the last lines send a dashed form as well.

## Supabase

Use the **session pooler** URL (port 5432) with `sslmode=require`. The first start creates the private schema `mail_bridge` with row level security on. Do not add it to the Data API's exposed schemas.

## Gmail access

1. In Google Cloud, enable the Gmail API and create an OAuth client (Desktop app) with an **internal** consent screen, so the refresh token does not expire.
2. Signed in as the service mailbox, authorise the client for `https://www.googleapis.com/auth/gmail.modify` and keep the refresh token.
3. Put the client id, secret and refresh token in the `BRIDGE_GMAIL_*` variables.

## Cut-over from MuleSoft

1. Stop the MuleSoft flow. The two must never read one mailbox at the same time.
2. Set `BRIDGE_INGEST_NOT_BEFORE` to that moment.
3. Start this service. Mail that MuleSoft had not handled before that moment needs manual follow-up.

## Operating

| State | Meaning | Mailbox label | What to do |
|---|---|---|---|
| `RECEIVED`, `SENDING`, `RETRY_PENDING` | in progress | none | nothing |
| `COMPLETED` | API accepted | processed | nothing |
| `PARSE_FAILED` | not understood or sender not trusted | error | fix the rule, then replay |
| `BUSINESS_REJECTED` | API answered `success: false` (STM also does this for its own errors) | error | check the reason, replay if it was a fault |
| `DEAD_LETTER` | gave up, or outcome unknown | error | **check the target system first**, then replay |

With `BRIDGE_ADMIN_TOKEN` set:

    curl -H "Authorization: Bearer $TOKEN" localhost:8080/admin/messages?state=DEAD_LETTER
    curl -H "Authorization: Bearer $TOKEN" localhost:8080/admin/messages/12
    curl -H "Authorization: Bearer $TOKEN" -X POST localhost:8080/admin/messages/12/replay

Serve these over TLS only. `/actuator/health` reports `DOWN` when the database is unreachable or the mailbox has not been listed for five poll intervals. There are no failure e-mails: alert on health, and watch the error label.

## Things to know

- A timeout can follow a request the API did process. It is retried, so **the receiving API must tolerate a repeat**.
- Two separate mails for one document are both sent; the API decides.
- `Re:`, `Fwd:`, `回复:`, `转发:` and similar are stripped, so forwarding an approval mail to the mailbox counts as approving it.
- Allowed domains match exactly; list each subdomain.
- The API must check that the sender may approve the document.
- A mail that cannot be read for 10 polls is stored as `PARSE_FAILED`.
- If the Gmail token belongs to another account than `BRIDGE_MAILBOX`, nothing is read and health goes down.

## QA checklist before production

- [ ] **Sender check, with real mails** (external, same-domain and any relay route). Open "Show original". The first `Authentication-Results` header must start `mx.google.com;`, hold one `dmarc=pass` with `header.from=<sender domain>`, and sit below a `Received:` containing `by mx.google.com`, with only `Received: by 2002:...` hops above that. Mail sent inside one Workspace domain may not: if so, it will be `PARSE_FAILED`, and the rule in `SenderVerifier` needs revisiting. Do not simply turn the check off.
- [ ] A forged `From` from outside is `PARSE_FAILED`.
- [ ] Approve and reject from each mail client in use; check the remarks.
- [ ] Out-of-office reply is not approved.
- [ ] API down, then up: the message retries and completes once.
- [ ] Kill the process while sending: the message is held as outcome unknown.
- [ ] Labels appear; labelled mail is not read again.
- [ ] Logs contain no client secret, database password or Gmail token.
