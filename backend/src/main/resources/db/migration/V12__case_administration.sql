-- APV-GAKASINAY, contract 0.9.0: case administration (contract/case-administration.md, "CA").
--
--   A. Cases: the review state, the author, summaries, the end of a collection, withdrawal, the
--      review flag, and when a case was created and last changed. "Published" (active, funded,
--      delivered, closed) replaces "not a draft" in every rule (CA 16).
--   B. The code counter (CA 3), review comments (5.4), consent attestations (7), the private
--      record's limits (7.1).
--   C. Pictures stored by the server: their record, their public tokens, the files to delete,
--      and the rule that a public picture has both descriptions, as constraint triggers (CA 8, 16).
--   D. Updates: their author, edits, removal, the language written in (CA 9).
--   E. Emails about cases: jobs, the outbox's case and picture, the classes, "once per case and
--      person", and the new-case preference (CA 12).
--
-- Cases from before 0.9.0 (development fixtures; a real database has none) get the imported
-- attestation (CA 16) and keep a null author.

-- ---------------------------------------------------------------------------------------
-- A. Cases
-- ---------------------------------------------------------------------------------------

alter table aid_case drop constraint aid_case_status_check;
alter table aid_case add constraint aid_case_status_check
    check (status in ('draft', 'in_review', 'active', 'funded', 'delivered', 'closed'));

alter table aid_case add column author_account_id bigint references account (id);
alter table aid_case add column summary_en text check (summary_en <> '');
alter table aid_case add column summary_fr text check (summary_fr <> '');
alter table aid_case add column collection_ended_at timestamptz check (collection_ended_at = date_trunc('second', collection_ended_at));
alter table aid_case add column collection_goal_reached boolean;
alter table aid_case add column withdrawn_at timestamptz check (withdrawn_at = date_trunc('second', withdrawn_at));
alter table aid_case add column review_flag boolean not null default false;
alter table aid_case add column created_at timestamptz;
alter table aid_case add column updated_at timestamptz;

update aid_case set created_at = coalesce(published_at, date_trunc('second', now())),
                    updated_at = coalesce(published_at, date_trunc('second', now()));
alter table aid_case alter column created_at set not null;
alter table aid_case alter column updated_at set not null;
alter table aid_case add constraint aid_case_times_whole_seconds
    check (created_at = date_trunc('second', created_at) and updated_at = date_trunc('second', updated_at));

-- The general fund's summary: the first sentence of its approved text (CA 11). The super
-- administrator can change it from 0.9.0 on.
update aid_case
   set summary_en = 'Gifts to the general fund are not tied to one case.',
       summary_fr = 'Les dons au fonds général ne sont pas liés à un cas précis.'
 where kind = 'fund' and summary_en is null;

alter table aid_case add constraint aid_case_collection_end_pair
    check ((collection_ended_at is null) = (collection_goal_reached is null));

-- Only a published case is complete, ended, withdrawn or featured (CA 16, H2).
alter table aid_case drop constraint aid_case_published_is_complete;
alter table aid_case add constraint aid_case_published_is_complete check (
    status in ('draft', 'in_review')
    or (published_at is not null and title_en is not null and title_fr is not null and story_en is not null and story_fr is not null));
-- Summaries: required on every case published from 0.9.0 (which has an author). A case from
-- before 0.9.0, and development fixture data, have none (their author is null), as the optional
-- public schema allows; the real fund has one (above), and keeps it, since its text is replaced
-- whole (CA 11).
alter table aid_case add constraint aid_case_published_has_summaries check (
    status in ('draft', 'in_review')
    or author_account_id is not null and summary_en is not null and summary_fr is not null
    or author_account_id is null);
alter table aid_case add constraint aid_case_summary_pair check ((summary_en is null) = (summary_fr is null) or status in ('draft', 'in_review'));
alter table aid_case add constraint aid_case_unpublished_shape check (
    status not in ('draft', 'in_review')
    or (featured_rank is null and collection_ended_at is null and withdrawn_at is null and published_at is null));
alter table aid_case add constraint aid_case_withdrawn_not_featured check (withdrawn_at is null or featured_rank is null);

-- The description rule of the cover moves to a constraint trigger (section C): a picture is
-- stored without a description and is public only once both are set (CA 8.3).
alter table aid_case drop constraint aid_case_cover_has_alt;

-- A published case never returns to draft or to review; draft and review move between them
-- (send-back, withdrawing a submission).
create or replace function aid_case_guard() returns trigger language plpgsql as $$
begin
    if old.status in ('active', 'funded', 'delivered', 'closed') and new.status in ('draft', 'in_review') then
        raise exception 'case % was published and cannot return to draft or review', old.code using errcode = 'check_violation';
    end if;
    if old.code <> new.code or old.kind <> new.kind then
        raise exception 'the code and kind of case % never change', old.code using errcode = 'check_violation';
    end if;
    if old.withdrawn_at is not null and new.withdrawn_at is distinct from old.withdrawn_at then
        raise exception 'case % was withdrawn, for good', old.code using errcode = 'check_violation';
    end if;
    return new;
end $$;

-- No money moves on a case that was never published (in review included). The ledger's own
-- trigger refuses drafts; this one, run first, refuses both with one message.
create function ledger_entry_published_only() returns trigger language plpgsql as $$
declare
    owner_status text;
    owner_code   text;
begin
    select status, code into owner_status, owner_code from aid_case where id = new.case_id;
    if owner_status in ('draft', 'in_review') then
        raise exception 'no money can move on case %, which is not published', owner_code using errcode = 'check_violation';
    end if;
    return new;
end $$;

create trigger ledger_entry_a_published_only before insert on ledger_entry
    for each row execute function ledger_entry_published_only();

create index aid_case_staff_list on aid_case (updated_at desc, id desc) where kind = 'case';
create index aid_case_collection_due on aid_case (deadline_ends_at)
    where collection_ended_at is null and withdrawn_at is null and deadline_ends_at is not null;

comment on column aid_case.author_account_id is 'The account that created the draft (CA 4.1). Null for cases from before 0.9.0.';
comment on column aid_case.accepts_donations is 'False while gifts are paused (CA 6.2). acceptingDonations also needs a published status, the deadline not passed and the collection not ended.';
comment on column aid_case.collection_ended_at is 'When the collection ended for good (CA 6.3). Cleared when a reopening opens it again.';
comment on column aid_case.withdrawn_at is 'When consent was withdrawn (CA 6.6). Final: the texts were overwritten with the neutral notice.';

-- ---------------------------------------------------------------------------------------
-- B. Codes, review comments, consent, the private record
-- ---------------------------------------------------------------------------------------

create table case_code_counter (
    singleton    boolean primary key default true check (singleton),
    last_number  integer not null check (last_number between 0 and 999999)
);

comment on table case_code_counter is 'The highest HELP number ever assigned (CA 3), deleted drafts included. Never goes down.';

insert into case_code_counter (last_number)
select coalesce(max(substring(code from '^HELP-([0-9]{1,6})$')::integer), 0) from aid_case;

create table case_review_comment (
    id                   bigint generated always as identity primary key,
    case_id              bigint not null references aid_case (id) on delete cascade,
    comment              text not null check (char_length(comment) between 10 and 2000),
    reviewer_account_id  bigint not null references account (id),
    created_at           timestamptz not null check (created_at = date_trunc('second', created_at))
);

create index case_review_comment_by_case on case_review_comment (case_id, created_at desc, id desc);

comment on table case_review_comment is 'Every send-back (CA 5.4). Staff only; never public, never in an audit detail.';

create table case_consent (
    id                       bigint generated always as identity primary key,
    case_id                  bigint not null references aid_case (id) on delete cascade,
    story                    boolean not null,
    name                     boolean not null,
    pictures                 boolean not null,
    pictures_in_emails       boolean not null,
    guardian                 boolean not null,
    given_on                 date not null,
    attested_by_account_id   bigint references account (id),
    attested_at              timestamptz not null check (attested_at = date_trunc('second', attested_at)),
    constraint case_consent_emails_need_pictures check (not pictures_in_emails or pictures)
);

create index case_consent_by_case on case_consent (case_id, attested_at desc, id desc);

comment on table case_consent is 'Every consent attestation of a case (CA 7.2, 7.4). The newest is in force. Never edited; kept on withdrawal.';
comment on column case_consent.attested_by_account_id is 'Null only for the imported attestation of a case from before 0.9.0 (CA 16).';

-- The imported attestation (CA 16): the pictures of cases from before 0.9.0 stay public.
insert into case_consent (case_id, story, name, pictures, pictures_in_emails, guardian, given_on, attested_by_account_id, attested_at)
select id, true, true, true, false, false, current_date, null, date_trunc('second', now())
  from aid_case
 where kind = 'case' and status in ('active', 'funded', 'delivered', 'closed');

alter table case_private add constraint case_private_limits check (
    char_length(real_name) <= 120 and char_length(contact) <= 200 and char_length(notes) <= 2000);

-- ---------------------------------------------------------------------------------------
-- C. Pictures stored by the server
-- ---------------------------------------------------------------------------------------

-- A picture that is not public has no token (CA 16).
alter table media_asset alter column token drop not null;

create table case_picture_token (
    token       text collate "C" primary key check (token ~ '^[A-Za-z0-9_-]{22,64}$'),
    issued_at   timestamptz not null,
    retired_at  timestamptz,
    constraint case_picture_token_retired_after_issue check (retired_at is null or retired_at >= issued_at)
);

comment on table case_picture_token is 'Every token ever issued for a public case picture (CA 16). Never deleted, so a token is never issued twice.';

create function case_picture_token_once() returns trigger language plpgsql as $$
begin
    if tg_op = 'DELETE' then
        raise exception 'a case picture token is never deleted' using errcode = 'restrict_violation';
    end if;
    if old.token <> new.token or old.issued_at <> new.issued_at or (old.retired_at is not null and new.retired_at is distinct from old.retired_at) then
        raise exception 'a case picture token is issued once and retired once' using errcode = 'restrict_violation';
    end if;
    return new;
end $$;

create trigger case_picture_token_once before update or delete on case_picture_token
    for each row execute function case_picture_token_once();

create table case_picture (
    id                 bigint generated always as identity primary key,
    public_id          text collate "C" not null unique check (public_id ~ '^cpic_[A-Za-z0-9]{22}$'),
    case_id            bigint not null references aid_case (id) on delete cascade,
    kind               text not null check (kind in ('cover', 'gallery', 'update', 'handover')),
    media_id           bigint not null unique references media_asset (id),
    thumb_storage_key  text collate "C" not null unique check (thumb_storage_key ~ '^([0-9a-f]{2})/\1[0-9a-f]{38}\.(jpg|png)$'),
    format             text not null check (format in ('jpeg', 'png')),
    width              integer not null check (width between 1 and 1600),
    height             integer not null check (height between 1 and 1600),
    bytes              integer not null check (bytes > 0),
    sha256             bytea not null check (length(sha256) = 32),
    uploaded_at        timestamptz not null check (uploaded_at = date_trunc('second', uploaded_at))
);

create index case_picture_by_case on case_picture (case_id);
create index case_picture_pending_handover on case_picture (uploaded_at) where kind = 'handover';

comment on table case_picture is 'A picture of a case stored by the server at two sizes (CA 8.2). The display file is media_asset.storage_key. Imported fixture pictures have no row here.';

create table case_picture_discarded (
    storage_key   text collate "C" primary key check (storage_key ~ '^([0-9a-f]{2})/\1[0-9a-f]{38}\.(jpg|png)$'),
    discarded_at  timestamptz not null
);

comment on table case_picture_discarded is 'Files of case pictures that were replaced, removed or discarded (CA 16). Housekeeping deletes each file, then its row.';

-- The gallery and update descriptions follow the same rule as the cover (below).
alter table case_photo drop constraint case_photo_has_alt;
-- The gallery's places are unique when the transaction commits, so an order is set in one (CA 8.3, as TM 3.3).
alter table case_photo drop constraint case_photo_position_unique;
alter table case_photo add constraint case_photo_position_unique unique (case_id, position) deferrable initially deferred;
alter table case_update drop constraint case_update_photo_has_alt;

-- The rules of a stored case picture, checked when the transaction commits (CA 8.3, 16):
--   a picture with a token is published, and its token is registered and not retired;
--   a published picture has a token;
--   a public cover, gallery or update picture has both descriptions;
--   every token not retired belongs to a stored case picture.
create function case_picture_public_rule() returns trigger language plpgsql as $$
begin
    if exists (
        select 1
          from case_picture p
          join media_asset m on m.id = p.media_id
          left join case_picture_token t on t.token = m.token
         where (m.token is not null) <> m.published
            or (m.token is not null and (t.token is null or t.retired_at is not null))
            or (m.published and p.kind = 'handover')
    ) or exists (
        select 1 from aid_case c join case_picture p on p.media_id = c.cover_media_id join media_asset m on m.id = p.media_id
         where m.published and (c.cover_alt_en is null or c.cover_alt_fr is null)
    ) or exists (
        select 1 from case_photo g join case_picture p on p.media_id = g.media_id join media_asset m on m.id = p.media_id
         where m.published and (g.alt_en is null or g.alt_fr is null)
    ) or exists (
        select 1 from case_update u join case_picture p on p.media_id = u.photo_media_id join media_asset m on m.id = p.media_id
         where m.published and (u.photo_alt_en is null or u.photo_alt_fr is null)
    ) or exists (
        select 1 from case_picture_token t
         where t.retired_at is null
           and not exists (select 1 from media_asset m join case_picture p on p.media_id = m.id where m.token = t.token)
    ) then
        raise exception 'a case picture is public only with its token and both its descriptions' using errcode = 'check_violation';
    end if;
    return null;
end $$;

create constraint trigger case_picture_rule_on_picture after insert or update or delete on case_picture
    deferrable initially deferred for each row execute function case_picture_public_rule();
create constraint trigger case_picture_rule_on_media after insert or update on media_asset
    deferrable initially deferred for each row execute function case_picture_public_rule();
create constraint trigger case_picture_rule_on_token after insert or update on case_picture_token
    deferrable initially deferred for each row execute function case_picture_public_rule();
create constraint trigger case_picture_rule_on_case after update of cover_media_id, cover_alt_en, cover_alt_fr on aid_case
    deferrable initially deferred for each row execute function case_picture_public_rule();
create constraint trigger case_picture_rule_on_gallery after insert or update on case_photo
    deferrable initially deferred for each row execute function case_picture_public_rule();
create constraint trigger case_picture_rule_on_update after insert or update of photo_media_id, photo_alt_en, photo_alt_fr on case_update
    deferrable initially deferred for each row execute function case_picture_public_rule();

-- ---------------------------------------------------------------------------------------
-- D. Updates
-- ---------------------------------------------------------------------------------------

alter table case_update add column author_account_id bigint references account (id);
alter table case_update add column written_in text check (written_in in ('en', 'fr'));
alter table case_update add column edited_at timestamptz check (edited_at = date_trunc('second', edited_at));
alter table case_update add column removed_at timestamptz check (removed_at = date_trunc('second', removed_at));
alter table case_update add column removed_by_account_id bigint references account (id);
alter table case_update add constraint case_update_removed_pair check ((removed_at is null) = (removed_by_account_id is null));

comment on column case_update.author_account_id is 'The account that posted it, followed live (CA 9.1). Null for updates from before 0.9.0, which keep author_name.';
comment on column case_update.author_name is 'The display name when posted: shown when the account no longer exists, and for updates from before 0.9.0.';

-- ---------------------------------------------------------------------------------------
-- E. Emails about cases
-- ---------------------------------------------------------------------------------------

alter table account add column new_case_emails boolean not null default false;

comment on column account.new_case_emails is 'New-case emails, an opt-in (CA 12.1). Off unless the person turned it on.';

create table case_email_job (
    id                    bigint generated always as identity primary key,
    case_id               bigint not null references aid_case (id) on delete cascade,
    kind                  text not null check (kind in ('case_new', 'case_collection_ended', 'case_help_delivered',
                                                        'case_review_waiting', 'case_review_approved', 'case_review_sent_back')),
    -- Who acted (approving one's own case sends nothing to oneself, CA 12.8), and the comment of a send-back.
    actor_account_id      bigint references account (id),
    review_comment_id     bigint references case_review_comment (id) on delete cascade,
    created_at            timestamptz not null check (created_at = date_trunc('second', created_at)),
    due_at                timestamptz not null check (due_at = date_trunc('second', due_at)),
    handled_at            timestamptz,
    abandoned_at          timestamptz,
    outcome               text check (outcome in ('queued', 'nothing_to_send', 'withdrawn', 'collection_reopened', 'superseded')),
    recipients            integer check (recipients >= 0),
    constraint case_email_job_done_once check (handled_at is null or abandoned_at is null)
);

create index case_email_job_due on case_email_job (due_at, id) where handled_at is null and abandoned_at is null;
create index case_email_job_by_case on case_email_job (case_id);

comment on table case_email_job is 'The first step of a case email (CA 12.9): written with the change, turned into outbox rows when due.';

-- The outbox knows the case of a case email or a gift email (12.9, 3b), and the picture a message carries.
alter table email_outbox add column case_id bigint;
alter table email_outbox add column picture_media_id bigint;
create index email_outbox_by_case on email_outbox (case_id) where case_id is not null and sent_at is null and abandoned_at is null;

-- 1 account security, 2 gift and staff review emails, 3 sign-up emails, and class 4,
-- announcements: 4 the two donor emails, 5 new-case emails (CA 12.7, 12.9).
alter table email_outbox drop constraint email_outbox_priority_check;
alter table email_outbox add constraint email_outbox_priority_check check (priority between 1 and 5);
alter table email_outbox drop constraint email_outbox_category_check;
alter table email_outbox add constraint email_outbox_category_check
    check (category in ('unsolicited', 'gift', 'notice', 'account', 'operator', 'announcement', 'staff'));
alter table email_outbox drop constraint email_outbox_abandon_reason_check;
alter table email_outbox add constraint email_outbox_abandon_reason_check
    check (abandon_reason in ('permanent_failure', 'link_dead', 'too_old', 'key_missing', 'account_gone',
                              'case_withdrawn', 'picture_not_covered', 'collection_reopened', 'already_sent', 'superseded'));

create table case_email_sent (
    id            bigint generated always as identity primary key,
    case_id       bigint not null references aid_case (id) on delete cascade,
    kind          text not null check (kind in ('case_new', 'case_collection_ended', 'case_help_delivered')),
    account_id    bigint references account (id),
    address_hash  bytea check (length(address_hash) = 32),
    sent_at       timestamptz not null,
    constraint case_email_sent_one_person check ((account_id is null) <> (address_hash is null))
);

create unique index case_email_sent_account on case_email_sent (case_id, kind, account_id) where account_id is not null;
create unique index case_email_sent_guest on case_email_sent (case_id, kind, address_hash) where address_hash is not null;

comment on table case_email_sent is 'Once per case and person (CA 12.9, 5): written when the mail server accepts the message. An account by its identifier, a guest by the keyed hash of the address.';

-- ---------------------------------------------------------------------------------------
-- F. What the public updates read of their author (CA 9.1)
-- ---------------------------------------------------------------------------------------

-- The author of an update from 0.9.0 on, followed live: the account's current display name
-- while the account exists, and its picture while it is shown and the account is neither deleted
-- nor disabled (DA 6). Published by the identity module for the cases module, as
-- public_donor_picture is for the ledger.
create view public_case_update_author as
select u.id as case_update_id,
       case when a.deleted_at is null then a.display_name end as display_name,
       case when a.deleted_at is null and a.enabled then p.public_token end as token,
       case when a.deleted_at is null and a.enabled and p.public_token is not null then p.format end as format
  from case_update u
  join account a on a.id = u.author_account_id
  left join account_picture p on p.account_id = a.id and p.public_token is not null;
