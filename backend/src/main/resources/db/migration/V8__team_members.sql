-- APV-GAKASINAY, contract 0.5.0: the team of the About page (contract/team-members.md).
--
--   A. A member is a record of its own, not an account (1.1). The one reference to an account
--      is the account that attested the current publication (5.2).
--   B. A member has at most one photo, stored by the storage service under a random key
--      (6.4). While the photo is public it has a token; a token is issued once and never
--      again, whatever becomes of the member (M&P section 4).
--   C. The storage keys of photos that were replaced, removed or deleted with their member.
--      The file goes right after the change commits; if it could not, the daily sweep finds
--      its key here and removes the file at once instead of holding it (media/GuardedSweep).
--      The key is random and says nothing of the person.
--
-- A real database starts with no member: the real ones are entered in the browser. Nothing in
-- this migration inserts a row.

-- ---------------------------------------------------------------------------------------
-- A. Members
-- ---------------------------------------------------------------------------------------

create table team_member (
    id                       bigint generated always as identity primary key,
    public_id                text collate "C" not null unique check (public_id ~ '^mem_[A-Za-z0-9]{22}$'),
    name                     text not null check (char_length(name) between 2 and 80),
    title_en                 text not null check (char_length(title_en) between 2 and 60),
    title_fr                 text not null check (char_length(title_fr) between 2 and 60),
    bio_en                   text check (char_length(bio_en) between 2 and 400),
    bio_fr                   text check (char_length(bio_fr) between 2 and 400),
    photo_alt_en             text check (char_length(photo_alt_en) between 2 and 160),
    photo_alt_fr             text check (char_length(photo_alt_fr) between 2 and 160),
    -- 1 to 24, unique, checked when the transaction commits so an order is set in one (3.3).
    -- The range and the uniqueness together are the bound of 24 members (decision 2).
    position                 integer not null check (position between 1 and 24),
    published_at             timestamptz check (published_at = date_trunc('second', published_at)),
    attested_by_account_id   bigint references account (id),
    attested_at              timestamptz check (attested_at = date_trunc('second', attested_at)),
    attestation_covers_photo boolean,
    created_at               timestamptz not null check (created_at = date_trunc('second', created_at)),
    updated_at               timestamptz not null check (updated_at = date_trunc('second', updated_at)),
    constraint team_member_position_unique unique (position) deferrable initially deferred,
    -- Both languages or none (decision 3).
    constraint team_member_bio_pair check ((bio_en is null) = (bio_fr is null)),
    constraint team_member_photo_alt_pair check ((photo_alt_en is null) = (photo_alt_fr is null)),
    -- Published exactly when an attestation is recorded (5.1); an attestation belongs to one publication.
    constraint team_member_attestation check (
        (published_at is null and attested_by_account_id is null and attested_at is null and attestation_covers_photo is null)
        or (published_at is not null and attested_by_account_id is not null and attested_at is not null and attestation_covers_photo is not null))
);

comment on table team_member is 'A person shown on the About page. Not an account; nothing links the two. Deleted for good on request (decision 4).';
comment on column team_member.attested_by_account_id is 'The account that attested the person agreed to the current publication. Null while unpublished.';

-- ---------------------------------------------------------------------------------------
-- B. Photos and their public tokens
-- ---------------------------------------------------------------------------------------

create table team_photo_token (
    token       text collate "C" primary key check (token ~ '^[A-Za-z0-9_-]{22,64}$'),
    issued_at   timestamptz not null,
    retired_at  timestamptz,
    constraint team_photo_token_retired_after_issue check (retired_at is null or retired_at >= issued_at)
);

comment on table team_photo_token is 'Every token ever issued for a public team photo. Never deleted, so a token is never issued twice.';

create table team_member_photo (
    member_id     bigint primary key references team_member (id) on delete cascade,
    storage_key   text collate "C" not null unique check (storage_key ~ '^([0-9a-f]{2})/\1[0-9a-f]{38}\.(jpg|png)$'),
    format        text not null check (format in ('jpeg', 'png')),
    width         integer not null check (width between 1 and 800),
    height        integer not null check (height between 1 and 800),
    bytes         integer not null check (bytes > 0),
    sha256        bytea not null check (length(sha256) = 32),
    uploaded_at   timestamptz not null check (uploaded_at = date_trunc('second', uploaded_at)),
    public_token  text collate "C" unique references team_photo_token (token),
    constraint team_member_photo_extension check (storage_key like (case format when 'jpeg' then '%.jpg' else '%.png' end))
);

-- A photo is public exactly when its member is published with an attestation that covers it
-- (6.1), its token is one that has not been retired, and every token not retired is the token
-- of a photo. Checked when the transaction commits, because publishing writes three tables.
create function team_photo_public_rule() returns trigger language plpgsql as $$
begin
    if exists (
        select 1
          from team_member m
          left join team_member_photo p on p.member_id = m.id
          left join team_photo_token t on t.token = p.public_token
         where (p.public_token is not null) <> (m.published_at is not null and coalesce(m.attestation_covers_photo, false) and p.member_id is not null)
            or (p.public_token is not null and t.retired_at is not null)
            or (m.published_at is not null and m.attestation_covers_photo and (p.member_id is null or m.photo_alt_en is null))
    ) or exists (
        -- A token that is not retired is the public token of a photo: none is left behind by a replacement.
        select 1 from team_photo_token t
         where t.retired_at is null
           and not exists (select 1 from team_member_photo p where p.public_token = t.token)
    ) then
        raise exception 'a team photo is public exactly while its member is published with an attestation that covers it'
            using errcode = 'check_violation';
    end if;
    return null;
end $$;

create constraint trigger team_member_public_rule after insert or update on team_member
    deferrable initially deferred for each row execute function team_photo_public_rule();
create constraint trigger team_member_photo_public_rule after insert or update or delete on team_member_photo
    deferrable initially deferred for each row execute function team_photo_public_rule();
create constraint trigger team_photo_token_public_rule after insert or update on team_photo_token
    deferrable initially deferred for each row execute function team_photo_public_rule();

-- A token is issued once: it never changes, and once retired it stays retired.
create function team_photo_token_once() returns trigger language plpgsql as $$
begin
    if tg_op = 'DELETE' then
        raise exception 'a team photo token is never deleted' using errcode = 'restrict_violation';
    end if;
    if old.token <> new.token or old.issued_at <> new.issued_at or (old.retired_at is not null and new.retired_at is distinct from old.retired_at) then
        raise exception 'a team photo token is issued once and retired once' using errcode = 'restrict_violation';
    end if;
    return new;
end $$;

create trigger team_photo_token_once before update or delete on team_photo_token
    for each row execute function team_photo_token_once();

-- ---------------------------------------------------------------------------------------
-- C. Files to remove
-- ---------------------------------------------------------------------------------------

create table team_photo_discarded (
    storage_key   text collate "C" primary key check (storage_key ~ '^([0-9a-f]{2})/\1[0-9a-f]{38}\.(jpg|png)$'),
    discarded_at  timestamptz not null
);

comment on table team_photo_discarded is 'Storage keys of team photos that were replaced, removed or deleted. The sweep removes a file listed here at once, then the row.';
