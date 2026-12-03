-- APV-GAKASINAY, contract 0.11.0: currencies (contract/currencies.md, "CU").
--
-- Case money is kept in whole F CFA (XOF) from now on (CU 2). No stored number changes: the
-- unit of every amount column of the ledger, the cases and the gifts is read in F CFA from
-- here. A gift paid in another currency keeps its own amount and currency, and what it was
-- counted for in F CFA at which rate (CU 4.3).

-- ---------------------------------------------------------------------------------------
-- A. On a real database, nothing may already hold an amount in the old unit (CU 9).
--
-- "Real" has the meaning of identity-and-security.md 10.2 (and of V5): not marked disposable
-- when it was created, or the operator command already used on it. The migration refuses,
-- naming what it found, while there is any ledger entry, any gift in any state (a reported
-- gift has no ledger entry), or any case with a goal, drafts included.
-- ---------------------------------------------------------------------------------------

do $$
declare
    disposable boolean := exists (select 1 from pg_catalog.pg_namespace where nspname = 'apv_disposable_database')
                          and not coalesce((select bool_or(database_real) from identity_guard), false);
    found      text[] := '{}';
    entries    bigint := (select count(*) from ledger_entry);
    gifts      bigint := (select count(*) from donation);
    goals      text := (select string_agg(code, ', ' order by code) from aid_case where goal_cents is not null);
begin
    if disposable then
        return;
    end if;
    if entries > 0 then
        found := found || format('%s ledger entr%s', entries, case when entries = 1 then 'y' else 'ies' end);
    end if;
    if gifts > 0 then
        found := found || format('%s gift%s', gifts, case when gifts = 1 then '' else 's' end);
    end if;
    if goals is not null then
        found := found || format('cases with a goal (%s)', goals);
    end if;
    if cardinality(found) > 0 then
        raise exception 'V15 (currencies) refuses to run: this database is not disposable and holds amounts in US cents: %. '
                        'They would be read as F CFA (contract/currencies.md 9). Nothing was changed.', array_to_string(found, '; ')
            using errcode = 'restrict_violation';
    end if;
end $$;

-- ---------------------------------------------------------------------------------------
-- B. The three currencies (CU 1). Fixed by the contract; never edited or deleted.
-- ---------------------------------------------------------------------------------------

create table currency (
    code        text collate "C" primary key check (code in ('XOF', 'USD', 'EUR')),
    minor_unit  smallint not null check (minor_unit in (0, 2)),
    position    smallint not null unique check (position between 1 and 3)
);

comment on table currency is 'The three currencies of contract/currencies.md 1, in the order GET /currencies lists them. XOF is the kept currency. A rate change locks its currency''s row, and a confirmation shares that lock.';

insert into currency (code, minor_unit, position) values ('XOF', 0, 1), ('USD', 2, 2), ('EUR', 2, 3);

create function currency_is_fixed() returns trigger language plpgsql as $$
begin
    raise exception 'the currencies are fixed by the contract: % is not allowed', tg_op using errcode = 'restrict_violation';
end $$;

create trigger currency_fixed before update or delete on currency
    for each row execute function currency_is_fixed();
create trigger currency_no_truncate before truncate on currency
    for each statement execute function truncate_only_on_a_disposable_database();

-- ---------------------------------------------------------------------------------------
-- C. Exchange rates (CU 3). A history: the current rate of a currency is its latest row; a
-- row is never edited or deleted, and its period runs until the next row of its currency.
-- ---------------------------------------------------------------------------------------

create table exchange_rate (
    id                 bigint generated always as identity primary key,
    currency           text collate "C" not null references currency (code) check (currency <> 'XOF'),
    xof_per_unit       numeric(11, 4) not null check (xof_per_unit between 100 and 10000),
    set_at             timestamptz not null check (set_at = date_trunc('second', set_at)),
    -- Who set it: an account (no foreign key, so that no reset of accounts ever empties this
    -- history), or the migration and the development data, named.
    set_by_account_id  bigint,
    set_by             text check (set_by in ('migration', 'development-seed')),
    constraint exchange_rate_one_author check ((set_by_account_id is null) <> (set_by is null))
);

create index exchange_rate_by_currency on exchange_rate (currency, set_at desc, id desc);

comment on table exchange_rate is 'How many F CFA one unit of a currency counts for, from set_at until the next row of the same currency (CU 3.1, 3.2). Never edited or deleted.';

create function exchange_rate_is_append_only() returns trigger language plpgsql as $$
begin
    raise exception 'a rate is never edited or deleted: % is not allowed', tg_op using errcode = 'restrict_violation';
end $$;

create trigger exchange_rate_append_only before update or delete on exchange_rate
    for each row execute function exchange_rate_is_append_only();
create trigger exchange_rate_no_truncate before truncate on exchange_rate
    for each statement execute function truncate_only_on_a_disposable_database();

-- The euro is pegged: 655.957 (CU 3.2, approved). USD has no rate until it is set.
insert into exchange_rate (currency, xof_per_unit, set_at, set_by) values ('EUR', 655.957, date_trunc('second', now()), 'migration');

-- ---------------------------------------------------------------------------------------
-- D. A payment method's currency (CU 4.1). The methods that exist become F CFA methods.
-- It changes only while no gift names the method, so a gift's currency never changes.
-- ---------------------------------------------------------------------------------------

alter table payment_method add column currency text collate "C" not null default 'XOF' references currency (code);

create function payment_method_currency_is_kept() returns trigger language plpgsql as $$
begin
    if old.currency <> new.currency and exists (select 1 from donation where payment_method_id = old.id) then
        raise exception 'the currency of a method a gift names never changes' using errcode = 'restrict_violation';
    end if;
    return new;
end $$;

create trigger payment_method_currency_kept before update of currency on payment_method
    for each row execute function payment_method_currency_is_kept();

-- ---------------------------------------------------------------------------------------
-- E. A gift's currency, and what it counted for (CU 4). The amounts already on a gift are in
-- its currency's minor unit. counted_xof is the F CFA its ledger entry was written for, set
-- once at confirmation; rate is the rate used, for a gift in another currency only.
-- ---------------------------------------------------------------------------------------

alter table donation
    add column currency     text collate "C" not null default 'XOF' references currency (code),
    add column counted_xof  bigint check (counted_xof between 1 and 10000000000),
    add column rate         numeric(11, 4) check (rate between 100 and 10000);

-- A gift confirmed before this migration (a disposable database only, see A) was in F CFA.
update donation set counted_xof = confirmed_amount_cents where state = 'confirmed';

alter table donation
    add constraint donation_counted_shape check (
        (state = 'confirmed') = (counted_xof is not null)
        and (rate is null or (state = 'confirmed' and currency <> 'XOF'))
        and (state <> 'confirmed' or currency = 'XOF' or rate is not null)
        and (currency <> 'XOF' or counted_xof is null or counted_xof = confirmed_amount_cents));

create or replace function donation_is_guarded() returns trigger language plpgsql as $$
begin
    if tg_op = 'DELETE' then
        raise exception 'a gift is never deleted' using errcode = 'restrict_violation';
    end if;
    if old.public_id <> new.public_id or old.reference <> new.reference or old.origin <> new.origin
       or old.created_at <> new.created_at then
        raise exception 'the identity of a gift never changes' using errcode = 'check_violation';
    end if;
    if old.state = 'confirmed' and new.state <> 'confirmed' then
        raise exception 'a confirmed gift is never unconfirmed; mistakes are ledger corrections' using errcode = 'check_violation';
    end if;
    if old.reported_at is not null and (old.reported_at <> new.reported_at
        or old.reported_amount_cents is distinct from new.reported_amount_cents
        or old.reported_case_code is distinct from new.reported_case_code) then
        raise exception 'the reported values of a gift never change' using errcode = 'check_violation';
    end if;
    -- 0.11.0 (CU 4.1, 4.3): a gift's currency never changes, nor what it was counted for once it was.
    if old.currency <> new.currency then
        raise exception 'the currency of a gift never changes' using errcode = 'check_violation';
    end if;
    if old.counted_xof is not null and (old.counted_xof is distinct from new.counted_xof or old.rate is distinct from new.rate
        or old.confirmed_amount_cents is distinct from new.confirmed_amount_cents) then
        raise exception 'what a confirmed gift counted for never changes' using errcode = 'check_violation';
    end if;
    return new;
end $$;

-- ---------------------------------------------------------------------------------------
-- F. What a correction removed in F CFA (CU 4.4). amount_cents is in the gift's currency;
-- counted_xof is the amount of its ledger entry, rounded on the running total.
-- ---------------------------------------------------------------------------------------

alter table donation_correction add column counted_xof bigint check (counted_xof between 1 and 10000000000);

-- A correction from before (a disposable database only) was of a gift in F CFA. The guard
-- refuses any update of a correction, so it stands aside for this one statement.
alter table donation_correction disable trigger donation_correction_guard;
update donation_correction set counted_xof = amount_cents;
alter table donation_correction enable trigger donation_correction_guard;

alter table donation_correction alter column counted_xof set not null;

comment on column donation_correction.amount_cents is 'The correction in the minor unit of the gift''s currency (CU 4.4).';
comment on column donation_correction.counted_xof is 'The F CFA it removed: the amount of its ledger entry (CU 4.4).';

create or replace function donation_correction_is_guarded() returns trigger language plpgsql as $$
begin
    if tg_op = 'DELETE' then
        raise exception 'a correction is never deleted' using errcode = 'restrict_violation';
    end if;
    if new.note is not null
       or old.donation_id <> new.donation_id or old.ledger_entry_id <> new.ledger_entry_id or old.kind <> new.kind
       or old.amount_cents <> new.amount_cents or old.counted_xof <> new.counted_xof or old.reason is distinct from new.reason
       or old.refunded_on is distinct from new.refunded_on or old.provider_reference is distinct from new.provider_reference
       or old.recorded_by_account_id <> new.recorded_by_account_id or old.recorded_at <> new.recorded_at then
        raise exception 'a correction never changes; only its note can be erased' using errcode = 'check_violation';
    end if;
    return new;
end $$;

-- ---------------------------------------------------------------------------------------
-- G. The ledger's own record of a movement of a gift in another currency (CU 7): what it was
-- in that currency, and the gift's rate. Public. The ledger writes it with the entry.
-- ---------------------------------------------------------------------------------------

create table ledger_entry_payment (
    ledger_entry_id  bigint primary key references ledger_entry (id),
    currency         text collate "C" not null check (currency in ('USD', 'EUR')),
    paid_minor       bigint not null check (paid_minor between 1 and 10000000000),
    rate             numeric(11, 4) not null check (rate between 100 and 10000)
);

comment on table ledger_entry_payment is 'Public. For a donation, donation_reversal or refund entry of a gift in another currency: the movement in that currency and the gift''s rate (CU 7). The entry''s own amount is the F CFA effect.';

create function ledger_entry_payment_kind() returns trigger language plpgsql as $$
begin
    if (select kind from ledger_entry where id = new.ledger_entry_id) not in ('donation', 'donation_reversal', 'refund') then
        raise exception 'only a gift''s movements are paid in a currency' using errcode = 'check_violation';
    end if;
    return new;
end $$;

create trigger ledger_entry_payment_kind before insert on ledger_entry_payment
    for each row execute function ledger_entry_payment_kind();
create trigger ledger_entry_payment_append_only before update or delete on ledger_entry_payment
    for each row execute function ledger_is_append_only();
create trigger ledger_entry_payment_no_truncate before truncate on ledger_entry_payment
    for each statement execute function truncate_only_on_a_disposable_database();
