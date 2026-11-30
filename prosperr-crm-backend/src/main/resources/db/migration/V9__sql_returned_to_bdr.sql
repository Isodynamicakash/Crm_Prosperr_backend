-- An AE can hand a deal back to the BDR while it is still at L1 or before (rescheduled L1, "not an SQL"):
-- the SQL is marked RETURNED_TO_BDR so the BDR can rebook the L1, resubmit, or move the account to inactive.
DO $$
DECLARE c record;
BEGIN
FOR c IN SELECT conname FROM pg_constraint
         WHERE conrelid = 'crm.sql_submission'::regclass AND contype = 'c'
              AND pg_get_constraintdef(oid) LIKE '%PENDING_QUALIFICATION%'
  LOOP
    EXECUTE format('ALTER TABLE crm.sql_submission DROP CONSTRAINT %I', c.conname);
END LOOP;
END $$;
ALTER TABLE crm.sql_submission ADD CONSTRAINT sql_submission_status_check CHECK (status IN (
                                                                                            'PENDING_QUALIFICATION','QUALIFIED_SQL','REJECTED_NOT_ICP','PENDING_SENIOR_CONNECTION',
                                                                                            'MEETING_BOOKED','NO_SHOW','DISQUALIFIED','RETURNED_TO_BDR'));