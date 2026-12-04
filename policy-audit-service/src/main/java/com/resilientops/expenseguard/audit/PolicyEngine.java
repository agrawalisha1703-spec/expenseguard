package com.resilientops.expenseguard.audit;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/** Policy engine: limit per category, receipt rules, stale claims, currency and duplicate receipts. */
@Service
@RequiredArgsConstructor
public class PolicyEngine {

    private final PolicyProperties policy;
    private final AuditRecordRepository repo;

    @Value("${chaos.delay-ms:0}")
    private long chaosDelayMs;

    public AuditRecord audit(AuditRequest req) {
        simulateLatency();

        // Idempotent: auditing the same expense twice returns the stored result.
        var existing = repo.findByExpenseId(req.expenseId());
        if (existing.isPresent()) {
            return existing.get();
        }

        List<String> violations = new ArrayList<>();
        String category = req.category().toUpperCase();
        BigDecimal limit = policy.limits().getOrDefault(category, policy.limits().get("OTHER"));

        if (!policy.currency().equalsIgnoreCase(req.currency())) {
            violations.add("Currency " + req.currency() + " requires finance conversion review");
        }
        if (req.amount().compareTo(limit) > 0) {
            violations.add("Amount " + req.amount() + " exceeds " + category + " limit of " + limit);
        }
        if ((req.receiptId() == null || req.receiptId().isBlank())
                && req.amount().compareTo(policy.receiptRequiredAbove()) > 0) {
            violations.add("Receipt required for amounts above " + policy.receiptRequiredAbove());
        }
        long age = ChronoUnit.DAYS.between(req.expenseDate(), LocalDate.now());
        if (age > policy.maxAgeDays()) {
            violations.add("Claim submitted " + age + " days after expense (max " + policy.maxAgeDays() + ")");
        }
        String fingerprint = req.employeeId() + ":" + req.receiptId();
        if (req.receiptId() != null && repo.existsByReceiptFingerprintAndExpenseIdNot(fingerprint, req.expenseId())) {
            violations.add("Duplicate receipt " + req.receiptId() + " already claimed by this employee");
        }

        AuditRecord rec = new AuditRecord();
        rec.setExpenseId(req.expenseId());
        rec.setEmployeeId(req.employeeId());
        rec.setCategory(category);
        rec.setAmount(req.amount());
        rec.setReceiptFingerprint(fingerprint);
        rec.setViolations(violations);
        rec.setResult(violations.isEmpty() ? "PASSED" : "FLAGGED");
        rec.setAuditedAt(Instant.now());
        return repo.save(rec);
    }

    private void simulateLatency() {
        if (chaosDelayMs > 0) {
            try {
                Thread.sleep(chaosDelayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
