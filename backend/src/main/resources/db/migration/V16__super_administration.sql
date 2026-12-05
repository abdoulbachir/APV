-- Contract 0.12.0 (contract/super-administration.md): payment methods and staff in the browser.

-- Who published a details version (3.1 `publishedBy`): the account that published it through
-- the screens, or null when the operator command did. Every version published before this
-- migration was the operator command's, so existing rows stay null.
alter table payment_method_details add column published_by_account_id bigint references account (id);

comment on column payment_method_details.published_by_account_id is 'The account that published this version through the screens; null when the operator command did (super-administration.md 3.1).';

-- A published version never changes: who published it is part of it.
create or replace function payment_method_details_is_append_only() returns trigger language plpgsql as $$
begin
    if tg_op = 'DELETE' then
        raise exception 'a details version is never deleted' using errcode = 'restrict_violation';
    end if;
    if old.superseded_at is not null then
        raise exception 'a superseded details version never changes again' using errcode = 'check_violation';
    end if;
    if old.public_id <> new.public_id or old.method_id <> new.method_id or old.revision <> new.revision
       or old.instructions_en <> new.instructions_en or old.instructions_fr <> new.instructions_fr
       or old.recipient <> new.recipient or old.published_at <> new.published_at
       or old.published_by_account_id is distinct from new.published_by_account_id then
        raise exception 'only superseded_at may be set on a details version' using errcode = 'check_violation';
    end if;
    return new;
end $$;
