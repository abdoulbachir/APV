-- APV-GAKASINAY, contract 0.10.0: money out (contract/money-out.md, "MO").
--
-- The ledger already holds every kind of movement (V1): a disbursement, a transfer and their
-- corrections are ledger entries like a gift. What is new is staff-only (MO 13): who recorded a
-- movement and when, how help was handed over, a private note, an optional proof, and the public
-- reason of a transfer. A movement from before 0.10.0 has none of these rows (MO 4).

-- 3.1, 4: a disbursement as staff see it. One row per disbursement recorded from 0.10.0 on.
create table disbursement_detail (
    ledger_entry_id          bigint primary key references ledger_entry (id),
    delivered_on             date not null,
    method                   text not null check (method in ('cash', 'mobile_money', 'bank_transfer', 'in_kind', 'other')),
    note                     text check (note is null or char_length(note) between 1 and 500),
    recorded_by_account_id   bigint references account (id),
    recorded_at              timestamptz not null
);

comment on table disbursement_detail is 'Staff-only facts of a disbursement (MO 3.1, 4). Never in a public answer, an email or a log.';
comment on column disbursement_detail.note is 'Private. Erased (null) when the case is withdrawn, and never kept for a withdrawn case (MO 3.4).';

-- 3.2, 13: the proof of a disbursement, one row per stored file in the evidence storage. A file
-- replaced, removed or withdrawn keeps its row, marked gone: the evidence sweep then knows the
-- key and deletes the file, and never mistakes it for an unknown one.
create table disbursement_proof (
    id                       bigint generated always as identity primary key,
    ledger_entry_id          bigint not null references ledger_entry (id),
    storage_key              text not null unique check (storage_key !~ '(^/|\.\.|\\)'),
    format                   text not null check (format in ('jpeg', 'png')),
    width                    integer not null check (width between 1 and 100000),
    height                   integer not null check (height between 1 and 100000),
    bytes                    bigint not null check (bytes >= 1),
    sha256                   bytea not null check (length(sha256) = 32),
    uploaded_by_account_id   bigint references account (id),
    uploaded_at              timestamptz not null,
    gone_at                  timestamptz,
    gone_reason              text check (gone_reason in ('replaced', 'removed', 'withdrawn')),
    constraint disbursement_proof_gone_with_reason check ((gone_at is null) = (gone_reason is null))
);

create unique index disbursement_proof_one_standing on disbursement_proof (ledger_entry_id) where gone_at is null;

comment on table disbursement_proof is 'The private proof of a disbursement (MO 3.2), stored with payment evidence. One standing row per disbursement at most.';
comment on column disbursement_proof.storage_key is 'Key inside the private evidence storage. Random, never derived from the case or the file. Never sent to a client.';

-- 3.3: a disbursement correction as staff see it.
create table ledger_correction_detail (
    ledger_entry_id          bigint primary key references ledger_entry (id),
    reason                   text not null check (reason in ('recorded_in_error', 'wrong_amount', 'wrong_case', 'money_returned', 'other')),
    note                     text check (note is null or char_length(note) between 1 and 500),
    recorded_by_account_id   bigint references account (id),
    recorded_at              timestamptz not null
);

comment on table ledger_correction_detail is 'Staff-only facts of a disbursement correction (MO 3.3). The note is private and erased by a withdrawal (MO 3.4).';

-- 5, 8: the public reason of a transfer or of its undoing, kept on the transfer_out side
-- (transfer_out or transfer_out_reversal); the transfer_in side shows the same reason.
create table transfer_reason (
    ledger_entry_id  bigint primary key references ledger_entry (id),
    reason_en        text check (reason_en is null or char_length(reason_en) between 10 and 300),
    reason_fr        text check (reason_fr is null or char_length(reason_fr) between 10 and 300),
    constraint transfer_reason_in_one_language check (reason_en is not null or reason_fr is not null)
);

comment on table transfer_reason is 'Public. The reason of a transfer or of its undoing (MO 5, 8), overwritten with the neutral notice when a case it touches is withdrawn (MO 3.4).';

-- 5, 6: who recorded a transfer or its undoing, and when; staff only.
create table transfer_detail (
    ledger_entry_id          bigint primary key references ledger_entry (id),
    transferred_on           date,
    recorded_by_account_id   bigint references account (id),
    recorded_at              timestamptz not null
);

comment on table transfer_detail is 'Staff-only facts of a transfer (transferred_on set) or of its undoing, on the transfer_out side (MO 5, 6).';

-- The details change only as MO 3.4 says: a note is erased, a proof is marked gone, a reason is
-- overwritten. Nothing else is ever edited, and no row is deleted but by the disposable reset.
create function money_detail_is_guarded() returns trigger language plpgsql as $$
begin
    if tg_op = 'DELETE' then
        raise exception '% rows are never deleted', tg_table_name using errcode = 'restrict_violation';
    end if;
    if tg_table_name in ('disbursement_detail', 'ledger_correction_detail') then
        if (to_jsonb(new) - 'note') is distinct from (to_jsonb(old) - 'note') or (new.note is not null and new.note is distinct from old.note) then
            raise exception 'only the erasure of the note is allowed on %', tg_table_name using errcode = 'restrict_violation';
        end if;
    elsif tg_table_name = 'disbursement_proof' then
        if (to_jsonb(new) - 'gone_at' - 'gone_reason') is distinct from (to_jsonb(old) - 'gone_at' - 'gone_reason') or old.gone_at is not null then
            raise exception 'a proof is only ever marked gone, once' using errcode = 'restrict_violation';
        end if;
    elsif tg_table_name = 'transfer_reason' then
        if new.ledger_entry_id <> old.ledger_entry_id then
            raise exception 'a reason stays on its transfer' using errcode = 'restrict_violation';
        end if;
    else
        raise exception '% is never edited', tg_table_name using errcode = 'restrict_violation';
    end if;
    return new;
end $$;

create trigger disbursement_detail_guarded before update or delete on disbursement_detail
    for each row execute function money_detail_is_guarded();
create trigger disbursement_proof_guarded before update or delete on disbursement_proof
    for each row execute function money_detail_is_guarded();
create trigger ledger_correction_detail_guarded before update or delete on ledger_correction_detail
    for each row execute function money_detail_is_guarded();
create trigger transfer_reason_guarded before update or delete on transfer_reason
    for each row execute function money_detail_is_guarded();
create trigger transfer_detail_guarded before update or delete on transfer_detail
    for each row execute function money_detail_is_guarded();

-- Like the ledger they belong to (V5): never truncated on a real database.
create trigger disbursement_detail_no_truncate before truncate on disbursement_detail
    for each statement execute function truncate_only_on_a_disposable_database();
create trigger disbursement_proof_no_truncate before truncate on disbursement_proof
    for each statement execute function truncate_only_on_a_disposable_database();
create trigger ledger_correction_detail_no_truncate before truncate on ledger_correction_detail
    for each statement execute function truncate_only_on_a_disposable_database();
create trigger transfer_reason_no_truncate before truncate on transfer_reason
    for each statement execute function truncate_only_on_a_disposable_database();
create trigger transfer_detail_no_truncate before truncate on transfer_detail
    for each statement execute function truncate_only_on_a_disposable_database();

-- 9.2: the staff email about a disbursement names its entry, so that a withdrawal can give up a
-- waiting one and queue it again with the neutral title (as CA 6.6 does for gift emails). No
-- foreign key: the outbox is never emptied with the ledger.
alter table email_outbox add column ledger_entry_id bigint;

comment on column email_outbox.ledger_entry_id is 'For a staff email about a disbursement (MO 9.2): the disbursement''s ledger entry.';

-- 8: the reason every transfer entry shows, on either side, from the transfer_out side's row.
create view ledger_entry_reason as
    select e.id as ledger_entry_id, r.reason_en, r.reason_fr
      from ledger_entry e
      join ledger_entry o on o.pair_id = e.pair_id and o.kind in ('transfer_out', 'transfer_out_reversal')
      join transfer_reason r on r.ledger_entry_id = o.id
     where e.pair_id is not null;

comment on view ledger_entry_reason is 'The public reason of each transfer entry from 0.10.0 on, on both sides (MO 8). Entries from before have none.';
