-- Fixes after the independent review of the email milestone (report 69c6888, owner decision of 2026-12-01).

-- ------------------------------------------------------------------ E2: requests are recorded, then handled by the email worker
-- Sign-up, resend and reset write one row here and answer: the same work for every address
-- (contract/email.md 11). The email worker then does what the address calls for, in a
-- transaction of its own, and removes the row. The address is sealed under the outbox key,
-- exactly as an outbox row's recipient; a row never outlives its handling.

create table email_request (
    id              bigint generated always as identity primary key,
    kind            text not null check (kind in ('signup', 'resend', 'reset')),
    locale          text not null check (locale in ('en', 'fr')),
    key_id          text not null,
    address_sealed  bytea not null,
    -- Who asked, for the audit record written when the request is handled (I&S 10.1).
    client_address  text,
    request_id      text,
    created_at      timestamptz not null,
    -- Failed attempts at handling it. After five it is left alone and removed with the stale ones.
    attempts        integer not null default 0
);

comment on table email_request is 'Sign-up, resend and reset requests waiting for the email worker (contract/email.md 11). The address is sealed under the outbox key; a row is removed when handled.';

create trigger email_request_no_truncate before truncate on email_request
    for each statement execute function truncate_only_on_a_disposable_database();

-- ------------------------------------------------------------------ E3: a row is claimed for its send, not locked across it
-- The worker marks a row as being sent and commits before it talks to the mail server, so no
-- transaction and no database connection is held during the SMTP conversation. Should the
-- process stop mid-send, the claim lapses and the row is tried again.

alter table email_outbox add column sending_until timestamptz;

-- ------------------------------------------------------------------ E4: the hourly pace in priority order (contract/email.md 0.8.2, 2.3)
-- 1 account security (reset links, address links, security notices), 2 gift emails, 3 sign-up emails.

alter table email_outbox add column priority smallint not null default 1 check (priority between 1 and 3);
update email_outbox set priority = case
        when kind in ('signup', 'already_registered') then 3
        when category = 'gift' then 2
        else 1 end;
alter table email_outbox alter column priority drop default;

drop index email_outbox_due;
create index email_outbox_due on email_outbox (priority, created_at, id) where sent_at is null and abandoned_at is null;
