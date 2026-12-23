create table app_user (
    id      bigint generated always as identity primary key,
    email   text    not null unique check (email = lower(email)),
    name    text    not null,
    admin   boolean not null default false,
    active  boolean not null default true
);
create table request_type (
    id    bigint generated always as identity primary key,
    code  text not null unique,
    name  text not null
);
create table application (
    id            bigint generated always as identity primary key,
    name          text    not null,
    client_id     text    not null unique,
    secret_hash   text    not null,
    callback_url  text,
    active        boolean not null default true
);
create table application_type (
    application_id bigint not null references application (id),
    type_id        bigint not null references request_type (id),
    primary key (application_id, type_id)
);
create table rule (
    id         bigint generated always as identity primary key,
    type_id    bigint  not null references request_type (id),
    currency   text,
    min_amount numeric(19, 4),
    max_amount numeric(19, 4),
    active     boolean not null default true
);
create table rule_level (
    rule_id bigint not null references rule (id),
    level   int    not null,
    user_id bigint not null references app_user (id),
    primary key (rule_id, level, user_id)
);
create table request (
    id             bigint generated always as identity primary key,
    type_id        bigint      not null references request_type (id),
    title          text        not null,
    details        text        not null default '',
    amount         numeric(19, 4),
    currency       text,
    requester_id   bigint      not null references app_user (id),
    application_id bigint references application (id),
    app_reference  text,
    state          text        not null check (state in ('PENDING','APPROVED','REJECTED','CANCELLED')),
    content_hash   text        not null,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now(),
    unique (application_id, app_reference)
);
create table step (
    id         bigint generated always as identity primary key,
    request_id bigint not null references request (id),
    level      int    not null,
    state      text   not null check (state in ('WAITING','OPEN','APPROVED','REJECTED','SKIPPED')),
    unique (request_id, level)
);
create table step_approver (
    id             bigint generated always as identity primary key,
    step_id        bigint  not null references step (id),
    user_id        bigint  not null references app_user (id),
    reference_hash text unique,
    decided        boolean not null default false,
    unique (step_id, user_id)
);
create table history (
    id         bigint generated always as identity primary key,
    request_id bigint      not null references request (id),
    actor      text        not null,
    channel    text        not null,
    event      text        not null,
    remarks    text,
    at         timestamptz not null default now()
);
create table outbox (
    id              bigint generated always as identity primary key,
    kind            text        not null,
    recipient       text        not null,
    subject         text        not null,
    body_text       text,
    body_html       text,
    state           text        not null default 'PENDING' check (state in ('PENDING','SENDING','SENT','FAILED')),
    attempts        int         not null default 0,
    next_attempt_at timestamptz not null default now(),
    lease_until     timestamptz,
    request_id      bigint references request (id),
    created_at      timestamptz not null default now()
);
create index outbox_due on outbox (state, next_attempt_at);
create table inbound (
    id            bigint generated always as identity primary key,
    mailbox       text        not null,
    source_id     text        not null,
    sender        text,
    subject       text,
    state         text        not null check (state in ('RECEIVED','APPLIED','REFUSED')),
    reason        text,
    unverified    boolean     not null default false,
    label_pending boolean     not null default true,
    at            timestamptz not null default now(),
    unique (mailbox, source_id)
);

-- Supabase exposes some schemas through its Data API; keep these tables closed to it.
alter table app_user enable row level security;
alter table application enable row level security;
alter table application_type enable row level security;
alter table request_type enable row level security;
alter table rule enable row level security;
alter table rule_level enable row level security;
alter table request enable row level security;
alter table step enable row level security;
alter table step_approver enable row level security;
alter table history enable row level security;
alter table outbox enable row level security;
alter table inbound enable row level security;
