-- Accounts already sent back to the BDR kept their old stage (the app could not reset it): put them back to Prospect.
UPDATE crm.account a SET lifecycle_stage = 'PROSPECT'
WHERE a.visibility_zone = 'PROSPECTING' AND a.lifecycle_stage IN ('SQL', 'L1', 'MULTITHREADING')
  AND NOT EXISTS (SELECT 1 FROM crm.opportunity o WHERE o.account_id = a.id AND o.is_primary);