-- APV-GAKASINAY, contract 0.9.0, after the independent review of M4 (note 9): a "help delivered"
-- job names the handover update posted with the delivery, instead of finding it by equal instants.

alter table case_email_job add column update_id bigint references case_update (id) on delete set null;

comment on column case_email_job.update_id is 'For a "help delivered" job: the handover update posted with the delivery (CA 6.4, 9.4), or null.';
