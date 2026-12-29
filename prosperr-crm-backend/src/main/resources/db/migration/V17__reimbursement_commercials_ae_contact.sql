-- 1) Reimbursement as a third product. (An earlier V15 with this change was never added to the repo, so it lives here.)
ALTER TABLE crm.sql_submission DROP CONSTRAINT IF EXISTS sql_submission_business_relevance_check;
ALTER TABLE crm.sql_submission ADD CONSTRAINT sql_submission_business_relevance_check
  CHECK (business_relevance IN ('FBP','PAYROLL','REIMBURSEMENT','BOTH','ALL'));   -- BOTH = FBP + Payroll, ALL = all three

INSERT INTO crm.picklist_value (picklist_key, code, label, sort_order)
SELECT 'BANT_NEED', 'REIMBURSEMENT', 'Reimbursement pain point', 3
WHERE NOT EXISTS (SELECT 1 FROM crm.picklist_value WHERE picklist_key = 'BANT_NEED' AND code = 'REIMBURSEMENT');

-- 2) Deal commercials, edited only by the account's AE. Expected MRR = cost per licence x licences when both are set.
ALTER TABLE crm.opportunity
  ADD COLUMN IF NOT EXISTS implementation_cost numeric(14,2) CHECK (implementation_cost >= 0),
  ADD COLUMN IF NOT EXISTS cost_per_license    numeric(14,2) CHECK (cost_per_license >= 0),
  ADD COLUMN IF NOT EXISTS rm_cost             numeric(14,2) CHECK (rm_cost >= 0),
  ADD COLUMN IF NOT EXISTS upsell_products     text CHECK (upsell_products IN ('REIMBURSEMENT','PAYROLL','BOTH'));

-- 3) AE calls now move a stakeholder out of "Not contacted". Fix the ones already logged.
UPDATE crm.stakeholder s SET engagement_status = 'CONNECTED'
 WHERE s.engagement_status IN ('NOT_CONTACTED','CONTACTED','UNRESPONSIVE')
   AND EXISTS (SELECT 1 FROM crm.activity a JOIN crm.picklist_value p ON p.id = a.call_outcome_id
                WHERE a.stakeholder_id = s.id AND p.code = 'AE_PICKED');
UPDATE crm.stakeholder s SET engagement_status = 'CONTACTED'
 WHERE s.engagement_status = 'NOT_CONTACTED'
   AND EXISTS (SELECT 1 FROM crm.activity a JOIN crm.picklist_value p ON p.id = a.call_outcome_id
                WHERE a.stakeholder_id = s.id AND p.code = 'AE_NOT_PICKED');
