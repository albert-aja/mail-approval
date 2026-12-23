create table mail_message (
    id                 bigint generated always as identity primary key,
    mailbox            text        not null,
    source_id          text        not null,
    rfc_message_id     text,
    sender             text,
    subject            text,
    application_name   text,
    category           text,
    document_no        text,
    action             text,
    additional_info    text,
    remarks            text,
    state              text        not null check (state in ('RECEIVED','PARSE_FAILED','SENDING','RETRY_PENDING','BUSINESS_REJECTED','COMPLETED','DEAD_LETTER')),
    reason             text,
    attempt_count      int         not null default 0,
    next_attempt_at    timestamptz,
    lease_owner        text,
    lease_until        timestamptz,
    label_pending      boolean     not null default false,
    clear_error_label  boolean     not null default false,
    version            int         not null default 0,
    created_at         timestamptz not null default now(),
    updated_at         timestamptz not null default now(),
    unique (mailbox, source_id)
);
create index mail_message_state on mail_message (state, next_attempt_at);

create table mail_audit (
    id         bigint generated always as identity primary key,
    message_id bigint      not null references mail_message (id),
    from_state text,
    to_state   text        not null,
    detail     text,
    at         timestamptz not null default now()
);
create index mail_audit_message on mail_audit (message_id);

-- Supabase exposes some schemas through its Data API; keep these tables closed to it.
alter table mail_message enable row level security;
alter table mail_audit enable row level security;
