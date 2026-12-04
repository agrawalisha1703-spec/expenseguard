package com.resilientops.expenseguard.expense.domain;

public enum ExpenseStatus {
    SUBMITTED,
    /** Policy Audit was unavailable: report accepted, audit retried automatically (graceful degradation). */
    AUDIT_PENDING,
    AUDITED,
    FLAGGED,
    APPROVED,
    REJECTED,
    REIMBURSED
}
