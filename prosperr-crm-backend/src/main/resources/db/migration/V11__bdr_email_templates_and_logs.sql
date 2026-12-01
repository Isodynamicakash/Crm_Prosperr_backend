-- BDR email templates + "Log this mail".
-- 1. email_template gets an owner: NULL = admin/company template (everyone sees it), a user id = that BDR's own template.
-- 2. email_log keeps every mail a BDR sent by hand from the stakeholder panel, so the BDR can see, per account and
--    per stakeholder, which mails went out and in what order.

ALTER TABLE crm.email_template ADD COLUMN IF NOT EXISTS owner_user_id uuid REFERENCES crm.app_user(id);
ALTER TABLE crm.email_template ADD COLUMN IF NOT EXISTS created_at timestamptz NOT NULL DEFAULT now();
CREATE INDEX IF NOT EXISTS ix_email_template_owner ON crm.email_template (owner_user_id);

CREATE TABLE IF NOT EXISTS crm.email_log (
                                             id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    account_id      uuid NOT NULL REFERENCES crm.account(id),
    stakeholder_id  uuid NOT NULL REFERENCES crm.stakeholder(id),
    template_id     uuid REFERENCES crm.email_template(id) ON DELETE SET NULL,
    template_name   text,                                   -- kept even if the template is later deleted
    to_address      text,
    subject         text NOT NULL,
    body            text,
    sent_via        text NOT NULL DEFAULT 'GMAIL' CHECK (sent_via IN ('GMAIL','OUTLOOK','MAIL_APP','OTHER')),
    activity_id     uuid REFERENCES crm.activity(id),
    sent_at         timestamptz NOT NULL DEFAULT now(),
    logged_by       uuid NOT NULL REFERENCES crm.app_user(id),
    created_at      timestamptz NOT NULL DEFAULT now()
    );
CREATE INDEX IF NOT EXISTS ix_email_log_account     ON crm.email_log (account_id, sent_at DESC);
CREATE INDEX IF NOT EXISTS ix_email_log_stakeholder ON crm.email_log (stakeholder_id, sent_at);
CREATE INDEX IF NOT EXISTS ix_email_log_owner       ON crm.email_log (logged_by, sent_at DESC);