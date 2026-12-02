-- AE calls are simple: Picked (with what they said) or Not picked.
-- Their rules do nothing else: no status change, no task, no attempt counting, no L1 booking.
INSERT INTO crm.picklist_value (picklist_key, code, label, sort_order, requires_remark)
SELECT 'CALL_OUTCOME', v.code, v.label, v.sort, v.remark
FROM (VALUES ('AE_PICKED', 'Picked', 900, true), ('AE_NOT_PICKED', 'Not picked', 901, false)) AS v(code, label, sort, remark)
WHERE NOT EXISTS (SELECT 1 FROM crm.picklist_value p WHERE p.picklist_key = 'CALL_OUTCOME' AND p.code = v.code);

INSERT INTO crm.call_outcome_rule (outcome_id)
SELECT p.id FROM crm.picklist_value p
WHERE p.picklist_key = 'CALL_OUTCOME' AND p.code IN ('AE_PICKED', 'AE_NOT_PICKED')
  AND NOT EXISTS (SELECT 1 FROM crm.call_outcome_rule r WHERE r.outcome_id = p.id);