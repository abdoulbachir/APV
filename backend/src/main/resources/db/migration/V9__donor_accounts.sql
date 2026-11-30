-- Milestone 3: donor accounts (contract 0.7.0, contract/donor-accounts.md).
--
-- 1. A donor may delete their own account (section 5). The row stays as a tombstone, because
--    audit records and gift histories name it and an identifier is never reused (I&S 2.1); what
--    named the person is erased and the address is free to sign up again.
-- 2. A gift linked to an account says how it came to be linked (section 2): reported while
--    signed in, or claimed with its tracking code (section 3).
-- 3. One profile picture per account (section 6), stored like the team's photos: a directory of
--    its own, a token per publication that is never issued twice, and a list of files to remove.
-- 4. The one thing the public donor list reads of all this: the view public_donor_picture.


-- ------------------------------------------------------------------ 1. deleting an account

alter table account add column deleted_at timestamptz check (deleted_at = date_trunc('second', deleted_at));
alter table account alter column email drop not null;
alter table account alter column email_normalized drop not null;
alter table account alter column display_name drop not null;
alter table account alter column locale drop not null;

-- A unique column ignores nulls: a deleted account's address is free at once.
alter table account add constraint account_deleted_shape check (
    (deleted_at is null and email is not null and email_normalized is not null and display_name is not null and locale is not null)
    or (deleted_at is not null and email is null and email_normalized is null and display_name is null and locale is null
        and role = 'donor' and not can_disburse and not enabled));

comment on column account.deleted_at is 'Set when a donor deleted their own account (contract/donor-accounts.md 5). The row is then a tombstone: identifiers and instants only.';

create function account_deletion_is_final() returns trigger language plpgsql as $$
begin
    if old.deleted_at is not null and (new.deleted_at is distinct from old.deleted_at or new.enabled
        or new.email is not null or new.display_name is not null) then
        raise exception 'a deleted account is never restored' using errcode = 'check_violation';
    end if;
    return new;
end $$;

create trigger account_deletion_final before update on account
    for each row execute function account_deletion_is_final();


-- ------------------------------------------------------------------ 2. how a gift was linked

alter table donation add column linked_by text check (linked_by in ('report', 'claim'));
alter table donation add column linked_at timestamptz check (linked_at = date_trunc('second', linked_at));

update donation set linked_by = 'report', linked_at = date_trunc('second', created_at) where account_id is not null;

alter table donation add constraint donation_link_shape check (
    (account_id is null and linked_by is null and linked_at is null)
    or (account_id is not null and linked_by is not null and linked_at is not null));

comment on column donation.linked_by is 'How the gift came to be linked to its account: report (reported while signed in) or claim (with its tracking code). A re-entry takes the value of the gift it corrects.';

-- A gift inserted with an account was reported while signed in, or is the re-entry of a linked
-- gift, which takes over how that one was linked (contract 8.3). Decided here so no insert can
-- forget it.
create function donation_link_on_insert() returns trigger language plpgsql as $$
begin
    if new.account_id is not null and new.linked_by is null then
        if new.reentry_of is not null then
            select o.linked_by, o.linked_at into new.linked_by, new.linked_at from donation o where o.id = new.reentry_of;
        end if;
        if new.linked_by is null then
            new.linked_by := 'report';
            new.linked_at := date_trunc('second', new.created_at);
        end if;
    end if;
    return new;
end $$;

create trigger donation_link_on_insert before insert on donation
    for each row execute function donation_link_on_insert();


-- ------------------------------------------------------------------ 3. profile pictures

create table account_picture_token (
    token       text collate "C" primary key check (token ~ '^[A-Za-z0-9_-]{22,64}$'),
    issued_at   timestamptz not null,
    retired_at  timestamptz,
    constraint account_picture_token_retired_after_issue check (retired_at is null or retired_at >= issued_at)
);

comment on table account_picture_token is 'Every token ever issued for a public profile picture. Never deleted, so a token is never issued twice.';

create table account_picture (
    account_id            bigint primary key references account (id),
    storage_key           text collate "C" not null unique check (storage_key ~ '^([0-9a-f]{2})/\1[0-9a-f]{38}\.(jpg|png)$'),
    format                text not null check (format in ('jpeg', 'png')),
    width                 integer not null check (width between 1 and 256),
    height                integer not null check (height between 1 and 256),
    bytes                 integer not null check (bytes > 0),
    sha256                bytea not null check (length(sha256) = 32),
    uploaded_at           timestamptz not null check (uploaded_at = date_trunc('second', uploaded_at)),
    description           text check (char_length(description) between 2 and 160),
    description_language  text check (description_language in ('en', 'fr')),
    shown_at              timestamptz check (shown_at = date_trunc('second', shown_at)),
    public_token          text collate "C" unique references account_picture_token (token),
    constraint account_picture_extension check (storage_key like (case format when 'jpeg' then '%.jpg' else '%.png' end)),
    constraint account_picture_description_pair check ((description is null) = (description_language is null)),
    -- Shown exactly while it has a public token, and never without a description (section 6.2).
    constraint account_picture_shown check (
        (shown_at is null and public_token is null) or (shown_at is not null and public_token is not null and description is not null))
);

comment on table account_picture is 'The one profile picture of an account (contract/donor-accounts.md 6). shown_at is the instant its owner agreed to show it; public_token is its address while shown.';

create function account_picture_token_rule() returns trigger language plpgsql as $$
begin
    if exists (
        select 1 from account_picture p join account_picture_token t on t.token = p.public_token where t.retired_at is not null
    ) or exists (
        select 1 from account_picture_token t
         where t.retired_at is null and not exists (select 1 from account_picture p where p.public_token = t.token)
    ) or exists (
        select 1 from account_picture p join account a on a.id = p.account_id where a.deleted_at is not null
    ) then
        raise exception 'a profile picture is public exactly under its one live token, and a deleted account has none'
            using errcode = 'check_violation';
    end if;
    return null;
end $$;

create constraint trigger account_picture_token_rule after insert or update or delete on account_picture
    deferrable initially deferred for each row execute function account_picture_token_rule();
create constraint trigger account_picture_token_token_rule after insert or update on account_picture_token
    deferrable initially deferred for each row execute function account_picture_token_rule();

create function account_picture_token_once() returns trigger language plpgsql as $$
begin
    if tg_op = 'DELETE' then
        raise exception 'a profile picture token is never deleted' using errcode = 'restrict_violation';
    end if;
    if old.token <> new.token or old.issued_at <> new.issued_at or (old.retired_at is not null and new.retired_at is distinct from old.retired_at) then
        raise exception 'a profile picture token is issued once and retired once' using errcode = 'restrict_violation';
    end if;
    return new;
end $$;

create trigger account_picture_token_once before update or delete on account_picture_token
    for each row execute function account_picture_token_once();

create table account_picture_discarded (
    storage_key   text collate "C" primary key check (storage_key ~ '^([0-9a-f]{2})/\1[0-9a-f]{38}\.(jpg|png)$'),
    discarded_at  timestamptz not null
);

comment on table account_picture_discarded is 'Storage keys of profile pictures that were replaced or removed. The sweep removes a file listed here at once, then the row.';


-- ------------------------------------------------------------------ 4. what the donor list reads

-- The picture to show beside a confirmed gift: the picture of the account the gift is linked to,
-- while it is shown and the account is neither deleted nor disabled (contract/donor-accounts.md 6.3). Whether the gift is listed by name is the ledger's to decide (it reads its
-- own listing); this view says nothing about a gift that has no shown picture.
create view public_donor_picture as
select d.ledger_entry_id, p.public_token as token, p.format, p.description, p.description_language
  from donation d
  join account a on a.id = d.account_id and a.deleted_at is null and a.enabled
  join account_picture p on p.account_id = a.id and p.public_token is not null
 where d.ledger_entry_id is not null;

comment on view public_donor_picture is 'Published by the donations and identity modules for the ledger: the shown picture of the account a confirmed gift is linked to.';
