package com.resilientops.expenseguard.expense.audit;

import java.util.List;

/** Response from the Policy Audit Service. result = PASSED | FLAGGED, or AUDIT_PENDING when the fallback is used. */
public record AuditResult(String result, List<String> violations) {

    public static AuditResult pending(String reason) {
        return new AuditResult("AUDIT_PENDING", List.of(reason));
    }

    public boolean isPending() {
        return "AUDIT_PENDING".equals(result);
    }
}
