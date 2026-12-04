-- What LinkedIn said about an account (company page) or a stakeholder (experience page), read from a page the BDR
-- saved and uploaded. The account / stakeholder rows keep what the BDR entered, so the app can show both side by side.
CREATE TABLE crm.linkedin_snapshot (
                                       id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
                                       account_id      uuid NOT NULL REFERENCES crm.account(id) ON DELETE CASCADE,
                                       stakeholder_id  uuid REFERENCES crm.stakeholder(id) ON DELETE CASCADE,   -- null = the company page
                                       url             text NOT NULL,
                                       data            jsonb NOT NULL DEFAULT '{}'::jsonb,
                                       uploaded_by     uuid NOT NULL REFERENCES crm.app_user(id),
                                       uploaded_at     timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_linkedin_snapshot_account ON crm.linkedin_snapshot (account_id) WHERE stakeholder_id IS NULL;
CREATE UNIQUE INDEX ux_linkedin_snapshot_stakeholder ON crm.linkedin_snapshot (stakeholder_id) WHERE stakeholder_id IS NOT NULL;