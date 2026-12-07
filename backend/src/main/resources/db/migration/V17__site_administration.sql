-- Contract 0.13.0 (milestone 8, contract/site-administration.md): the audit log screen, the
-- contact form and its messages. Categories need no change of table: the first migration's
-- category table is managed by the super administrator from now on (section 2).
--
-- Module ownership: contact_message and contact_throttle belong to the site administration
-- module; the two indexes serve its reading of audit_event, which stays the audit module's.

-- The person filter of the audit log (3.1): events an account acted in or was acted on, newest
-- first, paged by the event's number.
create index audit_event_by_actor_id on audit_event (actor_account_id, id desc) where actor_account_id is not null;
create index audit_event_by_target_id on audit_event (target_account_id, id desc) where target_account_id is not null;

-- A contact message (section 4, 5): its own record, never an audit event. Deleted at once when
-- the super administrator deletes it (5.3), and by the daily task after the configured number of
-- days (5.4). received_at comes from the application's clock, so tests can move it.
create table contact_message (
    id                      bigint generated always as identity primary key,
    public_id               text collate "C" not null unique check (public_id ~ '^cmsg_[A-Za-z0-9]{22}$'),
    received_at             timestamptz not null,
    name                    text not null check (char_length(name) between 1 and 80),
    email                   text not null check (char_length(email) between 6 and 254),
    topic                   text not null check (topic in ('gift', 'case', 'giving', 'other')),
    gift_reference          text check (gift_reference ~ '^[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$'),
    message                 text not null check (char_length(message) between 10 and 2000),
    locale                  text not null check (locale in ('en', 'fr')),
    -- The account fully signed in when it was sent (D17). Accounts are never deleted: a deleted
    -- donor's row stays as a tombstone, shown as "deleted".
    account_id              bigint references account (id),
    answered_at             timestamptz,
    answered_by_account_id  bigint references account (id),
    constraint contact_message_answered_together check ((answered_at is null) = (answered_by_account_id is null))
);

create index contact_message_newest on contact_message (received_at desc, id desc);
create index contact_message_open_newest on contact_message (received_at desc, id desc) where answered_at is null;

comment on table contact_message is
    'A message of the contact form (contract/site-administration.md 4, 5). Never in the audit log: no audit record holds its text, its sender''s name or address.';

-- The per-address counters of the contact form (4.3): their own table, so their rows are kept
-- at least 25 hours after they last counted (longer than the UTC day's window) while every other
-- counter keeps 2. A keyed hash of the client address, never the address. contact.paused counts,
-- per clock hour, the refusals of the site bound, so that one audit record an hour says it holds
-- (as the brakes of DL 12.3).
create table contact_throttle (
    scope         text not null check (scope in ('contact.address.hour', 'contact.address.day', 'contact.paused')),
    key_hash      bytea not null check (length(key_hash) = 32),
    window_start  timestamptz not null,
    attempts      integer not null check (attempts >= 0),
    counted_at    timestamptz not null,
    primary key (scope, key_hash, window_start)
);

create index contact_throttle_by_counted on contact_throttle (counted_at);

-- The organisers' copy of a contact message (4.5): an outbox category of its own, outside the
-- per-recipient limit of email.md 9, paced in class 3 with the sign-up emails.
alter table email_outbox drop constraint email_outbox_category_check;
alter table email_outbox add constraint email_outbox_category_check
    check (category in ('unsolicited', 'gift', 'notice', 'account', 'operator', 'announcement', 'staff', 'contact'));
