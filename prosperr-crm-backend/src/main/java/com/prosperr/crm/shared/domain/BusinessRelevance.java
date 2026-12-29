package com.prosperr.crm.shared.domain;

/** Values mirror the CHECK constraint (V17): BOTH = FBP + Payroll, ALL = FBP + Payroll + Reimbursement. */
public enum BusinessRelevance {
    FBP,
    PAYROLL,
    REIMBURSEMENT,
    BOTH,
    ALL
}
