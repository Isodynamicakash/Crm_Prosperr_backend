-- V13 was committed empty, so its changes never ran. This applies them (safe to re-run).
-- A person can work in more than one role (e.g. BDR + AE). "role" stays their main role;
-- extra_roles lists the others. At sign-in they pick which role to work as; the token carries that role.
ALTER TABLE crm.app_user ADD COLUMN IF NOT EXISTS extra_roles text[] NOT NULL DEFAULT '{}'::text[];
ALTER TABLE crm.app_user DROP CONSTRAINT IF EXISTS app_user_extra_roles_check;
ALTER TABLE crm.app_user ADD CONSTRAINT app_user_extra_roles_check
    CHECK (extra_roles <@ ARRAY['BDR','AE','MANAGER','ADMIN']::text[] AND NOT (role = ANY (extra_roles)));
CREATE INDEX IF NOT EXISTS ix_app_user_extra_roles ON crm.app_user USING gin (extra_roles);

-- AE capacity (used to assign AEs) includes people who hold AE as an extra role
CREATE OR REPLACE VIEW crm.v_ae_capacity AS
SELECT u.id AS ae_id, u.full_name,
       count(a.id) FILTER (WHERE a.account_status = 'ACTIVE')                                   AS active_accounts,
    count(m.id)                                                                               AS l1_pending,
       count(a.id) FILTER (WHERE a.account_status = 'ACTIVE' AND a.lifecycle_stage = 'L2')        AS l2_pipeline,
    count(a.id) FILTER (WHERE a.account_status = 'ACTIVE' AND a.lifecycle_stage = 'L3')        AS l3_pipeline,
    count(a.id) FILTER (WHERE a.account_status = 'ACTIVE' AND a.lifecycle_stage = 'NEGOTIATION') AS negotiation,
    count(a.id) FILTER (WHERE a.account_status = 'INACTIVE')                                  AS inactive_accounts,
    count(a.id)                                                                               AS total_assigned,
       coalesce(sum(CASE WHEN a.id IS NULL OR a.account_status <> 'ACTIVE' THEN 0
                         WHEN a.lifecycle_stage IN ('L2','L3','NEGOTIATION') THEN 1.5 ELSE 1 END), 0)    AS weighted_load
FROM crm.app_user u
         LEFT JOIN crm.account a ON a.ae_owner_id = u.id
         LEFT JOIN LATERAL (
    SELECT mm.id FROM crm.meeting mm
    WHERE mm.account_id = a.id AND mm.level = 'L1' AND mm.status IN ('SCHEDULED','RESCHEDULED')
        LIMIT 1) m ON true
WHERE (u.role = 'AE' OR 'AE' = ANY (u.extra_roles)) AND u.is_active
GROUP BY u.id, u.full_name;