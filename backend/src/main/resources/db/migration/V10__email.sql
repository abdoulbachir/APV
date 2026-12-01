-- Email (contract 0.8.0, contract/email.md).
--
-- 1. Sign-up creates no account until the emailed link is used with the password chosen at
--    sign-up (section 4): pending sign-ups.
-- 2. Every emailed link's token, stored as a keyed hash (section 3).
-- 3. The outbox: one row per message, written in the transaction of the change, sent by a
--    worker; recipient and message encrypted, erased once sent (section 2.2).
-- 4. Guest addresses that opted out of gift emails, as keyed hashes (section 6.3).
-- 5. The account's gift-email preference; a guest's address for gift emails and the language
--    a gift was reported in; the gift events waiting out their hold (section 6).


-- ------------------------------------------------------------------ 1. pending sign-ups

create table pending_signup (
    id                bigint generated always as identity primary key,
    email             text not null check (char_length(email) between 6 and 254),
    email_normalized  text collate "C" not null check (email_normalized = lower(email_normalized)),
    display_name      text not null check (char_length(display_name) between 1 and 80),
    locale            text not null check (locale in ('en', 'fr')),
    password_hash     text not null,
    wrong_passwords   integer not null default 0 check (wrong_passwords between 0 and 5),
    created_at        timestamptz not null,
    expires_at        timestamptz not null,
    constraint pending_signup_expires_after_creation check (expires_at > created_at)
);

create index pending_signup_by_address on pending_signup (email_normalized, created_at);
create index pending_signup_by_expiry on pending_signup (expires_at);

comment on table pending_signup is 'A sign-up waiting for its emailed link (contract/email.md 4.1). Not an account: grants nothing, holds nothing after 24 hours. At most three per address.';


-- ------------------------------------------------------------------ 2. links

create table email_link (
    id                    bigint generated always as identity primary key,
    -- HMAC-SHA-256 of the token under the key derived for the label below. Never the token.
    token_hash            bytea not null unique check (length(token_hash) = 32),
    key_label             text not null check (key_label = 'apv/email-link/v1'),
    purpose               text not null check (purpose in ('signup', 'reset', 'change', 'prove', 'opt_out')),
    pending_signup_id     bigint references pending_signup (id) on delete cascade,
    account_id            bigint references account (id),
    -- A gift of the donations module, named by its internal number only (opt-out links).
    gift_id               bigint,
    -- The keyed hash of the address an opt-out link stops (contract/email.md 6.3).
    address_hash          bytea check (length(address_hash) = 32),
    -- The new address of a change link.
    new_email             text,
    new_email_normalized  text collate "C",
    created_at            timestamptz not null,
    expires_at            timestamptz,
    used_at               timestamptz,
    invalidated_at        timestamptz,
    constraint email_link_subject check (
        (purpose = 'signup' and pending_signup_id is not null and account_id is null and gift_id is null)
        or (purpose in ('reset', 'prove') and account_id is not null and pending_signup_id is null and gift_id is null and new_email is null)
        or (purpose = 'change' and account_id is not null and new_email is not null and new_email_normalized is not null and pending_signup_id is null)
        or (purpose = 'opt_out' and gift_id is not null and address_hash is not null and pending_signup_id is null and account_id is null and expires_at is null)),
    constraint email_link_lifetime check (purpose = 'opt_out' or expires_at > created_at)
);

create index email_link_by_account on email_link (account_id) where account_id is not null;
create index email_link_by_gift on email_link (gift_id) where gift_id is not null;
create index email_link_by_new_address on email_link (new_email_normalized) where new_email_normalized is not null;

comment on table email_link is 'Every emailed link (contract/email.md 3). The token is 256 random bits; only its keyed hash is stored, under a key that is not in the database.';


-- ------------------------------------------------------------------ 3. the outbox

create table email_outbox (
    id                bigint generated always as identity primary key,
    kind              text not null,
    -- How the per-recipient limits of contract/email.md 9 count it.
    category          text not null check (category in ('unsolicited', 'gift', 'notice', 'account', 'operator')),
    locale            text not null check (locale in ('en', 'fr')),
    -- Keyed hash of the recipient address, for the per-recipient limits. Never the address.
    recipient_hash    bytea not null check (length(recipient_hash) = 32),
    account_id        bigint references account (id),
    gift_id           bigint,
    -- The link the message carries. A link removed with its pending sign-up leaves null here, and
    -- a message that needs its link is then never sent (link_required).
    link_id           bigint references email_link (id) on delete set null,
    link_required     boolean not null default false,
    message_id        text not null unique,
    -- AES-256-GCM under the outbox key named by key_id; null once sent or abandoned.
    key_id            text,
    recipient_sealed  bytea,
    message_sealed    bytea,
    created_at        timestamptz not null,
    not_before        timestamptz not null,
    attempts          integer not null default 0,
    last_attempt_at   timestamptz,
    last_failure      text check (last_failure in ('connection', 'timeout', 'tls', 'temporary', 'permanent', 'other')),
    sent_at           timestamptz,
    abandoned_at      timestamptz,
    abandon_reason    text check (abandon_reason in ('permanent_failure', 'link_dead', 'too_old', 'key_missing', 'account_gone')),
    constraint email_outbox_sealed_until_done check (
        (sent_at is null and abandoned_at is null and key_id is not null and recipient_sealed is not null and message_sealed is not null)
        or ((sent_at is not null or abandoned_at is not null) and recipient_sealed is null and message_sealed is null)),
    constraint email_outbox_done_once check (sent_at is null or abandoned_at is null)
);

create index email_outbox_due on email_outbox (not_before) where sent_at is null and abandoned_at is null;
create index email_outbox_by_recipient on email_outbox (recipient_hash, created_at);
create index email_outbox_done on email_outbox (coalesce(sent_at, abandoned_at)) where sent_at is not null or abandoned_at is not null;

comment on table email_outbox is 'Messages waiting to be sent, and for 30 days the record that they were (contract/email.md 2.2). The recipient and the message are encrypted and erased once sent.';


-- ------------------------------------------------------------------ 4. suppression

create table email_suppression (
    address_hash  bytea primary key check (length(address_hash) = 32),
    since         timestamptz not null
);

comment on table email_suppression is 'Keyed hashes of guest addresses that stopped gift emails (contract/email.md 6.3). Never the address.';


-- ------------------------------------------------------------------ 5. preferences and gifts

alter table account add column gift_emails boolean not null default true;

comment on column account.gift_emails is 'Gift emails on or off (contract/email.md 6.1). Sent only once the address is proved.';
comment on column account.locale is 'The language of the account''s emails; follows the language of its last signed-in use (contract/email.md 2.5).';

alter table donation add column updates_email text check (updates_email is null or char_length(updates_email) between 6 and 254);
alter table donation add column report_language text check (report_language in ('en', 'fr'));

comment on column donation.updates_email is 'A guest''s opt-in address for gift emails (contract/email.md 6.1). Private; erased with the other private details and when the gift is claimed.';
comment on column donation.report_language is 'The language of the page the gift was reported from: the language of its gift emails.';

-- An account's gifts never carry a guest address: the account's own address and preference apply.
alter table donation add constraint donation_updates_email_guest_only check (updates_email is null or account_id is null);

create table gift_email_event (
    id            bigint generated always as identity primary key,
    donation_id   bigint not null references donation (id),
    kind          text not null check (kind in ('confirmed', 'rejected', 'refunded', 'reversed', 'reentered', 'reopened')),
    -- For a refund or a reversal: the correction it is about.
    correction_id bigint references donation_correction (id),
    created_at    timestamptz not null,
    due_at        timestamptz not null,
    handled_at    timestamptz,
    outcome       text check (outcome in ('queued', 'superseded', 'no_recipient', 'not_wanted')),
    constraint gift_email_event_handled check ((handled_at is null) = (outcome is null))
);

create index gift_email_event_due on gift_email_event (due_at) where handled_at is null;
create index gift_email_event_by_gift on gift_email_event (donation_id, created_at);

comment on table gift_email_event is 'Something that happened to a gift and may be emailed about, held for 10 minutes so a later event can replace it (contract/email.md 6.4).';


-- ------------------------------------------------------------------ no TRUNCATE on a real database

-- As every table of the site's records (migration V5): only a database marked disposable may be emptied at once.
create trigger pending_signup_no_truncate before truncate on pending_signup
    for each statement execute function truncate_only_on_a_disposable_database();
create trigger email_link_no_truncate before truncate on email_link
    for each statement execute function truncate_only_on_a_disposable_database();
create trigger email_outbox_no_truncate before truncate on email_outbox
    for each statement execute function truncate_only_on_a_disposable_database();
create trigger email_suppression_no_truncate before truncate on email_suppression
    for each statement execute function truncate_only_on_a_disposable_database();
create trigger gift_email_event_no_truncate before truncate on gift_email_event
    for each statement execute function truncate_only_on_a_disposable_database();
